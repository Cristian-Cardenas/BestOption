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

/**
 * Servicio de accesibilidad que detecta la pantalla de DiDi Conductor
 * "Has rechazado varias solicitudes seguidas" y presiona automáticamente el botón
 * naranja "Seguir aceptando solicitudes".
 *
 * Requiere que el usuario active "BestOption" en Ajustes > Accesibilidad.
 *
 * Estrategia: NO se usa el árbol de nodos de accesibilidad (los botones de DiDi
 * dibujados en WebView/Flutter no exponen nodos). La detección se hace por OCR en
 * OverlayService, que llama aquí para tocar coordenadas concretas con
 * dispatchGesture, o zonas manuales configuradas por el usuario.
 */
class AutoAcceptService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastClick = 0L
    private var pickOverlayView: View? = null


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

    /** Dispara el toque de aceptación en la zona manual desde fuera (p. ej. por OCR del overlay). */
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

    /**
     * Toca un punto concreto de la pantalla (coords reales) vía dispatchGesture.
     * Usado por el auto-rechazo por OCR para tocar sobre el texto "Rechazo permitido".
     */
    fun tapScreenPoint(x: Float, y: Float, label: String = "ocr"): Boolean {
        if (!overlayActive) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        if (x < 0f || y < 0f) return false
        val now = System.currentTimeMillis()
        if (now - lastClick < DEBOUNCE_MS) return false
        val ok = dispatchRejectTapAt(x, y, label)
        if (ok) {
            lastClick = now
            Log.i(TAG, "tapScreenPoint '$label' en ($x,$y)")
        }
        return ok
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
        Log.w(TAG, "servicio interrumpido")
    }

    // El árbol de nodos de accesibilidad no se usa (los botones de DiDi no exponen
    // nodos). La detección/tap se hace por OCR desde OverlayService.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // sin acción
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "servicio de accesibilidad conectado")
        DebugLog.i(TAG, "servicio de accesibilidad conectado")
    }

    override fun onDestroy() {
        instance = null
        stopPickMode()
        DebugLog.i(TAG, "servicio de accesibilidad destruido")
        super.onDestroy()
    }

    /** Dispara los toques de RECHAZO desde fuera (p. ej. por OCR del overlay cuando la oferta es MALA). */
    fun triggerRejectTap(reason: String = ""): Boolean {
        if (!overlayActive) return false
        val now = System.currentTimeMillis()
        if (now - lastClick < DEBOUNCE_MS) return false

        val useZone1 = AutoAcceptService.hasRejectManualTap(this) && AutoAcceptService.isUseRejectManual(this)
        val useZone2 = AutoAcceptService.hasReject2ManualTap(this) && AutoAcceptService.isUseReject2Manual(this)
        val pt1 = if (useZone1) AutoAcceptService.getRejectManualTap(this) else null
        val pt2 = if (useZone2) AutoAcceptService.getReject2ManualTap(this) else null

        // A) DOBLE TAP configurado (2 zonas): toca zona1 y, apenas termina, zona2.
        //    Sin delay artificial (el segundo tap sale en el onCompleted del primero).
        if (pt1 != null && pt2 != null) {
            val ok = dispatchRejectTapAt(pt1.first.toFloat(), pt1.second.toFloat(), "tap1(rechazo)") {
                dispatchRejectTapAt(pt2.first.toFloat(), pt2.second.toFloat(), "tap2(rechazo)")
            }
            if (ok) {
                lastClick = now
                DebugLog.i(TAG, "doble tap RECHAZO (2 zonas) | visto='$reason'")
                return true
            }
        }

        // B) Fallback: una sola zona manual (dispatchGesture) y, si hay 2ª zona, se encadena.
        if (pt1 != null) {
            val ok = dispatchRejectTapAt(pt1.first.toFloat(), pt1.second.toFloat(), "tap1(rechazo)") {
                pt2?.let { dispatchRejectTapAt(it.first.toFloat(), it.second.toFloat(), "tap2(rechazo)") }
            }
            if (ok) {
                lastClick = now
                DebugLog.i(TAG, "tap RECHAZO en zona manual | visto='$reason'")
                return true
            }
        }

        // D) Solo una 2ª zona (sin 1ª ni nodo): la usamos sola.
        if (pt2 != null) {
            val ok = dispatchRejectTapAt(pt2.first.toFloat(), pt2.second.toFloat(), "tap2(rechazo)")
            if (ok) {
                lastClick = now
                DebugLog.i(TAG, "tap RECHAZO en 2ª zona (única)")
                return true
            }
        }

        DebugLog.w(TAG, "rechazo: sin zonas manuales configuradas")
        return false
    }

    /** Dispara un toque puntual (dispatchGesture) en (x,y). `onDone` se ejecuta al completar
     *  el gesto (para encadenar un segundo tap sin delay artificial). */
    private fun dispatchRejectTapAt(x: Float, y: Float, label: String, onDone: (() -> Unit)? = null): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        if (x < 0f || y < 0f) return false
        val density = resources.displayMetrics.density
        showTapIndicator(android.graphics.Rect(
            (x - 16 * density).toInt(), (y - 16 * density).toInt(),
            (x + 16 * density).toInt(), (y + 16 * density).toInt()
        ))
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "gesto RECHAZO '$label' completado")
                onDone?.invoke()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "gesto RECHAZO '$label' cancelado")
            }
        }, handler)
        Log.i(TAG, "dispatchGesture '$label'=$ok para ($x,$y)")
        return ok
    }

    /** Inicia modo pick para la zona de RECHAZO (botón "No gracias"/"Rechazar").
     *  `slot`=1: zona principal (o único tap). `slot`=2: segundo tap del doble tap. */
    fun startRejectPickMode(slot: Int = 1) {
        if (pickOverlayView != null) return
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "sin permiso de overlay para modo pick rechazo")
            return
        }
        val pickSlot = if (slot == 2) 2 else 1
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
            text = if (pickSlot == 2)
                "Toca el SEGUNDO punto de rechazo (confirmar \"Rechazo permitido\")"
            else
                "Toca donde está el botón RECHAZAR / No gracias"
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
                val x = ev.rawX.toInt()
                val y = ev.rawY.toInt()
                if (pickSlot == 2) {
                    AutoAcceptService.setReject2ManualTap(this, x, y)
                    AutoAcceptService.setUseReject2Manual(this, true)
                } else {
                    AutoAcceptService.setRejectManualTap(this, x, y)
                    AutoAcceptService.setUseRejectManual(this, true)
                }
                stopPickMode()
                // Feedback visual breve
                showTapIndicator(android.graphics.Rect(
                    (ev.rawX - 32 * density).toInt(),
                    (ev.rawY - 32 * density).toInt(),
                    (ev.rawX + 32 * density).toInt(),
                    (ev.rawY + 32 * density).toInt()
                ))
                Log.i(TAG, "zona manual RECHAZO${if (pickSlot == 2) " #2" else ""} guardada: $x, $y")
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
        private const val DEBOUNCE_MS = 2000L
        private const val PREFS = "bo2_config"
        private const val KEY_TAP_X = "tap_x"
        private const val KEY_TAP_Y = "tap_y"
        private const val KEY_USE_MANUAL = "use_manual_tap"
        // Zona de click manual para RECHAZAR ofertas (botón "No gracias"/"Rechazar")
        private const val KEY_REJECT_TAP_X = "reject_tap_x"
        private const val KEY_REJECT_TAP_Y = "reject_tap_y"
        private const val KEY_USE_REJECT_MANUAL = "use_reject_manual_tap"
        // Segunda zona de click para rechazo (doble tap: X -> confirmar "Rechazo permitido")
        private const val KEY_REJECT2_TAP_X = "reject2_tap_x"
        private const val KEY_REJECT2_TAP_Y = "reject2_tap_y"
        private const val KEY_USE_REJECT2_MANUAL = "use_reject2_manual_tap"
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

        // --- Segunda zona de RECHAZO (doble tap) ---
        fun hasReject2ManualTap(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            return p.contains(KEY_REJECT2_TAP_X) && p.contains(KEY_REJECT2_TAP_Y)
        }

        fun getReject2ManualTap(context: android.content.Context): Pair<Int, Int>? {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (!p.contains(KEY_REJECT2_TAP_X) || !p.contains(KEY_REJECT2_TAP_Y)) return null
            return p.getInt(KEY_REJECT2_TAP_X, -1) to p.getInt(KEY_REJECT2_TAP_Y, -1)
        }

        fun setReject2ManualTap(context: android.content.Context, x: Int, y: Int) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putInt(KEY_REJECT2_TAP_X, x).putInt(KEY_REJECT2_TAP_Y, y).apply()
        }

        fun clearReject2ManualTap(context: android.content.Context) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().remove(KEY_REJECT2_TAP_X).remove(KEY_REJECT2_TAP_Y).remove(KEY_USE_REJECT2_MANUAL).apply()
        }

        fun isUseReject2Manual(context: android.content.Context): Boolean {
            val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (p.contains(KEY_REJECT2_TAP_X) && p.contains(KEY_REJECT2_TAP_Y)) {
                if (!p.contains(KEY_USE_REJECT2_MANUAL)) return true
            }
            return p.getBoolean(KEY_USE_REJECT2_MANUAL, false)
        }

        fun setUseReject2Manual(context: android.content.Context, v: Boolean) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_USE_REJECT2_MANUAL, v).apply()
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
