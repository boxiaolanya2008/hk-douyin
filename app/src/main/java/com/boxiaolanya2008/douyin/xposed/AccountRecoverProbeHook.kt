package com.boxiaolanya2008.douyin.xposed

import android.webkit.WebView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * “找回账号”昵称显示不全问题的拦截探针（诊断用）。
 *
 * 背景：40.7.0 base APK 里没有找到“按手机号/实名找回账号并列出候选昵称”的原生接口模型，
 * 该页面很可能是服务端下发的 H5/Lynx 页面，或位于动态插件中；昵称是否完整取决于服务端响应。
 * 本探针只做只读观测，不修改任何请求/响应：
 *
 * 1. 网络层（bytedance-retrofit2）：拦截 `SsHttpCall.getResponseWithInterceptorChain()`，
 *    对 URL 含 recover / find_account / retrieve_account / account/find 等关键词的响应打印 URL 与
 *    JSON 中与昵称/脱敏相关的字段片段，用于确认响应里是否带完整昵称、还是只有脱敏后的值。
 * 2. WebView 层：拦截 `WebView.loadUrl(String)`，打印含 recover / find_account / retrieve_account /
 *    账号找回 相关关键词的页面 URL，用于确认该功能是不是 H5 页面以及页面地址。
 *
 * 观察结果通过 HookLog（logcat TAG=HkDouyin）输出，例如：
 *   adb logcat -s HkDouyin | grep account_probe
 */
object AccountRecoverProbeHook {
    private const val TAG = "account_probe"
    private const val SS_HTTP_CALL = "com.bytedance.retrofit2.SsHttpCall"
    private const val MAX_BODY_BYTES = 512 * 1024
    private val URL_KEYWORDS = listOf(
        "recover", "find_account", "findaccount", "retrieve_account",
        "account/find", "account_recover", "user/recover", "search_account", "account/search",
    )
    private val WEB_KEYWORDS = listOf(
        "recover", "find_account", "findaccount", "retrieve_account", "account/find",
    )
    private val NICK_KEYS = listOf("nick", "nickname", "nick_name", "unique_id", "uniqueid", "short_id", "remark_name")

    private val lastLog = AtomicLong(0)

    fun install(classLoader: ClassLoader) {
        hookNetwork(classLoader)
        hookWebView(classLoader)
    }

    private fun hookNetwork(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(SS_HTTP_CALL, classLoader)
            XposedHelpers.findAndHookMethod(
                clazz,
                "getResponseWithInterceptorChain",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().accountProbe) return
                        try {
                            val call = param.thisObject
                            val request = runCatching { XposedHelpers.callMethod(call, "request") }.getOrNull() ?: return
                            val url = extractUrl(request) ?: return
                            val lower = url.lowercase()
                            if (URL_KEYWORDS.none { lower.contains(it) }) return
                            val response = param.result ?: return
                            val body = readBody(response)
                            log("net url=${url.take(400)} bodyLen=${body?.length ?: 0}")
                            if (!body.isNullOrEmpty()) {
                                logNickFields(url, body)
                            }
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: network probe failed", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: network probe installed on $SS_HTTP_CALL")
        } catch (t: Throwable) {
            HookLog.e("$TAG: network probe install failed", t)
        }
    }

    private fun hookWebView(classLoader: ClassLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                WebView::class.java,
                "loadUrl",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().accountProbe) return
                        val url = param.args[0] as? String ?: return
                        val lower = url.lowercase()
                        if (WEB_KEYWORDS.any { lower.contains(it) } ||
                            url.contains("找回") || url.contains("recover")
                        ) {
                            log("webview loadUrl=${url.take(500)}")
                        }
                    }
                }
            )
            HookLog.i("$TAG: webview probe installed on WebView.loadUrl")
        } catch (t: Throwable) {
            HookLog.e("$TAG: webview probe install failed (non-fatal)", t)
        }
    }

    private fun extractUrl(request: Any): String? {
        val uri = runCatching { XposedHelpers.callMethod(request, "getUri")?.toString() }.getOrNull()
        val url = runCatching { XposedHelpers.callMethod(request, "getUrl") as? String }.getOrNull()
        return when {
            !uri.isNullOrEmpty() && uri.contains("?") -> uri
            !url.isNullOrEmpty() -> url
            !uri.isNullOrEmpty() -> uri
            else -> null
        }
    }

    private fun readBody(response: Any): String? {
        val raw = runCatching { XposedHelpers.callMethod(response, "raw") }.getOrNull() ?: response
        val typed = runCatching { XposedHelpers.callMethod(raw, "getBody") }.getOrNull()
            ?: runCatching { XposedHelpers.callMethod(raw, "body") }.getOrNull() ?: return null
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

    /** 从响应 JSON 中挑出昵称/脱敏相关字段片段打印（只读）。 */
    private fun logNickFields(url: String, body: String) {
        try {
            val root = org.json.JSONObject(body)
            extractNickSnippets(root, 0)
        } catch (_: Throwable) {
            // 非 JSON 或不含对象：打印含 nick/mask 字样的片段
            val lower = body.lowercase()
            if (lower.contains("nick") || lower.contains("mask")) {
                val i = lower.indexOf("nick").let { if (it >= 0) it else lower.indexOf("mask") }
                if (i >= 0) log("bodySnippet=${body.substring(maxOf(0, i - 80), minOf(body.length, i + 240))}")
            }
        }
    }

    private fun extractNickSnippets(obj: org.json.JSONObject, depth: Int) {
        if (depth > 4) return
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.opt(k)
            val kl = k.lowercase()
            if (kl.contains("nick") || kl.contains("mask") || kl.contains("unique_id") || kl.contains("short_id")) {
                val s = v?.toString()?.take(120) ?: "null"
                log("field $k=$s")
            }
            when (v) {
                is org.json.JSONObject -> extractNickSnippets(v, depth + 1)
                is org.json.JSONArray -> {
                    for (i in 0 until minOf(v.length(), 20)) {
                        val item = v.opt(i)
                        if (item is org.json.JSONObject) extractNickSnippets(item, depth + 1)
                    }
                }
            }
        }
    }

    private fun log(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastLog.get() < 300) return
        lastLog.set(now)
        HookLog.i("$TAG: $msg")
    }
}
