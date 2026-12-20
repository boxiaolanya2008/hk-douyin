package com.boxiaolanya2008.douyin.xposed

import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.boxiaolanya2008.douyin.config.ConfigProvider
import com.boxiaolanya2008.douyin.config.ModuleConfig
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 推流机制观察器：抓取抖音推荐流接口的请求参数与返回的作品列表。
 *
 * 挂载点：`com.bytedance.retrofit2.SsHttpCall.getResponseWithInterceptorChain()Lcom/bytedance/retrofit2/SsResponse;`
 * （bytedance retrofit2 所有同步/异步请求的响应入口，返回拦截器链处理后的原始响应）。
 *
 * 处理流程：
 * 1. 通过 `call.request()` 拿到实际请求 URL，只保留推荐流接口 `/aweme/v1/feed/`；
 * 2. 从 `SsResponse.raw().body()` 的 TypedInput 中读取原始 JSON（TypedByteArray/TypedString 可重复读，不影响抖音解析）；
 * 3. 提取请求参数（count / refresh_index / pull_type 等）与响应字段（status_code / has_more / cursor / log_pb.impr_id），
 *    以及 aweme_list 中每条作品的 id、描述、类型、是否广告、是否 AIGC、作者、时长、推荐理由 recommend_info；
 * 4. 在后台线程通过 ConfigProvider.call("pushFeedRecord") 上报到模块 App 进程存储。
 *
 * 受 [HotConfig] 热加载开关 feedMonitor 控制。
 */
object FeedMonitorHook {
    private const val TAG = "feed_monitor"
    private const val SS_HTTP_CALL = "com.bytedance.retrofit2.SsHttpCall"
    private const val MAX_BODY_BYTES = 3 * 1024 * 1024
    private const val MAX_ITEMS = 30
    private val QUERY_KEYS = listOf("count", "refresh_index", "pull_type", "filter_warn", "is_non_personalized", "max_cursor", "min_cursor", "insert_ids", "aweme_ids")

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hk-feed-monitor").apply { isDaemon = true }
    }

    fun install(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(SS_HTTP_CALL, classLoader)
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                clazz,
                "getResponseWithInterceptorChain",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().feedMonitor) return
                        try {
                            val url = extractUrl(param.thisObject) ?: return
                            if (!isFeedUrl(url)) return
                            val response = param.result ?: return
                            val body = readResponseBody(response) ?: return
                            val record = buildRecord(url, body) ?: return
                            val items = record.optJSONArray("items")?.length() ?: 0
                            val now = System.currentTimeMillis()
                            if (now - lastLog.get() > 1000) {
                                lastLog.set(now)
                                HookLog.i("$TAG: captured feed pull items=$items status=${record.optInt("status")}")
                            }
                            executor.execute { push(record.toString()) }
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: capture failed (non-fatal)", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $SS_HTTP_CALL.getResponseWithInterceptorChain")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed", t)
        }
    }

    private fun isFeedUrl(url: String): Boolean =
        url.contains("/aweme/v1/feed/") || url.contains("/aweme/v1/feed?")

    private fun extractUrl(call: Any?): String? {
        if (call == null) return null
        val request = runCatching { XposedHelpers.callMethod(call, "request") }.getOrNull() ?: return null
        val uri = runCatching { XposedHelpers.callMethod(request, "getUri")?.toString() }.getOrNull()
        val url = runCatching { XposedHelpers.callMethod(request, "getUrl") as? String }.getOrNull()
        return when {
            !uri.isNullOrEmpty() && uri.contains("?") -> uri
            !url.isNullOrEmpty() -> url
            !uri.isNullOrEmpty() -> uri
            else -> null
        }
    }

    /** 读取 SsResponse.raw().body() 的原始 JSON 字符串。 */
    private fun readResponseBody(response: Any): String? {
        val raw = runCatching { XposedHelpers.callMethod(response, "raw") }.getOrNull() ?: response
        val typed = runCatching { XposedHelpers.callMethod(raw, "body") }.getOrNull() ?: return null
        if (typed is String) return typed
        if (typed is ByteArray) return String(typed, Charsets.UTF_8)
        val text = runCatching { XposedHelpers.callMethod(typed, "string") as? String }.getOrNull()
        if (!text.isNullOrEmpty()) return text
        val input = runCatching { XposedHelpers.callMethod(typed, "in") as? InputStream }.getOrNull() ?: return null
        return runCatching {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < MAX_BODY_BYTES) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun buildRecord(url: String, body: String): JSONObject? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val list = root.optJSONArray("aweme_list") ?: return null
        val items = JSONArray()
        val count = minOf(list.length(), MAX_ITEMS)
        for (i in 0 until count) {
            val o = list.optJSONObject(i) ?: continue
            val item = JSONObject()
            item.put("id", o.optString("aweme_id"))
            item.put("desc", o.optString("desc").take(120))
            item.put("type", o.optInt("aweme_type"))
            item.put("ad", o.optBoolean("is_ads", false))
            item.put("aigc", o.optBoolean("is_aigc_media", false))
            item.put("author", o.optJSONObject("author")?.optString("nickname").orEmpty())
            val video = o.optJSONObject("video")
            item.put("duration", video?.optInt("duration", 0) ?: 0)
            item.put("recommend", o.optString("recommend_info"))
            item.put("time", o.optLong("create_time"))
            items.put(item)
        }
        val record = JSONObject()
        record.put("ts", System.currentTimeMillis())
        record.put("url", url.take(600))
        val query = JSONObject()
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        for (key in QUERY_KEYS) {
            val v = uri?.getQueryParameter(key) ?: continue
            query.put(key, if (v.length > 120) v.take(120) + "…" else v)
        }
        record.put("query", query)
        record.put("status", root.optInt("status_code", -1))
        record.put("hasMore", root.optInt("has_more", 0))
        record.put("cursor", root.optLong("cursor", 0))
        record.put("imprId", root.optJSONObject("log_pb")?.optString("impr_id").orEmpty())
        record.put("items", items)
        return record
    }

    private fun push(recordJson: String) {
        try {
            val ctx = runCatching {
                XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null),
                    "currentApplication"
                ) as? Context
            }.getOrNull() ?: return
            val extras = Bundle().apply { putString(ConfigProvider.EXTRA_FEED_RECORD, recordJson) }
            ctx.contentResolver.call(
                Uri.parse("content://${ModuleConfig.AUTHORITY}"),
                ConfigProvider.METHOD_PUSH_FEED,
                null,
                extras,
            )
        } catch (_: Throwable) {
            // 模块未安装/Provider 不可用时静默忽略
        }
    }
}
