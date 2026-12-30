package com.classic.whatsapp.data

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * A short in-memory log of what the app asked the engine to send (start / ok / failed, with a thread id and timing).
 * Shown in Settings -> Diagnostics: two "start" lines for one tap mean the app sent twice; one start with two effects on
 * the other side means the duplicate happens below the app.
 */
object DiagLog {
    private val lines = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun add(line: String) {
        lines.addLast(clock.format(Date()) + "  " + line)
        while (lines.size > 120) lines.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList().asReversed()

    @Synchronized
    fun clear() = lines.clear()

    /** Runs [block], logging its start, how long it took and any failure. */
    inline fun <T> track(label: String, block: () -> T): T {
        val t0 = System.currentTimeMillis()
        add("$label: start [t${Thread.currentThread().id}]")
        try {
            return block().also { add("$label: ok in ${System.currentTimeMillis() - t0} ms") }
        } catch (e: Throwable) {
            add("$label: FAILED after ${System.currentTimeMillis() - t0} ms: ${e.message?.take(160)}")
            throw e
        }
    }
}
