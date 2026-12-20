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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 推流机制观察器：抓取抖音推荐流接口的请求参数与返回的作品列表。
 *
 * 挂载点（bytedance-retrofit2 请求响应入口，二者取并集并去重）：
 * 1. `com.bytedance.retrofit2.SsHttpCall.getResponseWithInterceptorChain()Lcom/bytedance/retrofit2/SsResponse;`
 * 2. `com.bytedance.frameworks.baselib.netx.partner.NetworkPartnerGroup$PartnerInterceptor.intercept(Interceptor$Chain)SsResponse`
 *    （NetX 请求也会经过这里，带有 Request 入参）
 *
 * 处理流程：
 * - 用 `call.request()`（或 `chain.request()`）拿到实际请求 URL，匹配推荐流路径：
 *   `/aweme/v1/feed`、`/aweme/v2/feed`（新版推荐流可能使用 v2），以及任何包含 `aweme` 与 `/feed` 的路径；
 * - 从 `SsResponse.raw().getBody()`（TypedInput：TypedByteArray/TypedString 可重复读，不影响抖音解析）
 *   读取原始 JSON；
 * - 解析 status_code / has_more / cursor / log_pb.impr_id 与 aweme_list 中每条作品的
 *   id、desc、aweme_type、is_ads、is_aigc_media、author.nickname、video.duration、recommend_info；
 * - 在后台线程通过 ConfigProvider.call("pushFeedRecord") 上报模块进程存储。
 *
 * 受 [HotConfig] 热加载开关 feedMonitor 控制。
 */
object FeedMonitorHook {
    private const val TAG = "feed_monitor"
    private const val SS_HTTP_CALL = "com.bytedance.retrofit2.SsHttpCall"
    private const val PARTNER_INTERCEPTOR =
        "com.bytedance.frameworks.baselib.netx.partner.NetworkPartnerGroup\$PartnerInterceptor"
    private const val MAX_BODY_BYTES = 3 * 1024 * 1024
    private const val MAX_ITEMS = 30
    private val QUERY_KEYS = listOf(
        "count", "refresh_index", "pull_type", "filter_warn", "is_non_personalized",
        "max_cursor", "min_cursor", "insert_ids", "aweme_ids", "type", "video_type", "ad_personalization",
    )

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hk-feed-monitor").apply { isDaemon = true }
    }
    private val lastSeenLog = AtomicLong(0)
    private val lastCaptureSig = java.util.concurrent.atomic.AtomicReference("")
    private val lastCaptureTs = AtomicLong(0)

    fun install(classLoader: ClassLoader) {
        hookSsHttpCall(classLoader)
        hookPartnerInterceptor(classLoader)
    }

    private fun hookSsHttpCall(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(SS_HTTP_CALL, classLoader)
            XposedHelpers.findAndHookMethod(
                clazz,
                "getResponseWithInterceptorChain",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val call = param.thisObject
                            val request = runCatching { XposedHelpers.callMethod(call, "request") }.getOrNull()
                            handle(param.result, extractUrl(request))
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: SsHttpCall capture failed (non-fatal)", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $SS_HTTP_CALL.getResponseWithInterceptorChain")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed on $SS_HTTP_CALL", t)
        }
    }

    private fun hookPartnerInterceptor(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(PARTNER_INTERCEPTOR, classLoader)
            val chainClass = XposedHelpers.findClass("com.bytedance.retrofit2.intercept.Interceptor\$Chain", classLoader)
            XposedHelpers.findAndHookMethod(
                clazz,
                "intercept",
                chainClass,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val chain = param.args[0]
                            val request = runCatching { XposedHelpers.callMethod(chain, "request") }.getOrNull()
                            handle(param.result, extractUrl(request))
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: PartnerInterceptor capture failed (non-fatal)", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $PARTNER_INTERCEPTOR.intercept")
        } catch (t: Throwable) {
            // 非致命：不同版本 NetX 类名可能变化，保留 SsHttpCall 通道
            HookLog.e("$TAG: install failed on $PARTNER_INTERCEPTOR (non-fatal)", t)
        }
    }

    private fun handle(response: Any?, url: String?) {
        if (!HotConfig.current().feedMonitor) return
        if (url == null) return
        if (!isFeedUrl(url)) {
            // 诊断：看到含 feed 的 URL 但未匹配时打印一次，便于真机定位实际接口路径
            if (url.contains("feed", ignoreCase = true)) {
                val now = System.currentTimeMillis()
                if (now - lastSeenLog.get() > 3000) {
                    lastSeenLog.set(now)
                    HookLog.i("$TAG: non-feed url seen: ${url.take(160)}")
                }
            }
            return
        }
        if (response == null) return
        val body = readResponseBody(response) ?: run {
            HookLog.i("$TAG: feed url matched but body unreadable: ${url.take(120)}")
            return
        }
        val record = buildRecord(url, body) ?: run {
            HookLog.i("$TAG: feed response is not aweme_list JSON: ${body.take(80)}")
            return
        }
        val sig = record.optString("imprId") + "|" + record.optJSONArray("items")?.length() + "|" + url.take(80)
        val now = System.currentTimeMillis()
        if (sig == lastCaptureSig.get() && now - lastCaptureTs.get() < 1500) return
        lastCaptureSig.set(sig)
        lastCaptureTs.set(now)
        val items = record.optJSONArray("items")?.length() ?: 0
        HookLog.i("$TAG: captured feed pull items=$items status=${record.optInt("status")}")
        executor.execute { push(record.toString()) }
    }

    /** 推荐流路径：v1 / v2 以及任何 aweme 下包含 /feed 的路径。 */
    private fun isFeedUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.contains("/aweme/v1/feed") || lower.contains("/aweme/v2/feed")) return true
        return lower.contains("/aweme/") && lower.contains("/feed")
    }

    /** Request 的完整 URL：优先带 query 的 uri，否则 url 字段。 */
    private fun extractUrl(request: Any?): String? {
        if (request == null) return null
        val uri = runCatching { XposedHelpers.callMethod(request, "getUri")?.toString() }.getOrNull()
        val url = runCatching { XposedHelpers.callMethod(request, "getUrl") as? String }.getOrNull()
        return when {
            !uri.isNullOrEmpty() && uri.contains("?") -> uri
            !url.isNullOrEmpty() -> url
            !uri.isNullOrEmpty() -> uri
            else -> null
        }
    }

    /** 读取 SsResponse.raw().getBody() 的原始 JSON 字符串。 */
    private fun readResponseBody(response: Any): String? {
        val raw = runCatching { XposedHelpers.callMethod(response, "raw") }.getOrNull() ?: response
        val typed = runCatching { XposedHelpers.callMethod(raw, "getBody") }.getOrNull()
            ?: runCatching { XposedHelpers.callMethod(raw, "body") }.getOrNull()
            ?: runCatching { XposedHelpers.getObjectField(raw, "body") }.getOrNull()
            ?: return null
        if (typed is String) return typed
        if (typed is ByteArray) return String(typed, Charsets.UTF_8)
        val text = runCatching { XposedHelpers.callMethod(typed, "string") as? String }.getOrNull()
        if (!text.isNullOrEmpty()) return text
        val input = runCatching { XposedHelpers.callMethod(typed, "in") as? InputStream }.getOrNull() ?: return null
        return runCatching {
            val out = ByteArrayOutputStream()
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
