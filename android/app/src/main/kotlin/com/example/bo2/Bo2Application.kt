package com.example.bo2

import android.app.Application

/**
 * Application de la app. Instala el logger persistente lo antes posible para
 * capturar crashes y eventos de diagnóstico desde el arranque.
 */
class Bo2Application : Application() {
    override fun onCreate() {
        super.onCreate()
        DebugLog.install(this)
    }
}
