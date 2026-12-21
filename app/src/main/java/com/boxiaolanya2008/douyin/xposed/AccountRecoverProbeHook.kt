package com.boxiaolanya2008.douyin.xposed

import android.net.Uri
import android.webkit.WebView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * “找回账号”页面拦截探针（只读诊断 + 响应截获）。
 *
 * 通过真机日志已确认：
 * - 页面是 H5：`slardar ... browser.cn.js?bid=douyin_account_recover`；
 * - 找回账号候选用户接口：`https://aweme.snssdk.com/passport/user/recall/filter_user/?request_tag_from=h5&...`；
 * - 该接口响应体类型为 `com.bytedance.frameworks.baselib.network.http.impl.BaseSsCall$1`（流式 TypedInput），
 *   直接读 `in()` 会消耗流导致页面白屏，因此之前跳过了 body 读取。
 *
 * 现在的截获方式（非破坏性 tee）：
 * - hook `LX/1PHB.<init>(InputStream, SsCall)` / `LX/1PH6.<init>(InputStream, SsCall, BaseHttpRequestInfo)`，
 *   当 SsCall.request() 的 URL 命中 `recall/filter_user` / `user/recall` 时，把传入的 InputStream 包一层
 *   [TeeInputStream]：抖音照常从头读到尾，读取的字节同步复制到内存；读到 EOF 时把完整响应 JSON 打印到日志
 *   （`account_probe: recall body=...`），用于确认接口里是否带完整昵称、还是只有脱敏后的字段。
 *
 * 其余观测点（WebView.loadUrl / BulletContainer / LynxView / SsHttpCall）保持只读打印，不做关键词过滤地记录
 * WebView 页面地址，便于定位页面。
 */
object AccountRecoverProbeHook {
    private const val TAG = "account_probe"
    private const val SS_HTTP_CALL = "com.bytedance.retrofit2.SsHttpCall"
    private const val MAX_BODY_BYTES = 512 * 1024
    private const val MAX_TEE_BYTES = 1024 * 1024
    private val NET_KEYWORDS = listOf(
        "account", "passport", "login", "recover", "retrieve", "find",
        "uid", "register", "user/search", "search/user", "user/info", "recall",
    )
    private val RECALL_URL_KEYS = listOf(
        "recall/filter_user", "user/recall", "account_recover", "filter_user",
        "query_account", "safe/query", "account/query", "recall/query",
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
        hookStreamTee(classLoader)
    }

    private fun isRecallUrl(url: String?): Boolean {
        if (url == null) return false
        val lower = url.lowercase()
        // 跳过页面统计脚本等静态 JS，避免日志噪音
        if (lower.contains("ibytedapm") || lower.contains(".js?") || lower.endsWith(".js")) return false
        return RECALL_URL_KEYS.any { lower.contains(it) }
    }

    private class Capture(val url: String) {
        val buffer = ByteArrayOutputStream()
        var total = 0
        var done = false
    }

    private val captures = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any, Capture>())

    /**
     * 非破坏性截获 `recall/filter_user` 响应流（方式：记录流对象 → 监听 read 返回值，不替换/不消费原流）。
     * - hook `BaseSsCall$1.LIZ()LX/1PHB;`：拿到返回的流对象与 Request URL，命中 recall 接口则登记；
     * - hook `LX/1PHB` / `LX/1PH6` 的 `read([BII)I`：读取成功后把字节复制进缓冲，读到 -1（EOF）时打印完整 JSON。
     */
    private fun hookStreamTee(classLoader: ClassLoader) {
        try {
            val bodyCls = XposedHelpers.findClass("com.bytedance.frameworks.baselib.network.http.impl.BaseSsCall$1", classLoader)
            XposedHelpers.findAndHookMethod(bodyCls, "LIZ", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    try {
                        val stream = param.result ?: return
                        val request = runCatching { XposedHelpers.getObjectField(param.thisObject, "e") }.getOrNull() ?: return
                        val url = extractUrl(request) ?: return
                        if (!isRecallUrl(url)) return
                        captures[stream] = Capture(url)
                        logOnce("capture registered for ${url.take(140)}")
                    } catch (t: Throwable) {
                        HookLog.e("$TAG: register capture failed", t)
                    }
                }
            })
            HookLog.i("$TAG: capture register hook installed on BaseSsCall$1.LIZ")
        } catch (t: Throwable) {
            HookLog.e("$TAG: BaseSsCall$1.LIZ hook failed (non-fatal)", t)
        }

        for (name in listOf("X.1PHB", "X.1PH6")) {
            try {
                val clazz = XposedHelpers.findClass(name, classLoader)
                val cb = object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val stream = param.thisObject ?: return
                        val cap = captures[stream] ?: return
                        if (cap.done) return
                        try {
                            val ret = param.result as? Int ?: return
                            val buf = param.args.firstOrNull { it is ByteArray } as? ByteArray
                            if (ret > 0 && buf != null) {
                                val off = (param.args.getOrNull(1) as? Int) ?: 0
                                if (cap.total < MAX_TEE_BYTES) {
                                    val n = minOf(ret, MAX_TEE_BYTES - cap.total, buf.size - off)
                                    if (n > 0) {
                                        cap.buffer.write(buf, off, n)
                                        cap.total += n
                                    }
                                }
                            } else if (ret == -1) {
                                cap.done = true
                                val body = String(cap.buffer.toByteArray(), Charsets.UTF_8)
                                captures.remove(stream)
                                logRaw("recall body len=${body.length} url=${cap.url.take(160)}")
                                logRaw("recall body=${body.take(6000)}")
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
                val count = XposedBridge.hookAllMethods(clazz, "read", cb).size
                HookLog.i("$TAG: read tee installed on $name ($count read overloads)")
            } catch (t: Throwable) {
                HookLog.e("$TAG: read tee install failed for $name (non-fatal)", t)
            }
        }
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

    private fun hookContainer(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass("com.bytedance.ies.bullet.ui.common.BulletContainerView", classLoader)
            XposedBridge.hookAllMethods(clazz, "loadUri", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().accountProbe) return
                    val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                    // bullet 的 uri 可能被截断成 snssdk1128://webview/，继续从其余参数/toString 里找完整 url
                    val extra = param.args.drop(1).joinToString(" | ") { it?.toString()?.take(200) ?: "null" }
                    logOnce("bullet loadUri=${uri.toString().take(500)} args=$extra")
                }
            })
            HookLog.i("$TAG: bullet container probe installed on BulletContainerView.loadUri")
        } catch (t: Throwable) {
            HookLog.e("$TAG: bullet probe install failed (non-fatal)", t)
        }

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
            logOnce("skip non-repeatable body type=$clsName")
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

    private fun logRaw(msg: String) {
        HookLog.i("$TAG: ${msg.take(6500)}")
    }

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
