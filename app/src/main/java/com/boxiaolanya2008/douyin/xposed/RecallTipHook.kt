package com.boxiaolanya2008.douyin.xposed

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.ArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * 撤回消息提示：聊天文本消息渲染前，如果检测到该消息是撤回消息（包括被防撤回拦截的消息、
 * 以及旧缓存中带 `s:is_recalled` 标记的消息），在原文下方追加 `tip: 可能是撤回消息`。
 *
 * 挂载点：`AbsTextCellLogic.LJJIJIIJIL(ILjava/lang/String;ZLjava/util/ArrayList;IZ)Ljava/lang/CharSequence;`
 * （文本消息 Spannable 构建方法，返回最终展示文本；其所在对象通过 `LJIILLIIL()` 可拿到当前 Message）。
 * 受 [HotConfig] 热加载开关 antiRecall 控制。
 */
object RecallTipHook {
    private const val TAG = "recall_tip"
    private const val TEXT_CELL = "com.ss.android.ugc.aweme.im.business.chat.msgcell.common.content.root.text.AbsTextCellLogic"
    private const val AI_TEXT_CELL = "com.ss.android.ugc.aweme.im.business.chat.msgcell.GroupAssistantAITextCellLogic"
    private const val BUILD_METHOD = "LJJIJIIJIL"
    private const val GET_MESSAGE = "LJIILLIIL"

    fun install(classLoader: ClassLoader) {
        for (name in listOf(TEXT_CELL, AI_TEXT_CELL)) {
            try {
                val clazz = XposedHelpers.findClass(name, classLoader)
                val lastLog = AtomicLong(0)
                XposedHelpers.findAndHookMethod(
                    clazz,
                    BUILD_METHOD,
                    Integer.TYPE,
                    String::class.java,
                    Boolean::class.javaPrimitiveType,
                    ArrayList::class.java,
                    Integer.TYPE,
                    Boolean::class.javaPrimitiveType,
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!HotConfig.current().antiRecall) return
                            try {
                                val text = param.result as? CharSequence ?: return
                                val message = XposedHelpers.callMethod(param.thisObject, GET_MESSAGE)
                                if (!RecallTip.isRecalled(message)) return
                                val appended = RecallTip.appendTip(text)
                                if (appended !== text) {
                                    param.result = appended
                                    val now = System.currentTimeMillis()
                                    if (now - lastLog.get() > 1000) {
                                        lastLog.set(now)
                                        HookLog.i("$TAG: appended recall tip to message")
                                    }
                                }
                            } catch (t: Throwable) {
                                HookLog.e("$TAG: append tip failed", t)
                            }
                        }
                    }
                )
                HookLog.i("$TAG: hook installed on $name.$BUILD_METHOD")
            } catch (t: Throwable) {
                HookLog.e("$TAG: install failed for $name (non-fatal)", t)
            }
        }
    }
}
