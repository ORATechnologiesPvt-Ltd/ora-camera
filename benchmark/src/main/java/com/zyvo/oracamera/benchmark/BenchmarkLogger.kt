package com.zyvo.oracamera.benchmark

import android.os.SystemClock

class BenchmarkLogger {
    private val marks = linkedMapOf<String, Long>()
    fun mark(name: String) { marks[name] = SystemClock.elapsedRealtime() }
    fun durationMs(start: String, end: String): Long = (marks[end] ?: 0L) - (marks[start] ?: 0L)
    fun report(): String = buildString {
        appendLine("ORA CAMERA BENCHMARK")
        marks.forEach { (k, v) -> appendLine("$k=$v") }
    }
}
