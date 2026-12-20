package com.boxiaolanya2008.douyin.xposed

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import java.util.concurrent.ConcurrentHashMap

/**
 * 撤回消息提示登记表（运行在抖音进程内）。
 *
 * 防撤回会阻止撤回标记写入数据库，因此需要自己记住“哪些消息曾经被撤回”：
 * - 实时撤回（`X/1UdX.k3` / `y3`）：直接拿到目标 Message，登记其 msgId / uuid；
 * - 撤回落库指令（`X/1Ud3.V2/e0`、`X/1UdN`/`X/1Ubg` 的 ext 清洗）：从 MessageBody.ext 中的
 *   `s:target_server_message_id` / `s:target_client_message_id` / `s:client_message_id` / `s:server_message_id` 取 id 登记；
 * - 旧缓存消息：原始 ext 里已带 `s:is_recalled` / `s:recalled` 等 key，[isRecalled] 也会直接识别。
 *
 * 文本消息渲染时由 [RecallTipHook] 在原文后追加提示行 `TIP: 可能是撤回消息`（灰色、小号字体，独占一行）。
 */
object RecallTip {
    const val TIP = "TIP: 可能是撤回消息"
    private const val MAX_ENTRIES = 20000
    private const val TIP_COLOR = 0xFF999999.toInt()
    private const val TIP_SIZE_RATIO = 0.8f

    private val ids = ConcurrentHashMap.newKeySet<String>()

    private val BODY_ID_KEYS = listOf(
        "s:target_server_message_id",
        "s:target_client_message_id",
        "s:client_message_id",
        "s:server_message_id",
        "target_server_message_id",
        "target_client_message_id",
    )
    private val RECALL_EXT_KEYS = listOf("s:is_recalled", "s:recalled", "is_recalled", "s:recall_role")

    fun markId(id: Any?) {
        val s = id?.toString()?.trim() ?: return
        if (s.isEmpty() || s == "0" || s == "null") return
        if (ids.size > MAX_ENTRIES) ids.clear()
        ids.add(s)
    }

    /** 登记一条 Message 的可用 id（msgId / uuid）。 */
    fun markMessage(message: Any?) {
        if (message == null) return
        runCatching { markId(XposedHelpersBridge.call(message, "getMsgId")) }
        runCatching { markId(XposedHelpersBridge.call(message, "getUuid")) }
    }

    /** 从撤回指令的 MessageBody.ext 中提取目标消息 id 并登记；返回是否像一条撤回指令。 */
    fun markFromBody(body: Any?): Boolean {
        if (body == null) return false
        return try {
            val ext = XposedHelpersBridge.field(body, "ext") as? Map<*, *> ?: return false
            val recallLike = RECALL_EXT_KEYS.any { ext[it] == "true" || ext[it] == true } ||
                ext.keys.any { it is String && it.startsWith("s:recall") }
            if (!recallLike) return false
            for (k in BODY_ID_KEYS) {
                markId(ext[k])
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun messageIdStrings(message: Any): List<String> {
        val out = ArrayList<String>(2)
        runCatching { XposedHelpersBridge.call(message, "getMsgId")?.let { out.add(it.toString()) } }
        runCatching { XposedHelpersBridge.call(message, "getUuid")?.let { out.add(it.toString()) } }
        return out
    }

    /** 原始 ext（不经过 getExtValue 的 hook）是否还带撤回标记。 */
    private fun hasRawRecallExt(message: Any): Boolean {
        return try {
            val ext = XposedHelpersBridge.call(message, "getExt") as? Map<*, *> ?: return false
            RECALL_EXT_KEYS.any { ext[it] == "true" }
        } catch (_: Throwable) {
            false
        }
    }

    /** 该消息是否为撤回消息（已被拦截的撤回 或 旧缓存里带撤回标记的消息）。 */
    fun isRecalled(message: Any?): Boolean {
        if (message == null) return false
        if (hasRawRecallExt(message)) return true
        if (ids.isEmpty()) return false
        return messageIdStrings(message).any { ids.contains(it) }
    }

    /**
     * 在原文后追加提示行（保留原有 Spannable 样式）。
     * 提示独占一行，使用灰色 + 小号字体，与用户消息正文在视觉上区分开。
     */
    fun appendTip(text: CharSequence): CharSequence {
        val plain = text.toString()
        if (plain.contains(TIP)) return text
        val sb = SpannableStringBuilder(text)
        val start = sb.length
        sb.append('\n').append(TIP)
        val end = sb.length
        sb.setSpan(ForegroundColorSpan(TIP_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(TIP_SIZE_RATIO), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }
}

/**
 * 轻量反射桥，避免静态依赖 XposedHelpers 在单测中被加载。
 */
internal object XposedHelpersBridge {
    fun call(target: Any, method: String, vararg args: Any?): Any? =
        de.robv.android.xposed.XposedHelpers.callMethod(target, method, *args)

    fun field(target: Any, name: String): Any? =
        de.robv.android.xposed.XposedHelpers.getObjectField(target, name)
}
