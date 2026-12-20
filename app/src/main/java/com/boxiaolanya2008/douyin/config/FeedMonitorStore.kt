package com.boxiaolanya2008.douyin.config

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * 推流采集记录的本地存储（模块 App 进程内）。
 *
 * 抖音进程中的 [com.boxiaolanya2008.douyin.xposed.FeedMonitorHook] 通过 ConfigProvider
 * 的 `pushFeedRecord` 把每次推荐流请求的摘要（请求参数 + 返回的作品列表）上报到这里；
 * 模块界面 [com.boxiaolanya2008.douyin.FeedMonitorActivity] 直接读取展示。
 *
 * 存储为 filesDir/feed_records.json 中的 JSON 数组，最多保留 [MAX_RECORDS] 条。
 */
object FeedMonitorStore {
    private const val FILE_NAME = "feed_records.json"
    const val MAX_RECORDS = 60

    @Synchronized
    fun add(context: Context, recordJson: String): Boolean {
        return try {
            val arr = loadArray(context)
            // 最新记录放最前面
            val next = JSONArray()
            next.put(recordJson)
            for (i in 0 until arr.length()) {
                if (i >= MAX_RECORDS - 1) break
                next.put(arr.optString(i))
            }
            saveArray(context, next)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun list(context: Context): List<String> {
        return try {
            val arr = loadArray(context)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotEmpty() } }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun clear(context: Context) {
        try {
            file(context).delete()
        } catch (_: Throwable) {
        }
    }

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    private fun loadArray(context: Context): JSONArray {
        val f = file(context)
        if (!f.exists()) return JSONArray()
        val text = f.readText()
        return if (text.isBlank()) JSONArray() else JSONArray(text)
    }

    private fun saveArray(context: Context, arr: JSONArray) {
        file(context).writeText(arr.toString())
    }
}
