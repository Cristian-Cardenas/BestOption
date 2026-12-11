package com.example.bo2

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Servicio de accesibilidad que detecta la pantalla de DiDi Conductor
 * "Has rechazado varias solicitudes seguidas" y presiona automáticamente el botón
 * naranja "Seguir aceptando solicitudes".
 *
 * Requiere que el usuario active "BestOption" en Ajustes > Accesibilidad.
 *
 * Estrategia: ante cualquier cambio de ventana/contenido se programa un chequeo
 * corto (para dejar que la UI se asiente), se recorre el árbol de accesibilidad
 * (ventana activa + ventanas interactivas), se ubica el nodo por texto o
 * descripción y se hace click en el ancestro clickeable. Si ningún ancestro es
 * clickeable, se toca el centro del nodo con un gesto.
 */
class AutoAcceptService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val clickRunnable = Runnable { tryClick() }
    private var lastClick = 0L
    private var lastScanLog = 0L
    private var pickOverlayView: View? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        when (ev.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                handler.removeCallbacks(clickRunnable)
                handler.postDelayed(clickRunnable, SETTLE_MS)
            }
        }
    }

    private fun tryClick() {
        val now = System.currentTimeMillis()
        if (!overlayActive) return
        if (now - lastClick < DEBOUNCE_MS) return

        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            runCatching { windows }.getOrNull()?.forEach { w -> w.root?.let { add(it) } }
        }
        if (roots.isEmpty()) {
            Log.w(TAG, "sin raíz accesible (activeWindow=null)")
            return
        }

        // Diagnóstico: paquete activo y si aparecen palabras clave del diálogo.
        val activePkg = roots.firstOrNull()?.packageName?.toString()
        var foundAnyKeyword = false
        for (root in roots) {
            if (containsKeyword(root, listOf("solicitudes", "rechazado", "seguir", "recibir"))) {
                foundAnyKeyword = true
            }
        }
        Log.d(TAG, "scan pkg=$activePkg roots=${roots.size} keyword=$foundAnyKeyword")

        // Solo actuar si el diálogo de DiDi está realmente en pantalla.
        val dialogHits = roots.mapNotNull { findKeywordText(it, DIALOG_MARKER) }
        val dialogPresent = dialogHits.isNotEmpty()
        if (!dialogPresent) {
            if (now - lastScanLog > 5000) {
                lastScanLog = now
                Log.d(TAG, "sin diálogo de DiDi (pkg=$activePkg)")
            }
            return
        }
        val a11yReason = dialogHits.first().take(60)

        // Si el usuario definió una zona manual activa, tocar ahí.
        if (isUseManual(this) && hasManualTap(this)) {
            Log.i(TAG, "auto-click por accesibilidad | visto='$a11yReason' | pkg=$activePkg")
            if (tapManualPointCore("a11y: \"$a11yReason\"")) {
                lastClick = now
                Log.i(TAG, "click en zona manual")
                return
            }
        }

        for (root in roots) {
            val node = findByText(root, TARGET_TEXTS) ?: continue
            if (clickNode(node)) {
                lastClick = now
                Log.i(TAG, "click en 'Seguir aceptando solicitudes' (${node.text ?: node.contentDescription})")
                return
            }
        }
        if (now - lastScanLog > 5000) {
            lastScanLog = now
            // Muestra qué nodos con palabras clave existen para diagnosticar.
            val samples = mutableListOf<String>()
            for (root in roots) {
                collectKeywordSamples(root, samples)
                if (samples.size >= 6) break
            }
            Log.d(TAG, "sin botón visible todavía (raíces=${roots.size}, keyword=$foundAnyKeyword, samples=$samples)")
        }
    }

    private fun containsKeyword(root: AccessibilityNodeInfo, words: List<String>): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val n = queue.removeFirst()
            visited++
            val haystack = buildString {
                n.text?.let { append(it).append(' ') }
                n.contentDescription?.let { append(it).append(' ') }
            }.lowercase()
            if (words.any { haystack.contains(it) }) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    /** Devuelve el primer texto/descr. que contiene alguna palabra clave (para log/aviso). */
    private fun findKeywordText(root: AccessibilityNodeInfo, words: List<String>): String? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val n = queue.removeFirst()
            visited++
            val text = buildString {
                n.text?.let { append(it).append(' ') }
                n.contentDescription?.let { append(it) }
            }.trim()
            if (text.isNotEmpty() && words.any { text.lowercase().contains(it) }) return text
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    /** Recorre el árbol (BFS) y devuelve el mejor nodo candidato. */
    private fun findByText(root: AccessibilityNodeInfo, needles: List<String>): AccessibilityNodeInfo? {
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            val haystack = buildString {
                node.text?.let { append(it).append(' ') }
                node.contentDescription?.let { append(it).append(' ') }
            }.lowercase()
            if (needles.any { haystack.contains(it) }) {
                candidates.add(node)
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        if (candidates.isEmpty()) return null
        // Priorizar los que contienen "seguir" o "aceptando".
        val preferred = candidates.firstOrNull { n ->
            val t = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").lowercase()
            t.contains("seguir") || t.contains("aceptando")
        }
        return preferred ?: candidates.first()
    }

    /** Hace click en el nodo o en su ancestro clickeable; si no, toca su centro con un gesto. */
    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < MAX_PARENT_DEPTH) {
            if (current.isEnabled) {
                if (current.isClickable &&
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                ) {
                    showTapIndicator(current)
                    return true
                }
                // Algunos botones de Compose exponen la acción aunque isClickable sea false.
                if (current.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } &&
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                ) {
                    showTapIndicator(current)
                    return true
                }
            }
            current = current.parent
            depth++
        }
        return tapCenter(node)
    }

    /** Fallback: toca el centro del nodo con un gesto real (requiere canPerformGestures). */
    private fun tapCenter(node: AccessibilityNodeInfo): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return false
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) return false
        showTapIndicator(rect)
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 80L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /** Muestra un círculo naranja breve en pantalla para que se vea dónde se tocó. */
    private fun showTapIndicator(node: AccessibilityNodeInfo) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) return
        showTapIndicator(rect)
    }

    private fun showTapIndicator(rect: Rect) {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val density = resources.displayMetrics.density
        // Tamaño real del toque: ~10dp (el gesto es un punto único, no un área)
        val size = (10 * density).toInt()
        val view = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(180, 255, 140, 0))
                setStroke((2 * density).toInt(), Color.argb(220, 255, 140, 0))
            }
        }
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = rect.exactCenterX().toInt() - size / 2
            y = rect.exactCenterY().toInt() - size / 2
        }
        try {
            wm.addView(view, params)
            Handler(Looper.getMainLooper()).postDelayed({
                try { wm.removeView(view) } catch (_: Exception) { }
            }, 300)
        } catch (_: Exception) { }
    }

    private fun collectKeywordSamples(root: AccessibilityNodeInfo, out: MutableList<String>) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES && out.size < 6) {
            val n = queue.removeFirst()
            visited++
            val text = n.text?.toString() ?: n.contentDescription?.toString()
            if (!text.isNullOrBlank()) {
                val low = text.lowercase()
                if (low.contains("solicitudes") || low.contains("rechazado") ||
                    low.contains("seguir") || low.contains("recibir") || low.contains("desconect")
                ) {
                    if (text !in out) out.add(text.take(40))
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
    }
    /** Activa el modo "elegir punto de click": muestra un overlay a pantalla completa
     *  que captura el próximo toque y lo guarda como zona de click manual. */
    fun startPickMode() {
        if (pickOverlayView != null) return
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "sin permiso de overlay para modo pick")
            return
        }
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val density = resources.displayMetrics.density
        val root = android.widget.FrameLayout(this)
        val cross = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(120, 255, 140, 0))
                setStroke((3 * density).toInt(), Color.argb(220, 255, 140, 0))
            }
        }
        val label = android.widget.TextView(this).apply {
            text = "Toca donde está el botón naranja"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(Color.argb(180, 0, 0, 0))
            }
        }
        val params = android.widget.FrameLayout.LayoutParams(
            (64 * density).toInt(), (64 * density).toInt(), Gravity.CENTER
        )
        root.addView(cross, params)
        val labelParams = android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER or Gravity.TOP
        ).apply { topMargin = (80 * density).toInt() }
        root.addView(label, labelParams)

        val overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            0, // touchable
            PixelFormat.TRANSLUCENT
        )
        root.setOnTouchListener { _, ev ->
            if (ev.action == android.view.MotionEvent.ACTION_DOWN) {
                setManualTap(this, ev.rawX.toInt(), ev.rawY.toInt())
                setUseManual(this, true)
                stopPickMode()
                // Feedback visual breve
                showTapIndicator(android.graphics.Rect(
                    (ev.rawX - 32 * density).toInt(),
                    (ev.rawY - 32 * density).toInt(),
                    (ev.rawX + 32 * density).toInt(),
                    (ev.rawY + 32 * density).toInt()
                ))
                Log.i(TAG, "zona manual guardada: ${ev.rawX.toInt()}, ${ev.rawY.toInt()}")
            }
            true
        }
        try {
            wm.addView(root, overlayParams)
            pickOverlayView = root
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo mostrar overlay pick: $e")
        }
    }

    fun stopPickMode() {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        pickOverlayView?.let { v ->
            try { wm.removeView(v) } catch (_: Exception) { }
        }
        pickOverlayView = null
    }

    /** Dispara el toque (manual o por nodo) desde fuera (p. ej. por OCR del overlay). */
    fun triggerTap(reason: String = ""): Boolean {
        if (!overlayActive) return false
        val now = System.currentTimeMillis()
        if (now - lastClick < DEBOUNCE_MS) return false
        // Zona manual: toca ahí si existe (es la predeterminada).
        if (hasManualTap(this) && isUseManual(this)) {
            if (tapManualPointCore("ocr: \"$reason\"")) {
                lastClick = now
                Log.i(TAG, "click en zona manual (OCR) | visto='$reason'")
                return true
            }
        }
        return false
    }

    /** Núcleo del toque en la zona manual (sin chequeo de activación). */
    private fun tapManualPointCore(reason: String = ""): Boolean {
        val pt = getManualTap(this) ?: return false
        if (pt.first < 0 || pt.second < 0) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val density = resources.displayMetrics.density
        val x = pt.first.toFloat()
        val y = pt.second.toFloat()
        showTapIndicator(android.graphics.Rect(
            (x - 32 * density).toInt(), (y - 32 * density).toInt(),
            (x + 32 * density).toInt(), (y + 32 * density).toInt()
        ))
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 80L))
            .build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "gesto completado")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "gesto cancelado")
            }
        }, handler)
        Log.i(TAG, "dispatchGesture=$ok para ($x,$y)")
        return ok
    }

    override fun onInterrupt() {
        handler.removeCallbacks(clickRunnable)
        Log.w(TAG, "servicio interrumpido")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "servicio de accesibilidad conectado")
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacks(clickRunnable)
        stopPickMode()
        super.onDestroy()
    }

    /** Dispara el toque de RECHAZO desde fuera (p. ej. por OCR del overlay cuando la oferta es MALA). */
    fun triggerRejectTap(reason: String = ""): Boolean {
        if (!overlayActive) return false
        val now = System.currentTimeMillis()
        if (now - lastClick < DEBOUNCE_MS) return false
        // Zona manual de rechazo: toca ahí si existe.
        if (AutoAcceptService.hasRejectManualTap(this) && AutoAcceptService.isUseRejectManual(this)) {
            if (tapRejectManualPointCore("ocr: \"$reason\"")) {
                lastClick = now
                Log.i(TAG, "click RECHAZO en zona manual (OCR) | visto='$reason'")
                return true
            }
        }
        return false
    }

    /** Núcleo del toque en la zona manual de rechazo (sin chequeo de activación). */
    private fun tapRejectManualPointCore(reason: String = ""): Boolean {
        val pt = AutoAcceptService.getRejectManualTap(this) ?: return false
        if (pt.first < 0 || pt.second < 0) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val density = resources.displayMetrics.density
        val x = pt.first.toFloat()
        val y = pt.second.toFloat()
        showTapIndicator(android.graphics.Rect(
            (x - 32 * density).toInt(), (y - 32 * density).toInt(),
            (x + 32 * density).toInt(), (y + 32 * density).toInt()
        ))
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 80L))
            .build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "gesto RECHAZO completado")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "gesto RECHAZO cancelado")
            }
        }, handler)
        Log.i(TAG, "dispatchGesture RECHAZO=$ok para ($x,$y)")
        return ok
    }

    /** Inicia modo pick para la zona de RECHAZO (botón "No gracias"/"Rechazar"). */
    fun startRejectPickMode() {
        if (pickOverlayView != null) return
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "sin permiso de overlay para modo pick rechazo")
            return
        }
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val density = resources.displayMetrics.density
        val root = android.widget.FrameLayout(this)
        val cross = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(120, 255, 69, 58)) // rojo para rechazo
                setStroke((3 * density).toInt(), Color.argb(220, 255, 69, 58))
            }
        }
        val label = android.widget.TextView(this).apply {
            text = "Toca donde está el botón RECHAZAR / No gracias"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(Color.argb(180, 0, 0, 0))
            }
        }
        val params = android.widget.FrameLayout.LayoutParams(
            (64 * density).toInt(), (64 * density).toInt(), Gravity.CENTER
        )
        root.addView(cross, params)
        val labelParams = android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER or Gravity.TOP
        ).apply { topMargin = (80 * density).toInt() }
        root.addView(label, labelParams)

        val overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            0, // touchable
            PixelFormat.TRANSLUCENT
        )
        root.setOnTouchListener { _, ev ->
            if (ev.action == android.view.MotionEvent.ACTION_DOWN) {
                AutoAcceptService.setRejectManualTap(this, ev.rawX.toInt(), ev.rawY.toInt())
                AutoAcceptService.setUseRejectManual(this, true)
                stopPickMode()
                // Feedback visual breve
                showTapIndicator(android.graphics.Rect(
                    (ev.rawX - 32 * density).toInt(),
                    (ev.rawY - 32 * density).toInt(),
                    (ev.rawX + 32 * density).toInt(),
                    (ev.rawY + 32 * density).toInt()
                ))
                Log.i(TAG, "zona manual RECHAZO guardada: ${ev.rawX.toInt()}, ${ev.rawY.toInt()}")
            }
            true
        }
        try {
            wm.addView(root, overlayParams)
            pickOverlayView = root
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo mostrar overlay pick rechazo: $e")
        }
    }

    companion object {
        @Volatile
        var instance: AutoAcceptService? = null
            private set

        /** Solo se permite el auto-click cuando el overlay/OCR (servicio) está activo. */
        @Volatile
        var overlayActive: Boolean = false

        private const val TAG = "BO2AutoAccept"
        private val TARGET_TEXTS = listOf("seguir aceptando solicitudes")
        private val DIALOG_MARKER = listOf("seguir aceptando solicitudes")
        private const val DEBOUNCE_MS = 2000L
        private const val SETTLE_MS = 200L
        private const val MAX_NODES = 400
        private const val MAX_PARENT_DEPTH = 8
        private const val PREFS = "bo2_config"
        private const val KEY_TAP_X = "tap_x"
        private const val KEY_TAP_Y = "tap_y"
        private const val KEY_USE_MANUAL = "use_manual_tap"
        // Zona de click manual para RECHAZAR ofertas (botón "No gracias"/"Rechazar")
        private const val KEY_REJECT_TAP_X = "reject_tap_x"
        private const val KEY_REJECT_TAP_Y = "reject_tap_y"
        private const val KEY_USE_REJECT_MANUAL = "use_reject_manual_tap"
        // Toggle auto-rechazo por tarifa baja
        private const val KEY_AUTO_REJECT_ENABLED = "auto_reject_enabled"

        fun openSettingsIntent(): Intent =
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

        fun hasManualTap(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            return p.contains(KEY_TAP_X) && p.contains(KEY_TAP_Y)
        }

        fun getManualTap(context: android.content.Context): Pair<Int, Int>? {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (!p.contains(KEY_TAP_X) || !p.contains(KEY_TAP_Y)) return null
            return p.getInt(KEY_TAP_X, -1) to p.getInt(KEY_TAP_Y, -1)
        }

        fun setManualTap(context: android.content.Context, x: Int, y: Int) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putInt(KEY_TAP_X, x).putInt(KEY_TAP_Y, y).apply()
        }

        fun clearManualTap(context: android.content.Context) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().remove(KEY_TAP_X).remove(KEY_TAP_Y).remove(KEY_USE_MANUAL).apply()
        }

        fun isUseManual(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (p.contains(KEY_TAP_X) && p.contains(KEY_TAP_Y)) {
                // Si existe zona guardada y nunca se desactivó explícitamente, es la predeterminada.
                if (!p.contains(KEY_USE_MANUAL)) return true
            }
            return p.getBoolean(KEY_USE_MANUAL, false)
        }

        fun setUseManual(context: android.content.Context, v: Boolean) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_USE_MANUAL, v).apply()
        }

        // --- Reject tap zone ---
        fun hasRejectManualTap(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            return p.contains(KEY_REJECT_TAP_X) && p.contains(KEY_REJECT_TAP_Y)
        }

        fun getRejectManualTap(context: android.content.Context): Pair<Int, Int>? {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (!p.contains(KEY_REJECT_TAP_X) || !p.contains(KEY_REJECT_TAP_Y)) return null
            return p.getInt(KEY_REJECT_TAP_X, -1) to p.getInt(KEY_REJECT_TAP_Y, -1)
        }

        fun setRejectManualTap(context: android.content.Context, x: Int, y: Int) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putInt(KEY_REJECT_TAP_X, x).putInt(KEY_REJECT_TAP_Y, y).apply()
        }

        fun clearRejectManualTap(context: android.content.Context) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().remove(KEY_REJECT_TAP_X).remove(KEY_REJECT_TAP_Y).remove(KEY_USE_REJECT_MANUAL).apply()
        }

        fun isUseRejectManual(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (p.contains(KEY_REJECT_TAP_X) && p.contains(KEY_REJECT_TAP_Y)) {
                if (!p.contains(KEY_USE_REJECT_MANUAL)) return true
            }
            return p.getBoolean(KEY_USE_REJECT_MANUAL, false)
        }

        fun setUseRejectManual(context: android.content.Context, v: Boolean) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_USE_REJECT_MANUAL, v).apply()
        }

        // --- Auto-reject toggle ---
        fun isAutoRejectEnabled(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            return p.getBoolean(KEY_AUTO_REJECT_ENABLED, false)
        }

        fun setAutoRejectEnabled(context: android.content.Context, v: Boolean) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_REJECT_ENABLED, v).apply()
        }
    }
}
