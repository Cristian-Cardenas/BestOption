package com.example.bo2

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Logger persistente a archivo para diagnosticar cuelgues y ANRs de la app
 * (por ejemplo "la app dejó de calcular" o "la app no responde").
 *
 * Escribe en `filesDir/debug_log.txt` con timestamp, nivel, hilo y tag.
 *
 * IMPORTANTE: la escritura a disco se hace en un hilo aparte, nunca en el hilo
 * principal, para no provocar el mismo ANR que intentamos diagnosticar.
 *
 * También instala un handler de excepciones no atrapadas para registrar los
 * crashes que de otro modo se perderían.
 */
object DebugLog {
    private const val FILE_NAME = "debug_log.txt"
    private const val MAX_BYTES = 512 * 1024L // 512 KB, luego rota a .1

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bo2-debuglog").apply { isDaemon = true }
    }

    @Volatile private var logFile: File? = null
    @Volatile private var installed = false

    /** Debe llamarse temprano (Application/Activity/Service onCreate). */
    fun install(context: Context) {
        if (installed) return
        synchronized(lock) {
            if (installed) return
            val dir = context.applicationContext.filesDir
            logFile = File(dir, FILE_NAME)
            installed = true
        }
        // Registrar crashes no atrapados (se escribe de forma síncrona: proceso vivo por poco tiempo).
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            writeNow("E", "CRASH", "excepción no atrapada en hilo ${thread.name}: ${error.stackTraceToString()}")
            previous?.uncaughtException(thread, error)
        }
        i("DebugLog", "instalado. Archivo=${logFile?.absolutePath} SDK=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL}")
    }

    fun d(tag: String, msg: String) = write("D", tag, msg)
    fun i(tag: String, msg: String) = write("I", tag, msg)
    fun w(tag: String, msg: String) = write("W", tag, msg)
    fun e(tag: String, msg: String, tr: Throwable? = null) {
        write("E", tag, if (tr != null) "$msg\n${tr.stackTraceToString()}" else msg)
    }

    private fun write(level: String, tag: String, msg: String) {
        val line = formatLine(level, tag, msg)
        mirrorToLogcat(level, tag, msg)
        writer.execute { appendLocked(line) }
    }

    private fun writeNow(level: String, tag: String, msg: String) {
        mirrorToLogcat(level, tag, msg)
        appendLocked(formatLine(level, tag, msg))
    }

    /** Espeja a logcat para poder depurar con `adb logcat` sin sacar el archivo. */
    private fun mirrorToLogcat(level: String, tag: String, msg: String) {
        val priority = when (level) {
            "E" -> Log.ERROR
            "W" -> Log.WARN
            "I" -> Log.INFO
            else -> Log.DEBUG
        }
        Log.println(priority, tag, msg)
    }

    private fun formatLine(level: String, tag: String, msg: String): String {
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        return "$ts ${Thread.currentThread().name} $level/$tag: $msg\n"
    }

    private fun appendLocked(line: String) {
        synchronized(lock) {
            try {
                val f = logFile ?: return
                if (f.exists() && f.length() > MAX_BYTES) rotate(f)
                f.appendText(line, Charsets.UTF_8)
            } catch (_: Throwable) {
                // Nunca dejar que el logging tumbe la app.
            }
        }
    }

    private fun rotate(f: File) {
        try {
            val backup = File(f.parentFile, "$FILE_NAME.1")
            if (backup.exists()) backup.delete()
            f.renameTo(backup)
        } catch (_: Throwable) {
        }
    }

    /** Devuelve el contenido completo (o vacío si no existe). */
    fun read(): String {
        val f = logFile ?: return ""
        return try {
            if (f.exists()) f.readText(Charsets.UTF_8) else ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun count(): Int {
        val f = logFile ?: return 0
        return try {
            if (f.exists()) f.readLines(Charsets.UTF_8).count { it.isNotBlank() } else 0
        } catch (_: Throwable) {
            0
        }
    }

    fun clear() {
        synchronized(lock) {
            try {
                logFile?.let { if (it.exists()) it.delete() }
                File(logFile?.parentFile, "$FILE_NAME.1").let { if (it.exists()) it.delete() }
            } catch (_: Throwable) {
            }
        }
    }
}
