package com.boxiaolanya2008.douyin.xposed

import android.net.Uri
import android.webkit.WebView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * “找回账号”昵称显示不全问题的拦截探针（只读诊断用）。
 *
 * 第一轮只在 `SsHttpCall` 和 `WebView.loadUrl(String)` 上加了关键词过滤，真机反馈“抓不到”：
 * 说明该页面可能走 TTWebView / BulletContainer / Lynx 容器或非 recall 关键词接口。
 * 本版本扩大观测面（仍然只读、不修改任何请求/响应，受开关 accountProbe 热加载控制）：
 *
 * 1. 网络层（bytedance-retrofit2 SsHttpCall）：URL 含 account / passport / login / recover /
 *    retrieve / find / uid / register 等关键词时打印 URL；JSON 中含 nick / mask 字段时打印字段值。
 * 2. WebView：hook `android.webkit.WebView` 的全部 `loadUrl` 重载与 `loadDataWithBaseURL`，
 *    打印所有加载的 URL（限流：相同 URL 10 秒内只打印一次）。
 * 3. 容器层：hook `BulletContainerView.loadUri(Uri,...)` 与 `LynxView.renderTemplateWithBaseUrl(...)`
 *    打印页面 schema / 模板地址，覆盖找回账号若是 Lynx/Bullet 页面的情况。
 *
 * 日志关键字：`account_probe`（logcat TAG=HkDouyin / LSPosed 日志 / 模块内日志界面）。
 */
object AccountRecoverProbeHook {
    private const val TAG = "account_probe"
    private const val SS_HTTP_CALL = "com.bytedance.retrofit2.SsHttpCall"
    private const val MAX_BODY_BYTES = 512 * 1024
    private val NET_KEYWORDS = listOf(
        "account", "passport", "login", "recover", "retrieve", "find",
        "uid", "register", "user/search", "search/user", "user/info",
    )
    private val NICK_KEYS = listOf(
        "nick", "nickname", "nick_name", "unique_id", "uniqueid", "short_id", "remark_name",
        "mask", "is_masked", "mobile", "phone",
    )

    private val lastLog = java.util.concurrent.atomic.AtomicLong(0)
    private val seenUrls = ConcurrentHashMap<String, Long>()

    fun install(classLoader: ClassLoader) {
        hookNetwork(classLoader)
        hookWebView(classLoader)
        hookContainer(classLoader)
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
                            if (NET_KEYWORDS.none { lower.contains(it) }) return
                            logOnce("net url=${url.take(420)}")
                            val response = param.result ?: return
                            val body = readBody(response)
                            if (!body.isNullOrEmpty()) {
                                log("net bodyLen=${body.length} url=${url.take(160)}")
                                logNickFields(body)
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
            val cb = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    val url = param.args.firstOrNull { it is String } as? String ?: return
                    if (!url.startsWith("http") && !url.contains("://")) return
                    logOnce("webview url=${url.take(500)}")
                }
            }
            // 所有 loadUrl 重载（String / String+Map）与 loadDataWithBaseURL
            val count = XposedBridge.hookAllMethods(WebView::class.java, "loadUrl", cb).size
            XposedBridge.hookAllMethods(WebView::class.java, "loadDataWithBaseURL", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    val base = param.args.firstOrNull { it is String } as? String
                    logOnce("webview loadData baseUrl=${base?.take(400)}")
                }
            })
            HookLog.i("$TAG: webview probe installed on WebView.loadUrl ($count overloads) + loadDataWithBaseURL")
        } catch (t: Throwable) {
            HookLog.e("$TAG: webview probe install failed (non-fatal)", t)
        }
    }

    /** Bullet / Lynx 容器：打印被加载的 schema / 模板 URL。 */
    private fun hookContainer(classLoader: ClassLoader) {
        // BulletContainerView.loadUri(Uri, Bundle, BulletContext, ContextProviderFactory, IBulletLifeCycle)
        try {
            val clazz = XposedHelpers.findClass("com.bytedance.ies.bullet.ui.common.BulletContainerView", classLoader)
            XposedBridge.hookAllMethods(clazz, "loadUri", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                    logOnce("bullet loadUri=${uri.toString().take(500)}")
                }
            })
            HookLog.i("$TAG: bullet container probe installed on BulletContainerView.loadUri")
        } catch (t: Throwable) {
            HookLog.e("$TAG: bullet probe install failed (non-fatal)", t)
        }

        // LynxView.renderTemplateWithBaseUrl(...) / loadTemplate(LynxLoadMeta)
        try {
            val lynx = XposedHelpers.findClass("com.lynx.tasm.LynxView", classLoader)
            val count = XposedBridge.hookAllMethods(lynx, "renderTemplateWithBaseUrl", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    val url = param.args.firstOrNull { it is String && (it.contains("://") || it.contains("/")) } as? String
                    logOnce("lynx renderTemplateWithBaseUrl url=${url?.take(500)}")
                }
            }).size
            XposedBridge.hookAllMethods(lynx, "loadTemplate", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    val meta = param.args.firstOrNull() ?: return
                    val url = runCatching { XposedHelpers.callMethod(meta, "getUrl") as? String }.getOrNull()
                        ?: runCatching { XposedHelpers.callMethod(meta, "getTemplateUrl") as? String }.getOrNull()
                    if (url != null) logOnce("lynx loadTemplate url=${url.take(500)}")
                }
            })
            HookLog.i("$TAG: lynx probe installed (renderTemplateWithBaseUrl overloads=$count, loadTemplate)")
        } catch (t: Throwable) {
            HookLog.e("$TAG: lynx probe install failed (non-fatal)", t)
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
        // 只有可重复读取的内存型 body 才读取；Streaming* 等流式 body 读取会消耗流导致抖音解析失败（白屏），直接跳过。
        val clsName = typed.javaClass.name
        val repeatable = clsName.contains("TypedByteArray") || clsName.contains("TypedString")
        if (!repeatable) {
            HookLog.i("$TAG: skip non-repeatable body type=$clsName")
            return null
        }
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

    /** 从响应 JSON 中递归提取昵称/脱敏相关字段（最多 4 层、前 20 个对象）。 */
    private fun logNickFields(body: String) {
        try {
            val trimmed = body.trim()
            if (trimmed.startsWith("[")) {
                val arr = org.json.JSONArray(trimmed)
                for (i in 0 until minOf(arr.length(), 20)) {
                    val item = arr.opt(i)
                    if (item is org.json.JSONObject) extractNickSnippets(item, 0)
                }
            } else {
                extractNickSnippets(org.json.JSONObject(trimmed), 0)
            }
        } catch (_: Throwable) {
            val lower = body.lowercase()
            for (key in listOf("nick", "mask", "unique_id", "short_id")) {
                val i = lower.indexOf(key)
                if (i >= 0) {
                    log("bodySnippet[$key]=${body.substring(maxOf(0, i - 60), minOf(body.length, i + 200))}")
                    break
                }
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
            if (NICK_KEYS.any { kl == it || kl.contains(it) }) {
                val s = v?.toString()?.take(140) ?: "null"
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
        if (now - lastLog.get() < 250) return
        lastLog.set(now)
        HookLog.i("$TAG: $msg")
    }

    /** 相同 URL 10 秒内只打印一次，避免刷屏。 */
    private fun logOnce(msg: String) {
        val key = msg.take(120)
        val now = System.currentTimeMillis()
        val prev = seenUrls[key]
        if (prev != null && now - prev < 10_000) return
        if (seenUrls.size > 200) seenUrls.clear()
        seenUrls[key] = now
        log(msg)
    }
}
