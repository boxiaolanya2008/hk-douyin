package com.boxiaolanya2008.douyin.config

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 模块内日志缓存（模块 App 进程内）。
 *
 * 抖音进程里的 [com.boxiaolanya2008.douyin.xposed.HookLog] 会把每条功能日志通过
 * ConfigProvider 的 `pushLog` 上报到这里；[com.boxiaolanya2008.douyin.LogViewerActivity]
 * 定时轮询本存储实现“实时查看”。
 * 最多保留 [MAX_LINES] 行，存于 filesDir/hook_logs.txt。
 */
object LogStore {
    private const val FILE_NAME = "hook_logs.txt"
    const val MAX_LINES = 500
    private const val MAX_LINE_LEN = 600
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    @Synchronized
    fun add(context: Context, line: String) {
        try {
            val clean = line.replace('\n', ' ').take(MAX_LINE_LEN)
            val entry = timeFormat.format(Date()) + "  " + clean
            val lines = readLines(context).toMutableList()
            lines.add(entry)
            while (lines.size > MAX_LINES) lines.removeAt(0)
            file(context).writeText(lines.joinToString("\n"))
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun list(context: Context): List<String> = readLines(context)

    @Synchronized
    fun clear(context: Context) {
        try {
            file(context).delete()
        } catch (_: Throwable) {
        }
    }

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    private fun readLines(context: Context): List<String> {
        return try {
            val f = file(context)
            if (!f.exists()) emptyList() else f.readLines().filter { it.isNotEmpty() }
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
