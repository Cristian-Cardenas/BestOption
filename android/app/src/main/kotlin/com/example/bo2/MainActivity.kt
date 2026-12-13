package com.example.bo2

import android.content.Intent
import android.media.projection.MediaProjectionManager
import java.io.File
import android.net.Uri
import android.os.Build
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val channelName = "com.example.bo2/overlay"
    private val requestCaptureCode = 8791

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        DebugLog.install(this)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName).setMethodCallHandler { call, result ->
            when (call.method) {
                "isOverlayPermissionGranted" -> result.success(Settings.canDrawOverlays(this))
                "requestOverlayPermission" -> {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    result.success(null)
                }
                "startOverlay" -> {
                    if (!Settings.canDrawOverlays(this)) {
                        result.error("PERMISSION_DENIED", "Concede el permiso de superposición en Ajustes.", null)
                    } else {
                        if (Build.VERSION.SDK_INT >= 33) {
                            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 42)
                        }
                        // Pedir consentimiento de captura de pantalla (MediaProjection).
                        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        startActivityForResult(mpm.createScreenCaptureIntent(), requestCaptureCode)
                        result.success(null)
                    }
                }
                "stopOverlay" -> {
                    stopService(Intent(this, OverlayService::class.java))
                    result.success(null)
                }
                "getConfig" -> {
                    val prefs = getSharedPreferences("bo2_config", MODE_PRIVATE)
                    result.success(
                        mapOf(
                            "rateMin" to prefs.getFloat("rate_min", 1300f),
                            "rateMax" to prefs.getFloat("rate_max", 1500f),
                            "prox" to prefs.getFloat("prox", 2.0f)
                        )
                    )
                }
                "saveConfig" -> {
                    val min = (call.argument<Double>("rateMin") ?: 1300.0).toFloat()
                    val max = (call.argument<Double>("rateMax") ?: 1500.0).toFloat()
                    val prox = (call.argument<Double>("prox") ?: 2.0).toFloat()
                    getSharedPreferences("bo2_config", MODE_PRIVATE).edit()
                        .putFloat("rate_min", min)
                        .putFloat("rate_max", max)
                        .putFloat("prox", prox)
                        .apply()
                    result.success(null)
                }
                "resetConfig" -> {
                    getSharedPreferences("bo2_config", MODE_PRIVATE).edit()
                        .putFloat("rate_min", 1300f)
                        .putFloat("rate_max", 1500f)
                        .putFloat("prox", 2.0f)
                        .apply()
                    result.success(null)
                }
                "getOfferLog" -> result.success(offerLogger().readAll())
                "getOfferLogCount" -> result.success(offerLogger().count())
                "clearOfferLog" -> {
                    offerLogger().clear()
                    result.success(null)
                }
                // --- Diagnóstico (log persistente) ---
                "getDebugLog" -> result.success(DebugLog.read())
                "getDebugLogCount" -> result.success(DebugLog.count())
                "clearDebugLog" -> {
                    DebugLog.clear()
                    result.success(null)
                }
                "getOfferLogEnabled" -> {
                    val enabled = getSharedPreferences("bo2_config", MODE_PRIVATE)
                        .getBoolean("offer_log_enabled", true)
                    result.success(enabled)
                }
                "setOfferLogEnabled" -> {
                    val enabled = call.argument<Boolean>("enabled") ?: true
                    getSharedPreferences("bo2_config", MODE_PRIVATE).edit()
                        .putBoolean("offer_log_enabled", enabled)
                        .apply()
                    result.success(null)
                }
                "openAccessibilitySettings" -> {
                    startActivity(AutoAcceptService.openSettingsIntent())
                    result.success(null)
                }
                "isAccessibilityServiceEnabled" -> {
                    val enabled = Settings.Secure.getString(
                        contentResolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                    )?.contains(packageName) ?: false
                    result.success(enabled)
                }
                "startPickTapLocation" -> {
                    val svc = AutoAcceptService.instance
                    if (svc == null) {
                        result.error("SERVICE_DISABLED", "Activa la accesibilidad primero.", null)
                    } else {
                        svc.startPickMode()
                        result.success(null)
                    }
                }
                "stopPickTapLocation" -> {
                    AutoAcceptService.instance?.stopPickMode()
                    result.success(null)
                }
                "getManualTap" -> {
                    val pt = AutoAcceptService.getManualTap(this)
                    result.success(if (pt == null) null else mapOf("x" to pt.first, "y" to pt.second))
                }
                "hasManualTap" -> result.success(AutoAcceptService.hasManualTap(this))
                "isUseManualTap" -> result.success(AutoAcceptService.isUseManual(this))
                "setUseManualTap" -> {
                    AutoAcceptService.setUseManual(this, call.argument("value") as? Boolean ?: false)
                    result.success(null)
                }
                "clearManualTap" -> {
                    AutoAcceptService.clearManualTap(this)
                    result.success(null)
                }
                // --- Reject tap zone ---
                "startPickRejectTapLocation" -> {
                    val svc = AutoAcceptService.instance
                    if (svc == null) {
                        result.error("SERVICE_DISABLED", "Activa la accesibilidad primero.", null)
                    } else {
                        svc.startRejectPickMode(call.argument("slot") as? Int ?: 1)
                        result.success(null)
                    }
                }
                "getRejectManualTap" -> {
                    val pt = AutoAcceptService.getRejectManualTap(this)
                    result.success(if (pt == null) null else mapOf("x" to pt.first, "y" to pt.second))
                }
                "hasRejectManualTap" -> result.success(AutoAcceptService.hasRejectManualTap(this))
                "isUseRejectManualTap" -> result.success(AutoAcceptService.isUseRejectManual(this))
                "setUseRejectManualTap" -> {
                    AutoAcceptService.setUseRejectManual(this, call.argument("value") as? Boolean ?: false)
                    result.success(null)
                }
                "clearRejectManualTap" -> {
                    AutoAcceptService.clearRejectManualTap(this)
                    result.success(null)
                }
                // --- 2ª zona de rechazo (doble tap) ---
                "getReject2ManualTap" -> {
                    val pt = AutoAcceptService.getReject2ManualTap(this)
                    result.success(if (pt == null) null else mapOf("x" to pt.first, "y" to pt.second))
                }
                "isUseReject2ManualTap" -> result.success(AutoAcceptService.isUseReject2Manual(this))
                "setUseReject2ManualTap" -> {
                    AutoAcceptService.setUseReject2Manual(this, call.argument("value") as? Boolean ?: false)
                    result.success(null)
                }
                "clearReject2ManualTap" -> {
                    AutoAcceptService.clearReject2ManualTap(this)
                    result.success(null)
                }
                // --- Auto-reject toggle ---
                "isAutoRejectEnabled" -> result.success(AutoAcceptService.isAutoRejectEnabled(this))
                "setAutoRejectEnabled" -> {
                    AutoAcceptService.setAutoRejectEnabled(this, call.argument("value") as? Boolean ?: false)
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }
    }

    private fun offerLogger() = OfferLogger(File(filesDir, "offers_log.jsonl"))

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCaptureCode) {
            val serviceIntent = Intent(this, OverlayService::class.java)
            if (resultCode == RESULT_OK && data != null) {
                // El usuario autorizó capturar la pantalla.
                serviceIntent.putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
                serviceIntent.putExtra(OverlayService.EXTRA_RESULT_DATA, data)
            } else {
                // Sin captura: solo el overlay.
                serviceIntent.putExtra(OverlayService.EXTRA_RESULT_CODE, RESULT_CANCELED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            // La app se queda en primer plano para que el usuario pueda ver el estado.
        }
    }
}