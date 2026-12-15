package com.example.appagent.logger

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

object AppAgentLogger {
    enum class Level { DEBUG, INFO, WARN, ERROR }

    data class Entry(
        val timestampMs: Long,
        val level: Level,
        val tag: String,
        val message: String
    ) {
        fun formatted(): String {
            val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
            return "${sdf.format(Date(timestampMs))} [${level.name}] $tag: $message"
        }
    }

    private const val MAX_BUFFER = 2000
    private val buffer = ConcurrentLinkedDeque<Entry>()

    fun d(tag: String, msg: String) = log(Level.DEBUG, tag, msg, null)
    fun i(tag: String, msg: String) = log(Level.INFO, tag, msg, null)
    fun w(tag: String, msg: String, tr: Throwable? = null) = log(Level.WARN, tag, msg, tr)
    fun e(tag: String, msg: String, tr: Throwable? = null) = log(Level.ERROR, tag, msg, tr)

    private fun log(level: Level, tag: String, msg: String, tr: Throwable?) {
        val full = if (tr != null) "$msg\n${Log.getStackTraceString(tr)}" else msg
        when (level) {
            Level.DEBUG -> Log.d("AppAgent/$tag", full)
            Level.INFO -> Log.i("AppAgent/$tag", full)
            Level.WARN -> Log.w("AppAgent/$tag", full)
            Level.ERROR -> Log.e("AppAgent/$tag", full)
        }
        buffer.addLast(Entry(System.currentTimeMillis(), level, tag, full))
        while (buffer.size > MAX_BUFFER) {
            buffer.pollFirst()
        }
    }

    fun recentLogs(limit: Int = 200): List<Entry> {
        val all = buffer.toList()
        return if (all.size <= limit) all else all.takeLast(limit)
    }

    fun clear() {
        buffer.clear()
    }
}
