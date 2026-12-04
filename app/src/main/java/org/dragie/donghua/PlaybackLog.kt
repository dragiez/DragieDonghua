package org.dragie.donghua

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A small rolling log of playback events kept in the app's private storage.
 * Some phones disable the system log, so this is the only way to see why a server failed.
 * Read it from a debug build with: adb shell run-as org.dragie.donghua cat files/playback.log
 */
object PlaybackLog {
    private const val MAX_BYTES = 64_000
    private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    private var file: File? = null

    fun init(context: Context) {
        file = File(context.filesDir, "playback.log")
    }

    @Synchronized
    fun write(message: String, error: Throwable? = null) {
        Log.w("DragiePlayback", message, error)
        val target = file ?: return
        val line = buildString {
            append(LocalDateTime.now().format(stamp)).append("  ").append(message)
            var cause = error
            var depth = 0
            while (cause != null && depth < 4) {
                append("\n      ").append(cause.javaClass.simpleName).append(": ").append(cause.message?.take(300))
                cause = cause.cause
                depth++
            }
            append('\n')
        }
        runCatching {
            if (target.length() > MAX_BYTES) {
                val keep = target.readText().takeLast(MAX_BYTES / 2)
                target.writeText(keep)
            }
            target.appendText(line)
        }
    }
}
