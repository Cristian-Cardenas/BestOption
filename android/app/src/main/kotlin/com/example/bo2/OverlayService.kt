package com.example.bo2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.ImageReader
import android.media.ToneGenerator
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max

class OverlayService : Service() {
    companion object {
        private const val TAG = "BO2Price"
        const val EXTRA_RESULT_CODE = "media_projection_result_code"
        const val EXTRA_RESULT_DATA = "media_projection_result_data"
        const val ACTION_STOP = "com.example.bo2.ACTION_STOP"
        private const val FRAME_INTERVAL_MS = 1500L  // barrido de captura
        private const val MAX_DETECT_WIDTH = 720     // ancho al que se escala antes del OCR (más alto = lee letra pequeña)
        private const val THUMB_WIDTH = 64           // ancho del thumbnail para comparar cambios
        private const val SCREEN_CHANGE_THRESHOLD = 0.005f // fracción de píxeles cambiados para disparar OCR
        private const val PIXEL_DIFF_THRESHOLD = 20  // delta de luminancia por canal (0..255)
        private const val FORCE_OCR_EVERY = 4        // aunque no cambie, reparar OCR cada N ticks
        private const val SHOW_AFTER_FRAMES = 1      // frames seguidos para confirmar el valor
        // Auto-rechazo por OCR: ventana "armada" tras detectar una oferta MALA para
        // tocar el botón "Rechazo permitido"/X aunque aparezca en un frame posterior.
        private const val REJECT_ARM_MS = 6000L
        private const val REJECT_OCR_DEBOUNCE_MS = 1200L
        private const val HIDE_AFTER_FRAMES = 1      // evaluaciones sin precio para ocultar el overlay
        private val AMOUNT_REGEX = Regex("""[0-9lIOo]{1,3}(?:[.,][0-9lIOo]{3})+(?:[.,][0-9lIOo]{1,2})?""")
        private val DISPLAYED_RATE_REGEX = Regex("""(?i)(?:COP|C0P|CO0)\s*([0-9lIOo][0-9lIOo.,]*)\s*/\s*k\s*[mn]""")
        private val MIN_VALUE_REGEX = Regex("""(?i)([0-9loIO]{1,3})\s*min""")
        private const val RATE_NORMAL_MIN = 1300.0
        private const val RATE_NORMAL_MAX = 1500.0
        private const val PROX_LIMIT = 2.0  // primer km: <= límite = Cerca, > límite = Lejos
        private const val INVALID_HIDE_AFTER_FRAMES = 2 // lecturas sin ruta antes de ocultar (anti-parpadeo)
        private const val MAX_ADDRESS_GAP = 170           // píxeles (ancho OCR 720) entre tramo y dirección
        private const val MAX_COMUNA_GAP = 150            // píxeles entre la dirección y su "Comuna N" partida
        private val COMUNA_HINT = Regex("""(?i)\bcomuna\s*(\d{1,2})""")
        private val HAS_COMUNA = Regex("""(?i)\bcomuna\b""")

        // Rangos amplios para descartar números que no son tarifas de viaje.
        private const val MIN_FARE = 1000.0
        private const val MAX_FARE = 1000000.0
        private const val MIN_TRIP_KM = 0.2
        private const val MAX_TRIP_KM = 200.0
        private const val MIN_TRIP_MIN = 1.0
        private const val MAX_TRIP_MIN = 240.0
        private const val MIN_RATE_PER_KM = 300.0
        private const val MAX_RATE_PER_KM = 20000.0

        // Diagnóstico: avisar si la detección se cuelga o si evaluate tarda demasiado.
        private const val STALL_WARN_MS = 8000L
        private const val SLOW_EVALUATE_WARN_MS = 500L
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayBgView: android.view.View? = null
    private var overlayBgParams: WindowManager.LayoutParams? = null
    @Volatile private var overlayVisible = false
    // Rect (coords de pantalla) de la tarjeta visible, para enmascararla del OCR.
    @Volatile private var overlayScreenRect: Rect? = null
    private var proxValue: TextView? = null
    private var proxBox: LinearLayout? = null
    private var rateValue: TextView? = null
    private var rateBox: LinearLayout? = null
    private var stopsValue: TextView? = null
    private var stopsBox: LinearLayout? = null
    private var inicioTitle: TextView? = null
    private var inicioValue: TextView? = null
    private var destinoTitle: TextView? = null
    private var destinoValue: TextView? = null
    private lateinit var barrioIndex: BarrioIndex
    private var missFrames = 0
    private val channelId = "overlay_service"
    private val notificationId = 1001

    // Reintentos antes de mostrar "Sin dirección".
    private var pickupMissFrames = 0
    private var destMissFrames = 0
    private val MAX_MISS_FRAMES = 3

    // Captura de pantalla
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var detectionThread: HandlerThread? = null
    private var detectionHandler: Handler? = null
    private val processing = AtomicBoolean(false)
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var pendingPrice: String? = null
    private var pendingFrames = 0
    private var shownPrice: String? = null
    private var lastLog = 0L
    private var prevThumb: Bitmap? = null
    private var tick = 0
    private var lastTickAt = 0L
    // Escala entre el bitmap escalado para OCR y la pantalla real (para tocar por OCR).
    @Volatile private var ocrScale = 1f
    // Dimensiones del bitmap de OCR y de la pantalla real, para mapear cajas -> coords de toque.
    @Volatile private var detectW = 0
    @Volatile private var detectH = 0
    @Volatile private var screenW = 0
    @Volatile private var screenH = 0
    // Ventana armada para auto-rechazo por OCR tras detectar oferta MALA.
    @Volatile private var rejectArmedUntil = 0L
    private var lastRejectOcrTapAt = 0L
    private var lastRejectOcrLogAt = 0L
    private val offerLogger by lazy { OfferLogger(File(filesDir, "offers_log.jsonl")) }
    // Escritura de registros de ofertas fuera del hilo principal (evita ANR).
    private val logExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bo2-offerlog").apply { isDaemon = true }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        DebugLog.install(this)
        DebugLog.i(TAG, "OverlayService.onCreate")
        AutoAcceptService.overlayActive = false
        createNotificationChannel()
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("BO2 Overlay activo")
            .setContentText("Leyendo el precio en pantalla")
            .setSmallIcon(com.example.bo2.R.mipmap.ic_launcher)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stopPendingIntent())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(notificationId, notification)
        }
        barrioIndex = BarrioIndex(this)
        buildOverlay()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Overlay BO2", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this,
            0,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == android.app.Activity.RESULT_OK && resultData != null) {
            DebugLog.i(TAG, "onStartCommand: iniciando captura (resultCode=$resultCode)")
            startCapture(resultCode, resultData)
        } else {
            DebugLog.w(TAG, "onStartCommand sin captura válida (resultCode=$resultCode data=${resultData != null})")
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Si el usuario cierra la app desde recientes, se detiene el overlay y el auto-click. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        AutoAcceptService.overlayActive = false
        DebugLog.i(TAG, "app removida de recientes: se detiene overlay/auto-click")
        Log.i(TAG, "app removida de recientes: se detiene overlay/auto-click")
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    // ------------------------------------------------------------------
    // Overlay (solo se muestra cuando hay un precio detectado)
    // ------------------------------------------------------------------
    private fun buildOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val density = resources.displayMetrics.density
        val cardW = minOf(
            (360f * density).toInt(),
            resources.displayMetrics.widthPixels - (32f * density).toInt()
        )
        val labelColor = Color.rgb(145, 155, 178)
        val neutralColor = Color.rgb(139, 149, 168)
        val pillColor = Color.argb(22, 255, 255, 255)
        val dividerColor = Color.argb(30, 255, 255, 255)

        fun rounded(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * density
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (14f * density).toInt(), (12f * density).toInt(),
                (14f * density).toInt(), (11f * density).toInt()
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(8, 11, 18), Color.rgb(0, 0, 0))
            ).apply {
                cornerRadius = 18f * density
                setStroke((1f * density).toInt(), Color.argb(70, 255, 255, 255))
            }
            elevation = 8f * density
        }

        fun stat(label: String): LinearLayoutDetail {
            val col = LinearLayout(this@OverlayService).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding((2f * density).toInt(), 0, (2f * density).toInt(), 0)
            }
            val tl = TextView(this@OverlayService).apply {
                text = label
                textSize = 9f
                setTextColor(labelColor)
                gravity = Gravity.CENTER
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                letterSpacing = 0.08f
                maxLines = 1
            }
            col.addView(tl)
            val tv = TextView(this@OverlayService).apply {
                text = "—"
                textSize = 15f
                setTextColor(neutralColor)
                gravity = Gravity.CENTER
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(
                    (7f * density).toInt(), (2f * density).toInt(),
                    (7f * density).toInt(), (2f * density).toInt()
                )
            }
            col.addView(tv)
            return LinearLayoutDetail(col, tv)
        }

        fun directionBlock(label: String): DirectionView {
            val col = LinearLayout(this@OverlayService).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(pillColor, 12f)
                setPadding(
                    (12f * density).toInt(), (8f * density).toInt(),
                    (12f * density).toInt(), (8f * density).toInt()
                )
            }
            val tl = TextView(this@OverlayService).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                gravity = Gravity.START
                setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL))
                letterSpacing = 0.05f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            col.addView(tl)
            val tv = TextView(this@OverlayService).apply {
                text = "—"
                textSize = 19f
                setTextColor(Color.WHITE)
                gravity = Gravity.START
                setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(0f, 0.95f)
            }
            col.addView(tv)
            return DirectionView(col, tl, tv)
        }

        // Inicio arriba, Destino abajo. Texto grande y siempre blanco.
        val inicioD = directionBlock("Inicio")
        inicioTitle = inicioD.title
        inicioValue = inicioD.value
        val destinoD = directionBlock("Destino")
        destinoTitle = destinoD.title
        destinoValue = destinoD.value

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        header.addView(inicioD.box, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        header.addView(destinoD.box, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = (6f * density).toInt()
        })

        val divider = android.view.View(this).apply { setBackgroundColor(dividerColor) }
        val dividerLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (1f * density).toInt()
        ).apply {
            topMargin = (10f * density).toInt()
            bottomMargin = (8f * density).toInt()
        }

        val proxD = stat("DISTANCIA")
        proxBox = proxD.t1
        proxValue = proxD.t2
        val rateD = stat("COP/KM")
        rateValue = rateD.t2
        rateBox = rateD.t1
        // Número de COP/km más grande para leer de lejos.
        rateValue?.textSize = 24f
        rateValue?.setPadding(
            (7f * density).toInt(), (2f * density).toInt(),
            (7f * density).toInt(), (2f * density).toInt()
        )
        val stopsD = stat("PARADAS")
        stopsValue = stopsD.t2
        stopsBox = stopsD.t1
        stopsBox?.visibility = android.view.View.GONE

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        stats.addView(proxD.t1, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        stats.addView(rateD.t1, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        stats.addView(stopsD.t1, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        root.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(divider, dividerLp)
        root.addView(stats, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        overlayView = root

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
        overlayParams = WindowManager.LayoutParams(
            cardW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER or Gravity.TOP
            y = (64f * density).toInt()
            alpha = 1.0f
        }

        // El sistema limita las ventanas overlay a alpha 0.8. Una segunda ventana
        // negra detrás sube la opacidad efectiva a ~0.96 y la tarjeta se ve sólida.
        val bg = android.view.View(this).apply {
            background = rounded(Color.BLACK, 18f)
        }
        val bgParams = WindowManager.LayoutParams(
            cardW,
            1,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER or Gravity.TOP
            y = (64f * density).toInt()
            alpha = 1.0f
        }
        overlayBgView = bg
        overlayBgParams = bgParams

        root.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            // Cachear posición/tamaño real de la tarjeta para enmascararla del OCR.
            cacheOverlayRect()
            if (bottom > 0 && bottom != oldBottom) {
                val bp = overlayBgParams ?: return@addOnLayoutChangeListener
                if (bp.height != bottom) {
                    bp.height = bottom
                    val bgView = overlayBgView
                    if (bgView != null) {
                        runCatching { windowManager.updateViewLayout(bgView, bp) }
                    }
                }
            }
        }
    }

    private data class LinearLayoutDetail(val t1: LinearLayout, val t2: TextView)

    private data class DirectionView(val box: LinearLayout, val title: TextView, val value: TextView)

    private fun setOverlayVisible(visible: Boolean) {
        if (visible == overlayVisible) return
        Log.i(TAG, "overlay -> ${if (visible) "SHOW" else "HIDE"}")
        val view = overlayView ?: return
        val params = overlayParams ?: return
        val bg = overlayBgView
        val bgParams = overlayBgParams
        if (visible) {
            try {
                if (bg != null && bgParams != null) {
                    windowManager.addView(bg, bgParams)
                }
                windowManager.addView(view, params)
                overlayVisible = true
                // Cachear la posición real para enmascarar solo la tarjeta en el OCR.
                view.post { cacheOverlayRect() }
            } catch (_: Exception) {
                if (bg != null) runCatching { windowManager.removeView(bg) }
            }
        } else {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
            if (bg != null) runCatching { windowManager.removeView(bg) }
            overlayVisible = false
            overlayScreenRect = null
        }
    }

    /** Actualiza el rect en pantalla de la tarjeta del overlay (debe llamarse en hilo UI). */
    private fun cacheOverlayRect() {
        val v = overlayView ?: return
        if (!v.isAttachedToWindow || v.width <= 0 || v.height <= 0) return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        overlayScreenRect = Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
    }

    // ------------------------------------------------------------------
    // MediaProjection + OCR
    // ------------------------------------------------------------------
    private fun startCapture(resultCode: Int, resultData: Intent) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mpm.getMediaProjection(resultCode, resultData)
        val projection = mediaProjection ?: run {
            DebugLog.e(TAG, "getMediaProjection devolvió null (no se capturará pantalla)")
            return
        }
        AutoAcceptService.overlayActive = true
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                DebugLog.w(TAG, "MediaProjection.onStop: el sistema detuvo la captura -> se reinician recursos")
                stopCaptureResources()
            }
        }, mainHandler)

        val metrics = resources.displayMetrics
        // Usar el tamaño REAL de la pantalla (incluye barras del sistema) para que el
        // bitmap capturado coincida con el espacio de coordenadas de dispatchGesture.
        val (width, height) = realDisplaySize()
        screenW = width
        screenH = height
        DebugLog.i(TAG, "captura: pantalla real=${width}x$height displayMetrics=${metrics.widthPixels}x${metrics.heightPixels} densityDpi=${metrics.densityDpi}")

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection.createVirtualDisplay(
            "BO2PriceReader",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )

        detectionThread = HandlerThread("bo2-price-detector").also { it.start() }
        detectionHandler = Handler(detectionThread!!.looper)
        scheduleDetection()
    }

    private fun scheduleDetection() {
        detectionHandler?.postDelayed({ doDetectionTick() }, FRAME_INTERVAL_MS)
    }

    /** Tamaño real (físico) de la pantalla, en el mismo espacio que usa dispatchGesture. */
    private fun realDisplaySize(): Pair<Int, Int> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = windowManager.currentWindowMetrics.bounds
                b.width() to b.height()
            } else {
                val dm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(dm)
                dm.widthPixels to dm.heightPixels
            }
        } catch (_: Throwable) {
            resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
        }
    }

    private fun doDetectionTick() {
        // Watchdog: si pasó demasiado tiempo desde el último tick, la detección se
        // había detenido (posible cuelgue). Se registra para diagnóstico posterior.
        val now = SystemClock.elapsedRealtime()
        if (lastTickAt > 0 && now - lastTickAt > STALL_WARN_MS) {
            DebugLog.w(TAG, "watchdog: ${now - lastTickAt}ms sin tick de detección (posible cuelgue)")
        }
        lastTickAt = now

        if (!processing.compareAndSet(false, true)) {
            scheduleDetection()
            return
        }

        // handedOff = true cuando el procesamiento OCR async tomará el control y
        // será quien resetee `processing` y reprograme. Si NO se entrega (excepción
        // síncrona o salida temprana), el finally se auto-recupera.
        var handedOff = false
        try {
            val full = grabBitmap() ?: return
            val detect = scaleDown(full, MAX_DETECT_WIDTH)
            // Escala detect-bitmap -> pantalla, para mapear cajas del OCR a coords reales.
            detectW = detect.width
            detectH = detect.height
            if (screenW == 0 || screenH == 0) { screenW = full.width; screenH = full.height }
            ocrScale = if (detect.width > 0) full.width.toFloat() / detect.width.toFloat() else 1f
            full.recycle()
            maskOverlayRegion(detect)

            // Diff-check: comparar thumbnail con el anterior; OCR solo si la pantalla cambió
            // (o de forma periódica forzada para no depender solo del cambio).
            val thumb = thumbnail(detect)
            val force = (++tick % FORCE_OCR_EVERY == 0)
            val changed = frameChanged(thumb)
            prevThumb?.recycle()
            prevThumb = thumb
            Log.d(TAG, "tick=$tick changed=$changed force=$force")

            if (!changed && !force) {
                detect.recycle()
                return
            }

            handedOff = true
            recognizer.process(InputImage.fromBitmap(detect, 0))
                .addOnSuccessListener { result ->
                    mainHandler.post { safeEvaluate(result) }
                    detect.recycle()
                    processing.set(false)
                    scheduleDetection()
                }
                .addOnFailureListener { e ->
                    DebugLog.w(TAG, "OCR falló: ${e.message}")
                    detect.recycle()
                    processing.set(false)
                    scheduleDetection()
                }
        } catch (e: Throwable) {
            // Antes: una excepción aquí dejaba `processing=true` para siempre y la
            // detección nunca volvía a correr ("deja de calcular"). Ahora se autorecupera.
            DebugLog.e(TAG, "excepción en doDetectionTick (se reinicia detección)", e)
        } finally {
            if (!handedOff) {
                processing.set(false)
                scheduleDetection()
            }
        }
    }

    /** Ejecuta evaluate con protección: un crash en evaluate no debe tumbar la app
     *  ni romper el overlay, y se registra de forma persistente. */
    private fun safeEvaluate(result: com.google.mlkit.vision.text.Text) {
        val t0 = SystemClock.elapsedRealtime()
        try {
            evaluate(result)
        } catch (e: Throwable) {
            DebugLog.e(TAG, "excepción en evaluate", e)
        } finally {
            val dt = SystemClock.elapsedRealtime() - t0
            if (dt > SLOW_EVALUATE_WARN_MS) {
                DebugLog.w(TAG, "evaluate lento: ${dt}ms en hilo principal (riesgo de ANR 'app no responde')")
            }
        }
    }

    /** Devuelve el boundingBox (coords del bitmap OCR) de la 1ª línea que encaje. */
    private fun findOcrBox(result: Text, needles: List<String>, exact: Boolean = false): Rect? {
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val t = line.text.trim().lowercase()
                val hit = if (exact) needles.any { t == it } else needles.any { t.contains(it) }
                if (hit) return line.boundingBox
            }
        }
        return null
    }

    /**
     * Auto-rechazo por OCR: si la ventana está armada y en pantalla aparece el texto
     * "Rechazo permitido" (o una X suelta), toca el centro de esas letras vía
     * dispatchGesture. No usa el árbol de nodos de accesibilidad.
     * Devuelve true si se disparó el toque.
     */
    private fun maybeRejectViaOcr(result: Text): Boolean {
        val prefs = getSharedPreferences("bo2_config", MODE_PRIVATE)
        if (!prefs.getBoolean("auto_reject_enabled", false)) return false
        val now = SystemClock.elapsedRealtime()
        if (now > rejectArmedUntil) return false
        if (now - lastRejectOcrTapAt < REJECT_OCR_DEBOUNCE_MS) return false
        val svc = AutoAcceptService.instance
        val boxByText = findOcrBox(result, listOf("rechazo permitido"))
        val boxByX = if (boxByText == null) findOcrBox(result, listOf("x", "×", "✕", "✖"), exact = true) else null
        val box = boxByText ?: boxByX
        if (box == null) {
            // Diagnóstico detallado: volcar TODOS los bloques con coords para ver si
            // "rechazo permitido" o la X aparecen con otro texto/posición.
            if (now - lastRejectOcrLogAt > 1500) {
                lastRejectOcrLogAt = now
                val sb = StringBuilder()
                sb.append("rechazo OCR: sin caja (svc=${svc != null}, scale=$ocrScale) ")
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val b = line.boundingBox
                        val t = line.text.trim()
                        if (t.isNotBlank() && b != null) {
                            sb.append("[${b.left},${b.top},${b.right},${b.bottom}] '$t'; ")
                        }
                    }
                }
                DebugLog.w(TAG, sb.toString())
            }
            return false
        }
        if (svc == null) {
            DebugLog.w(TAG, "rechazo OCR: caja hallada ('${box.width()}x${box.height()}') pero accesibilidad no conectada")
            return false
        }
        // Mapear por fracción del bitmap de OCR a la pantalla real: inmune a que el
        // tamaño de la captura no coincida exactamente con la pantalla física.
        val dw = if (detectW > 0) detectW else 1
        val dh = if (detectH > 0) detectH else 1
        val sw = if (screenW > 0) screenW else dw
        val sh = if (screenH > 0) screenH else dh
        val sx = (box.exactCenterX() / dw) * sw
        // El botón "Rechazo permitido" está en la parte SUPERIOR de la pantalla.
        // El OCR detecta el baseline del texto (más bajo que el centro visual del botón).
        // Usamos el TOP de la caja para Y, no el centro.
        // OFFSET ASCENDENTE: el OCR detecta el texto ~650px más abajo de dónde está el botón visual.
        val sy = (box.top.toFloat() / dh) * sh - 50f
        val ok = svc.tapScreenPoint(sx, sy, "ocr rechazo")
        if (ok) {
            lastRejectOcrTapAt = now
            // Desarmar para no repetir el toque sobre un botón que persiste un instante.
            rejectArmedUntil = 0L
            val via = if (boxByText != null) "texto" else "X"
            DebugLog.i(TAG, "rechazo OCR: TAP (${sx.toInt()},${sy.toInt()}) via=$via caja=${box.left},${box.top},${box.right},${box.bottom} " +
                "detect=${dw}x$dh screen=${sw}x$sh")
        } else {
            DebugLog.w(TAG, "rechazo OCR: tapScreenPoint=false (debounce u overlay inactivo)")
        }
        return ok
    }

    private fun thumbnail(detect: Bitmap): Bitmap {
        val h = max(1, (detect.height.toFloat() * THUMB_WIDTH / detect.width).toInt())
        return Bitmap.createScaledBitmap(detect, THUMB_WIDTH, h, true)
    }

    private fun maskOverlayRegion(detect: Bitmap) {
        // Enmascara SOLO la tarjeta real del overlay (no una franja fija de la
        // pantalla), para no ocultar el botón "Rechazo permitido" de DiDi cuando
        // cae en la parte superior. Sin esto, el OCR no puede leerlo.
        if (!overlayVisible) return
        val rect = overlayScreenRect
        if (rect == null) {
            // Fallback mientras no se conoce la posición real de la tarjeta.
            val top = (detect.height * 0.06f).toInt()
            val bottom = (detect.height * 0.30f).toInt()
            val mw = detect.width
            val mh = bottom - top
            if (mw > 0 && mh > 0) {
                val fill = IntArray(mw * mh) { 0xFFFFFFFF.toInt() }
                detect.setPixels(fill, 0, mw, 0, top, mw, mh)
            }
            return
        }
        val inv = if (ocrScale > 0f) 1f / ocrScale else 1f
        val left = (rect.left * inv).toInt().coerceIn(0, detect.width)
        val top = (rect.top * inv).toInt().coerceIn(0, detect.height)
        val right = (rect.right * inv).toInt().coerceIn(0, detect.width)
        val bottom = (rect.bottom * inv).toInt().coerceIn(0, detect.height)
        val mw = right - left
        val mh = bottom - top
        if (mw <= 0 || mh <= 0) return
        // Cubrir con blanco (el OCR ignora esta región -> no se lee a sí mismo).
        val fill = IntArray(mw * mh) { 0xFFFFFFFF.toInt() }
        detect.setPixels(fill, 0, mw, left, top, mw, mh)
    }

    // Extrae un monto (ej: "16,408", "10.725", "2,278.00") de la línea, o null si no es un monto.
    private fun extractAmount(text: String): String? {
        val m = AMOUNT_REGEX.find(text) ?: return null
        val v = ocrNumber(m.value)
        // Evitar números sueltos tipo "25" de direcciones/etiquetas.
        return if (v.filter { it.isDigit() }.length >= 3) v else null
    }

    // Interpreta un monto como número, tratando un único separador como separador de miles
    // (COP: "16,408" y "10.725" = 16408 y 10725).
    private fun parseAmount(s: String): Double? {
        if (s.isEmpty()) return null
        var t = ocrNumber(s)
        val hasDot = t.contains('.')
        val hasComma = t.contains(',')
        when {
            hasDot && hasComma -> {
                t = if (t.lastIndexOf('.') > t.lastIndexOf(',')) t.replace(",", "") else t.replace(".", "")
            }
            hasDot -> t = t.replace(".", "")
            hasComma -> t = t.replace(",", "")
        }
        return t.toDoubleOrNull()
    }

    private data class PriceChoice(val text: String, val value: Double)

    /** Tarifa COP/km que la propia app muestra en la oferta (si existe). */
    private fun extractDisplayedRate(text: String): Double? =
        DISPLAYED_RATE_REGEX.find(text)?.groupValues?.get(1)?.let { parseAmount(it) }

    /**
     * El OCR a veces pierde un dígito del precio (por ejemplo lee 1.030 en vez de
     * 11.030). Se contrasta con los kilómetros totales y con la tarifa COP/km que
     * muestra la app; si el precio no cuadra, se usa esa tarifa como respaldo.
     */
    private fun choosePrice(
        result: com.google.mlkit.vision.text.Text,
        bestAmount: String?,
        kmSum: Double?,
        displayedRate: Double?
    ): PriceChoice? {
        val raw = LinkedHashSet<String>()
        bestAmount?.let { raw.add(it) }
        for (m in AMOUNT_REGEX.findAll(result.text)) {
            if (m.value.filter { it.isDigit() }.length >= 3) raw.add(m.value)
        }
        val candidates = raw.mapNotNull { text ->
            parseAmount(text)?.let { PriceChoice(text, it) }
        }
            .filter { it.value in MIN_FARE..MAX_FARE }
            .distinctBy { it.value }
        if (candidates.isEmpty()) return null
        if (kmSum == null || kmSum <= 0.0) {
            return candidates.firstOrNull { it.text == bestAmount } ?: candidates.first()
        }

        val best = candidates.firstOrNull { it.text == bestAmount }
        if (displayedRate != null && displayedRate > 0.0) {
            val consistent = candidates
                .map { candidate -> candidate to abs(candidate.value / kmSum - displayedRate) / displayedRate }
                .filter { it.second <= 0.15 }
                .minByOrNull { it.second }
            if (consistent != null) return consistent.first

            // Ningún precio del OCR es compatible con la tarifa visible: se usa
            // la tarifa de la app manteniendo la distancia total.
            val fallback = displayedRate * kmSum
            return PriceChoice("%.0f".format(fallback), fallback)
        }

        // Sin tarifa visible, si el precio elegido da un COP/km absurdo, se
        // intenta con otro monto detectado en la pantalla.
        val bestRate = RateCalculator.perKm(best?.value ?: 0.0, kmSum)
        if (bestRate == null || bestRate < MIN_RATE_PER_KM) {
            candidates
                .filter { candidate ->
                    val rate = RateCalculator.perKm(candidate.value, kmSum) ?: return@filter false
                    rate in MIN_RATE_PER_KM..MAX_RATE_PER_KM
                }
                .maxByOrNull { it.value }
                ?.let { return it }
        }
        return best ?: candidates.first()
    }

    // Limpia errores comunes de OCR en números (l/I -> 1, O/o -> 0).
    private fun ocrNumber(s: String): String =
        s.replace('l', '1').replace('I', '1').replace('O', '0').replace('o', '0')

    // Extrae los tramos "N min (D km)" de la oferta. Tolera distancias en metros,
    // que el OCR separe la distancia en otra línea y ofertas con paradas.
    private fun extractTrip(result: com.google.mlkit.vision.text.Text): Trip? {
        val legs = mutableListOf<Leg>() // y, km, min
        val allLines = mutableListOf<LineInfo>()
        var hasPixelTops = true
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val text = line.text
                val box = line.boundingBox
                if (box != null) allLines.add(LineInfo(box.top, text))
                if (!text.lowercase().contains("min")) continue
                val minM = MIN_VALUE_REGEX.find(text) ?: continue
                val minutes = ocrNumber(minM.groupValues[1]).toDoubleOrNull() ?: continue
                val rawKm = DistanceParser.km(text) ?: continue
                val km = RateCalculator.repairDistance(rawKm, minutes)
                if (km != rawKm) Log.d(TAG, "km reparado: $rawKm -> $km (${minutes} min)")
                Log.d(TAG, "tripLine: '${text}' -> ${km} km, ${minutes} min")
                legs.add(Leg(box?.top ?: 0, km, minutes))
            }
        }

        // Fallback: el OCR a veces parte "8 min" y "(3 km)" en líneas distintas.
        if (legs.size < 2) {
            val fallback = mutableListOf<Leg>()
            val joined = result.text
            for (m in MIN_VALUE_REGEX.findAll(joined)) {
                val minutes = ocrNumber(m.groupValues[1]).toDoubleOrNull() ?: continue
                val tail = joined.substring(m.range.last + 1).take(24)
                val km = DistanceParser.km(tail) ?: continue
                fallback.add(Leg(m.range.first, km, minutes))
            }
            if (fallback.size > legs.size) {
                legs.clear()
                legs.addAll(fallback)
                hasPixelTops = false
                Log.d(TAG, "tripFallback: ${legs.size} tramo(s)")
            }
        }

        if (legs.isEmpty()) return null

        // Se conservan como máximo los dos tramos más bajos en pantalla (recogida y
        // viaje); en ofertas con parada siguen siendo esos dos.
        val chosen = legs.distinctBy { "${it.km}-${it.min}" }
            .sortedByDescending { it.top }
            .take(2)
        val kmSum = chosen.sumOf { it.km }
        val minSum = chosen.sumOf { it.min }
        // COP/km se calcula con el trayecto, no con la distancia de recogida.
        val tripKm = if (chosen.size >= 2) chosen.maxByOrNull { it.top }?.km else null
        // La recogida es el tramo más alto en pantalla. Con un solo tramo no es
        // posible saber si es la recogida o el viaje: se deja sin proximidad.
        val firstKm = if (chosen.size >= 2) chosen.minByOrNull { it.top }?.km else null
        // Coordenada del inicio de la ruta (solo si viene de líneas reales del OCR).
        val routeTop = if (hasPixelTops) chosen.minOfOrNull { it.top } else null

        // Direcciones: en la tarjeta de oferta van justo debajo de cada tramo.
        val usablePixels = hasPixelTops && chosen.all { it.top > 0 }
        val pickupLeg = if (chosen.size >= 2) chosen.minByOrNull { it.top } else null
        val destLeg = chosen.maxByOrNull { it.top }
        val pickupAddress = if (usablePixels && pickupLeg != null) {
            findAddressBelow(pickupLeg.top, destLeg?.top ?: Int.MAX_VALUE, allLines)
        } else null
        val destAddress = if (usablePixels && destLeg != null) {
            findAddressBelow(destLeg.top, Int.MAX_VALUE, allLines)
        } else null
        if (destAddress == null && destLeg != null) {
            val nearby = allLines
                .filter { it.top > destLeg.top && it.top - destLeg.top <= MAX_ADDRESS_GAP }
                .sortedBy { it.top }
                .joinToString(" || ") { "${it.top}:${it.text.take(28)}" }
            Log.d(TAG, "sin dirección destino (${destLeg.top}): $nearby")
        }
        if (pickupAddress == null && pickupLeg != null && destLeg != null) {
            val nearby = allLines
                .filter { it.top > pickupLeg.top && it.top < destLeg.top }
                .sortedBy { it.top }
                .joinToString(" || ") { "${it.top}:${it.text.take(28)}" }
            Log.d(TAG, "sin dirección recogida (${pickupLeg.top}-${destLeg.top}): $nearby")
        }
        return Trip(kmSum, tripKm, minSum, firstKm, routeTop, pickupAddress, destAddress)
    }

    private fun findAddressBelow(legTop: Int, beforeTop: Int, lines: List<LineInfo>): String? {
        val nearby = lines
            .filter { it.top > legTop + 4 && it.top < beforeTop && it.top - legTop <= MAX_ADDRESS_GAP }
            .sortedBy { it.top }
        if (nearby.isEmpty()) return null
        // Si alguna línea cercana menciona un municipio vecino, no resolver.
        if (nearby.any { isOutsideCali(it.text) }) return null

        // 1) Línea que parece una dirección real.
        val addrIdx = nearby.indexOfFirst { barrioIndex.looksLikeAddress(it.text) }
        if (addrIdx >= 0) {
            val addr = nearby[addrIdx]
            if (COMUNA_HINT.containsMatchIn(addr.text)) return addr.text.trim()
            // La comuna puede estar en una línea siguiente y, además, con el número
            // solo en la línea de abajo ("... Comuna" + "19").
            val comuna = findComunaText(nearby, addrIdx, addr.top)
            return if (comuna != null) AddressLines.joinComuna(addr.text, comuna) else addr.text.trim()
        }

        // 2) No hay dirección clara, pero puede haber una comuna (incluso partida)
        //    que permite mostrar la zona y dos barrios sugeridos.
        val coIdx = nearby.indexOfFirst { HAS_COMUNA.containsMatchIn(it.text) }
        if (coIdx < 0) return null
        return findComunaText(nearby, coIdx, nearby[coIdx].top)
    }

    /**
     * Devuelve "Comuna N" a partir de una línea cercana, tolerando que el número
     * haya quedado solo en la línea siguiente por un salto de línea del OCR.
     */
    private fun findComunaText(lines: List<LineInfo>, fromIdx: Int, anchorTop: Int): String? {
        for (i in fromIdx until lines.size) {
            val l = lines[i]
            if (l.top - anchorTop > MAX_COMUNA_GAP) break
            AddressLines.comunaText(l.text, lines.getOrNull(i + 1)?.text)?.let { return it }
        }
        return null
    }

    private data class Leg(val top: Int, val km: Double, val min: Double)

    private data class LineInfo(val top: Int, val text: String)

    private data class Trip(
        val kmSum: Double,
        val tripKm: Double?,
        val minSum: Double,
        val firstKm: Double?,
        val routeTop: Int?,
        val pickupAddress: String?,
        val destAddress: String?
    )

    private fun proxLimit(): Double = defaultPrefs().getFloat("prox", PROX_LIMIT.toFloat()).toDouble()

    private fun classifyProximity(firstKm: Double): String =
        if (firstKm <= proxLimit()) "Cerca" else "Lejos"

    private fun proximityColor(prox: String): Int = when (prox) {
        "Cerca" -> Color.rgb(76, 217, 100)
        "Regular" -> Color.rgb(255, 195, 0)
        else -> Color.rgb(255, 69, 58)
    }

    private fun classify(rate: Double): String =
        RateCalculator.classify(rate, normalMin(), normalMax())

    // Número de paradas/destinos SOLO si hay un número junto a "parada" o "destino".
    private fun extractStops(result: com.google.mlkit.vision.text.Text): Pair<Int, String>? {
        val numRe = Regex("""\d{1,2}""")
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val low = line.text.lowercase()
                val noun = when {
                    low.contains("destin") -> "destino"
                    low.contains("parad") -> "parada"
                    else -> continue // "1destino", "2 paradas", "Destinos", etc.
                }
                val m = numRe.find(ocrNumber(line.text)) ?: continue // "l destino"→"1 destino", "2 paradas", etc.
                Log.d(TAG, "STOPS: '${line.text}' -> ${m.value} ($noun)")
                return (m.value.toInt().coerceAtLeast(1)) to noun
            }
        }
        Log.d(TAG, "STOPS: sin paradas/destinos numerados")
        return null
    }

    private fun defaultPrefs(): SharedPreferences = getSharedPreferences("bo2_config", 0)

    private fun normalMin(): Double = defaultPrefs().getFloat("rate_min", RATE_NORMAL_MIN.toFloat()).toDouble()

    private fun normalMax(): Double = defaultPrefs().getFloat("rate_max", RATE_NORMAL_MAX.toFloat()).toDouble()

    // Una oferta real debe tener ruta, valores creíbles y la ruta debajo del precio.
    // Así un saldo o un precio suelto en pantalla no activa los cuadros.
    private fun isValidOffer(price: Double, trip: Trip, priceLine: Text.Line?): Boolean {
        if (price !in MIN_FARE..MAX_FARE) return false
        if (trip.kmSum !in MIN_TRIP_KM..MAX_TRIP_KM) return false
        if (trip.minSum !in MIN_TRIP_MIN..MAX_TRIP_MIN) return false
        val tripKm = trip.tripKm ?: return false
        if (tripKm !in MIN_TRIP_KM..MAX_TRIP_KM) return false
        // COP/km usa la distancia total: recogida + viaje (también si viene en metros).
        val perKm = RateCalculator.perKm(price, trip.kmSum) ?: return false
        if (perKm !in MIN_RATE_PER_KM..MAX_RATE_PER_KM) return false
        // Una recogida larguísima con un viaje corto es un tramo mal leído por el OCR.
        if (RateCalculator.unreasonablePickup(trip.firstKm, trip.tripKm)) return false
        // En las tarjetas de oferta el detalle de la ruta está debajo del precio.
        val priceBottom = priceLine?.boundingBox?.bottom
        val routeTop = trip.routeTop
        if (priceBottom != null && routeTop != null && routeTop < priceBottom) return false
        return true
    }

    private fun verdictColor(verdict: String): Int = when (verdict) {
        "BUENO" -> Color.rgb(76, 217, 100)
        "REGULAR" -> Color.rgb(255, 195, 0)
        else -> Color.rgb(255, 69, 58)
    }

    private val RED_COMUNAS = setOf("06", "01", "07", "13", "14", "15", "16", "20", "21", "22")
    private val ORANGE_COMUNAS = setOf("18", "02")
    private val OUTSIDE_CALI = setOf("YUMBO", "PALMIRA", "JAMUNDI", "CANDELARIA", "FLORIDA", "SALENTO", "GUABINAS", "GUABIN", "HORMIGUERO")

    private fun isOutsideCali(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val n = text.uppercase()
        return OUTSIDE_CALI.any { n.contains(it) }
    }

    private fun comunaColor(comuna: String?): Int = when {
        comuna == null -> Color.rgb(139, 149, 168)
        comuna in RED_COMUNAS -> Color.rgb(255, 69, 58)
        comuna in ORANGE_COMUNAS -> Color.rgb(255, 159, 10)
        else -> Color.rgb(76, 217, 100)
    }

    // Pinta una métrica. Si falta el dato muestra "—" en gris y sin chip de color.
    private fun renderMetric(value: TextView?, text: String?, color: Int?) {
        value?.text = text ?: "—"
        if (color != null) {
            value?.setTextColor(color)
            value?.background = metricChip(color)
        } else {
            value?.setTextColor(Color.rgb(139, 149, 168))
            value?.background = null
        }
    }

    private fun metricChip(color: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = 7f * resources.displayMetrics.density
        setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
    }

    private fun renderAddress(
        title: TextView?,
        value: TextView?,
        label: String,
        entry: BarrioIndex.Entry?,
        fallback: String?,
        isPickup: Boolean = false
    ) {
        val comuna = entry?.comuna?.toIntOrNull()?.toString()?.padStart(2, '0')
            ?: fallback?.let { COMUNA_HINT.find(it)?.groupValues?.get(1)?.toIntOrNull()?.toString()?.padStart(2, '0') }
        val barrio = entry?.barrio ?: fallback?.replace("\n", " ")?.trim()
        val outside = isOutsideCali(barrio) || isOutsideCali(fallback)
        val comunaColor = if (outside) Color.rgb(139, 149, 168) else comunaColor(comuna)
        title?.text = if (comuna != null) "$label · C${comuna.trimStart('0')}" else label
        title?.setTextColor(comunaColor)
        val zone = if (outside) null else (entry?.let { barrioIndex.zonaOf(it.barrio) }
            ?: comuna?.let { barrioIndex.zonaOfComuna(it) })
        val suggested = if (barrio == null || outside) emptyList() else (comuna?.let { barrioIndex.barriosOfComuna(it) } ?: emptyList())
        // Si el texto capturado es solo "Comuna N", no se muestra como nombre de barrio.
        val isComunaOnly = barrio?.matches(Regex("""(?i)^\s*comuna\s*\d{1,2}\s*$""")) == true
        val displayBarrio = if (isComunaOnly) null else barrio
        // Reintentar 3 veces antes de mostrar "Sin dirección".
        val missFrames = if (isPickup) pickupMissFrames else destMissFrames
        val hasInfo = displayBarrio != null || zone != null || suggested.isNotEmpty()
        if (!hasInfo) {
            if (isPickup) pickupMissFrames++ else destMissFrames++
        } else {
            if (isPickup) pickupMissFrames = 0 else destMissFrames = 0
        }
        val showSinDireccion = (if (isPickup) pickupMissFrames else destMissFrames) >= MAX_MISS_FRAMES
        value?.apply {
            text = when {
                outside -> (displayBarrio ?: "Fuera de Cali")
                displayBarrio != null && zone != null -> "$displayBarrio · $zone"
                displayBarrio != null -> displayBarrio
                suggested.isNotEmpty() && zone != null -> "${suggested.joinToString(" · ")} · $zone"
                suggested.isNotEmpty() -> suggested.joinToString(" · ")
                zone != null -> zone
                !hasInfo && showSinDireccion -> "Sin dirección"
                !hasInfo -> "—"
                else -> "Sin dirección"
            }
            if (outside) {
                setTextColor(Color.rgb(139, 149, 168))
            } else if (displayBarrio == null && zone == null && suggested.isEmpty()) {
                setTextColor(Color.rgb(139, 149, 168))
            } else if (zone != null && displayBarrio != null) {
                setTextColor(Color.WHITE)
                val full = text
                val idx = full.lastIndexOf(zone!!)
                val span = android.text.SpannableString(full)
                span.setSpan(
                    android.text.style.ForegroundColorSpan(comunaColor),
                    idx, idx + zone.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setText(span, TextView.BufferType.SPANNABLE)
            } else if (zone != null) {
                val span = android.text.SpannableString(text)
                span.setSpan(
                    android.text.style.ForegroundColorSpan(comunaColor),
                    0, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setText(span, TextView.BufferType.SPANNABLE)
            } else {
                setTextColor(Color.WHITE)
            }
        }
    }

    // Alerta (solo pitido) cuando una tarifa es BUENO.
    private fun alertGood() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2)
            mainHandler.postDelayed({ try { tone.release() } catch (_: Exception) {} }, 250)
        } catch (_: Exception) {}
    }

    private fun frameChanged(thumb: Bitmap): Boolean {
        val prev = prevThumb
        if (prev == null || prev.width != thumb.width || prev.height != thumb.height) return true
        val w = thumb.width
        val h = thumb.height
        val a = IntArray(w * h)
        val b = IntArray(w * h)
        thumb.getPixels(a, 0, w, 0, 0, w, h)
        prev.getPixels(b, 0, w, 0, 0, w, h)
        var changed = 0
        var i = 0
        while (i < a.size) {
            val pa = a[i]
            val pb = b[i]
            val mad = (
                abs(((pa shr 16) and 0xFF) - ((pb shr 16) and 0xFF)) +
                    abs(((pa shr 8) and 0xFF) - ((pb shr 8) and 0xFF)) +
                    abs((pa and 0xFF) - (pb and 0xFF))
                ) / 3
            if (mad > PIXEL_DIFF_THRESHOLD) changed++
            i++
        }
        val frac = changed.toFloat() / (w * h)
        Log.d(TAG, "diff=${"%.4f".format(frac)}")
        return frac > SCREEN_CHANGE_THRESHOLD
    }

    private fun grabBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val full = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            full.copyPixelsFromBuffer(buffer)
            return Bitmap.createBitmap(full, 0, 0, image.width, image.height)
        } finally {
            image.close()
        }
    }

    private fun scaleDown(src: Bitmap, targetWidth: Int): Bitmap {
        if (src.width <= targetWidth) return src
        val ratio = targetWidth.toFloat() / src.width
        val w = targetWidth
        val h = (src.height * ratio).toInt()
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun evaluate(result: com.google.mlkit.vision.text.Text) {
        // Detectar el diálogo de DiDi "Seguir aceptando solicitudes" por OCR y tocar.
        val ocrText = result.text.lowercase()
        val autoAcceptDialog = ocrText.contains("seguir aceptando solicitudes")
        if (autoAcceptDialog) {
            // Texto exacto que disparó la detección, para log y aviso en pantalla.
            val matchedLine = result.textBlocks
                .flatMap { it.lines }
                .map { it.text }
                .firstOrNull { line ->
                    line.lowercase().contains("seguir aceptando solicitudes")
                }
            val reason = matchedLine?.take(60) ?: ocrText.take(60)
            Log.i(TAG, "diálogo auto-aceptar detectado por OCR | visto='$reason'")
            DebugLog.i(TAG, "diálogo auto-aceptar detectado | visto='$reason'")
            mainHandler.post {
                val svc = AutoAcceptService.instance
                if (svc != null) {
                    val tapped = svc.triggerTap(reason)
                    Log.i(TAG, "auto-accept triggerTap=$tapped")
                    DebugLog.i(TAG, "auto-accept triggerTap=$tapped")
                } else {
                    Log.w(TAG, "servicio de accesibilidad no activo")
                    DebugLog.w(TAG, "auto-accept: servicio de accesibilidad no activo")
                }
            }
            // Ocultar el overlay de precio mientras está el diálogo.
            setOverlayVisible(false)
            return
        }

        // Auto-rechazo por OCR: si estamos en la ventana armada tras una oferta MALA y
        // aparece "Rechazo permitido" (o una X), tocar encima. Esto permite confirmar
        // el rechazo aunque el botón aparezca en un frame posterior al primer tap.
        if (maybeRejectViaOcr(result)) return

        // Buscar la linea con MAYOR altura que tenga formato de monto (precio grande).
        var bestLine: Text.Line? = null
        var bestHeight = 0f
        var totalLines = 0
        for (block in result.textBlocks) {
            for (line in block.lines) {
                totalLines++
                val text = line.text
                if (extractAmount(text) == null) continue
                val h = line.boundingBox?.height()?.toFloat() ?: 0f
                if (h > bestHeight) {
                    bestHeight = h
                    bestLine = line
                }
            }
        }

        val trip = extractTrip(result)
        val kmSum = trip?.kmSum
        val minSum = trip?.minSum
        val firstKm = trip?.firstKm
        val stopsInfo = extractStops(result)
        val bestAmount = bestLine?.text?.let { extractAmount(it) }
        val displayedRate = extractDisplayedRate(result.text)
        val priceChoice = choosePrice(result, bestAmount, kmSum, displayedRate)
        val amountStr = priceChoice?.text
        val price = priceChoice?.value
        val isOffer = price != null && trip != null && isValidOffer(price, trip, bestLine)

        val now = System.currentTimeMillis()
        if (now - lastLog > 2000) {
            lastLog = now
            Log.i(TAG, "lines=$totalLines bestAmt='$bestAmount' visibleRate=$displayedRate amt='$amountStr' price=$price km=$kmSum min=$minSum stops=${stopsInfo?.first} offer=$isOffer overlay=$overlayVisible")
            if (price != null && !isOffer) {
                Log.d(
                    TAG,
                    "oferta descartada amt=$amountStr km=$kmSum min=$minSum routeTop=${trip?.routeTop} priceBottom=${bestLine?.boundingBox?.bottom}"
                )
            }
        }

        if (price == null || amountStr == null) {
            // Sin precio: contar frames para ocultar el overlay.
            missFrames++
            pendingFrames = 0
            pendingPrice = null
            if (missFrames >= HIDE_AFTER_FRAMES) {
                shownPrice = null
                setOverlayVisible(false)
            }
            return
        }

        if (!isOffer) {
            // Hay un monto, pero no es una oferta de viaje (sin ruta creíble).
            // Si es el mismo monto ya mostrado se tolera una lectura sin ruta para
            // no parpadear; si es otro monto, se oculta de inmediato.
            missFrames++
            pendingFrames = 0
            pendingPrice = null
            val sameAmount = shownPrice == amountStr
            if (!sameAmount || missFrames >= INVALID_HIDE_AFTER_FRAMES) {
                shownPrice = null
                setOverlayVisible(false)
            }
            return
        }

        missFrames = 0
        // Las paradas se refrescan siempre que sea una oferta válida.
        val hasStops = stopsInfo != null
        stopsBox?.visibility = if (hasStops) android.view.View.VISIBLE else android.view.View.GONE
        if (hasStops) {
            renderMetric(stopsValue, stopsInfo!!.first.toString(), Color.rgb(255, 99, 99))
        } else {
            stopsValue?.text = ""
            stopsValue?.background = null
        }

        // Estabilidad: se muestra solo si aparece el mismo precio N frames seguidos.
        if (pendingPrice == amountStr) {
            pendingFrames++
        } else {
            pendingPrice = amountStr
            pendingFrames = 1
        }

        val rate = trip?.kmSum?.let { RateCalculator.perKm(price, it) }
        val verdict = rate?.let { classify(it) }

        // --- Auto-rechazo inmediato por tarifa baja (MALO) ---
        // Dispara en el PRIMER frame válido que cumple la condición, sin esperar estabilidad.
        if (verdict == "MALO") {
            val prefs = getSharedPreferences("bo2_config", MODE_PRIVATE)
            val autoRejectEnabled = prefs.getBoolean("auto_reject_enabled", false)
            if (autoRejectEnabled) {
                val reason = "rate=${rate?.let { "%.0f".format(it) }} < min=${normalMin().toInt()}"
                Log.i(TAG, "AUTO-RECHAZO disparado | $reason | price=$price km=$kmSum")
                DebugLog.i(TAG, "AUTO-RECHAZO disparado | $reason | price=$price km=$kmSum")
                // Armar ventana para tocar por OCR el botón "Rechazo permitido"/X.
                rejectArmedUntil = SystemClock.elapsedRealtime() + REJECT_ARM_MS
                // 1) OCR: tocar sobre las letras del botón de rechazo si está en pantalla.
                val ocrTapped = maybeRejectViaOcr(result)
                // 2) Fallback: zonas manuales configuradas (dispatchGesture por coordenada).
                if (!ocrTapped) {
                    mainHandler.post {
                        val svc = AutoAcceptService.instance
                        if (svc != null) {
                            val tapped = svc.triggerRejectTap(reason)
                            Log.i(TAG, "auto-reject triggerRejectTap=$tapped")
                            DebugLog.i(TAG, "auto-reject triggerRejectTap=$tapped")
                        } else {
                            Log.w(TAG, "servicio de accesibilidad no activo para auto-rechazo")
                            DebugLog.w(TAG, "auto-reject: servicio de accesibilidad no activo")
                        }
                    }
                } else {
                    DebugLog.i(TAG, "auto-reject por OCR (sobre el texto) | $reason")
                }
                // Loguear el rechazo con veredicto específico (escritura fuera del hilo principal)
                val logEnabled = prefs.getBoolean("offer_log_enabled", true)
                if (logEnabled) {
                    val entry = OfferLogEntry(
                        ts = System.currentTimeMillis(),
                        price = price,
                        kmSum = kmSum ?: 0.0,
                        tripKm = trip?.tripKm,
                        minSum = minSum ?: 0.0,
                        firstKm = firstKm,
                        prox = firstKm?.let { classifyProximity(it) },
                        rate = rate,
                        verdict = "RECHAZADO_POR_TARIFA",
                        stops = stopsInfo?.first,
                        stopsNoun = stopsInfo?.second,
                        pickupRaw = trip?.pickupAddress,
                        pickupBarrio = trip?.pickupAddress?.let { barrioIndex.resolve(it) }?.barrio,
                        pickupComuna = trip?.pickupAddress?.let { barrioIndex.resolve(it) }?.comuna,
                        destRaw = trip?.destAddress,
                        destBarrio = trip?.destAddress?.let { barrioIndex.resolve(it) }?.barrio,
                        destComuna = trip?.destAddress?.let { barrioIndex.resolve(it) }?.comuna,
                        displayedRate = displayedRate
                    )
                    logExecutor.execute { runCatching { offerLogger.append(entry) } }
                }
                DebugLog.i(TAG, "auto-rechazo: price=$price km=$kmSum reason='$reason'")
                // Opción B: mostrar el cálculo en pantalla un instante aunque ya se
                // rechazó. El overlay se auto-oculta cuando la oferta desaparece.
                val pickupAddress = trip?.pickupAddress
                val destAddress = trip?.destAddress
                if (pickupAddress != null || destAddress != null) {
                    val pickupEntry = pickupAddress?.let { barrioIndex.resolve(it) }
                    val destEntry = destAddress?.let { barrioIndex.resolve(it) }
                    setOverlayVisible(true)
                    renderAddress(inicioTitle, inicioValue, "Inicio", pickupEntry, pickupAddress, true)
                    renderAddress(destinoTitle, destinoValue, "Destino", destEntry, destAddress, false)
                    val prox = firstKm?.let { classifyProximity(it) }
                    val rateText = rate?.let { "%.0f".format(it) }
                    renderMetric(proxValue, prox, prox?.let { proximityColor(it) })
                    renderMetric(rateValue, rateText, verdict?.let { verdictColor(it) })
                    shownPrice = amountStr
                }
                // No esperar estabilidad ni volver a loguear: la oferta ya fue rechazada.
                return
            }
        }

        if (pendingFrames >= SHOW_AFTER_FRAMES) {
            val pickupAddress = trip?.pickupAddress
            val destAddress = trip?.destAddress
            // No mostrar el overlay con "—" mientras el OCR aún no tuvo tiempo de leer
            // las direcciones: se espera a tener al menos una.
            if (pickupAddress != null || destAddress != null) {
                val pickupEntry = pickupAddress?.let { barrioIndex.resolve(it) }
                val destEntry = destAddress?.let { barrioIndex.resolve(it) }

                setOverlayVisible(true)
                renderAddress(inicioTitle, inicioValue, "Inicio", pickupEntry, pickupAddress, true)
                renderAddress(destinoTitle, destinoValue, "Destino", destEntry, destAddress, false)

                val prox = firstKm?.let { classifyProximity(it) }
                val rateText = rate?.let { "%.0f".format(it) }
                renderMetric(proxValue, prox, prox?.let { proximityColor(it) })
                renderMetric(rateValue, rateText, verdict?.let { verdictColor(it) })

                if (shownPrice != amountStr) {
                    shownPrice = amountStr
                    Log.i(
                        TAG,
                        "RESULT price=$price km=$kmSum tripKm=${trip?.tripKm} min=$minSum prox=$prox rate=$rateText($verdict) stops=${stopsInfo?.first}"
                    )
                    Log.i(
                        TAG,
                        "ADDR inicio='$pickupAddress' -> ${pickupEntry?.barrio} (C${pickupEntry?.comuna}); destino='$destAddress' -> ${destEntry?.barrio} (C${destEntry?.comuna})"
                    )
                    // Persistir la oferta detectada para revisión offline posterior
                    // (escritura fuera del hilo principal para no causar ANR).
                    val logEnabled = getSharedPreferences("bo2_config", MODE_PRIVATE)
                        .getBoolean("offer_log_enabled", true)
                    if (logEnabled) {
                        val entry = OfferLogEntry(
                            ts = System.currentTimeMillis(),
                            price = price,
                            kmSum = kmSum ?: 0.0,
                            tripKm = trip?.tripKm,
                            minSum = minSum ?: 0.0,
                            firstKm = firstKm,
                            prox = prox,
                            rate = rate,
                            verdict = verdict,
                            stops = stopsInfo?.first,
                            stopsNoun = stopsInfo?.second,
                            pickupRaw = pickupAddress,
                            pickupBarrio = pickupEntry?.barrio,
                            pickupComuna = pickupEntry?.comuna,
                            destRaw = destAddress,
                            destBarrio = destEntry?.barrio,
                            destComuna = destEntry?.comuna,
                            displayedRate = displayedRate
                        )
                        logExecutor.execute { runCatching { offerLogger.append(entry) } }
                    }
                    DebugLog.i(
                        TAG,
                        "RESULT price=$price km=$kmSum tripKm=${trip?.tripKm} min=$minSum prox=$prox rate=$rateText($verdict) stops=${stopsInfo?.first}"
                    )
                    if (verdict == "BUENO") alertGood()
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Teardown
    // ------------------------------------------------------------------
    override fun onDestroy() {
        DebugLog.i(TAG, "OverlayService.onDestroy")
        AutoAcceptService.overlayActive = false
        stopDetection()
        stopCaptureResources()
        prevThumb?.recycle()
        prevThumb = null
        setOverlayVisible(false)
        overlayView = null
        overlayParams = null
        overlayBgView = null
        overlayBgParams = null
        recognizer.close()
        super.onDestroy()
    }

    private fun stopDetection() {
        detectionHandler?.removeCallbacksAndMessages(null)
        detectionThread?.quitSafely()
        detectionThread = null
        detectionHandler = null
    }

    private fun stopCaptureResources() {
        AutoAcceptService.overlayActive = false
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
    }
}