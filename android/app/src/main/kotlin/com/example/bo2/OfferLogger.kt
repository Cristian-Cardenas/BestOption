package com.example.bo2

import java.io.File

/**
 * Persiste ofertas detectadas en un archivo local (JSONL) del dispositivo, para
 * poder revisarlas después aunque la app se haya usado sin conexión al PC.
 */
class OfferLogger(private val logFile: File) {
    @Synchronized
    fun append(entry: OfferLogEntry) {
        val parent = logFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        logFile.appendText(OfferLogFormatter.toJson(entry) + "\n", Charsets.UTF_8)
    }

    @Synchronized
    fun readAll(): String =
        if (logFile.exists()) logFile.readText(Charsets.UTF_8) else ""

    @Synchronized
    fun count(): Int =
        if (logFile.exists()) logFile.readLines(Charsets.UTF_8).count { it.isNotBlank() } else 0

    @Synchronized
    fun clear() {
        if (logFile.exists()) logFile.delete()
    }
}