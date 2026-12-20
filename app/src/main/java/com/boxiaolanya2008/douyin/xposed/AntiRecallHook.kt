package com.boxiaolanya2008.douyin.xposed

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicLong

/**
 * 消息防撤回（实时 + 后台 + 落库前拦截，避免撤回状态被缓存）。
 *
 * 抖音 40.7.0 的 IM SDK（bytedance/im-core）撤回链路（两类入口）：
 * A. 实时撤回指令：`X/1UdX.k3(1Uo9, 1UZ3)` → `X/1UdX.y3(Message)` 写 `s:is_recalled` 等 ext，
 *    再回调 `onRecallMessage`；App 侧 `GlobalMsgObserver.onRecallMessage` 会把会话最后一条消息预览标记为撤回。
 * B. 撤回命令落库 `X/1Ud3`（RecallMsgCmdProcessor，基类 `X/1UdN`）：
 *    - `V2(CommonPreSaveData, MessageBody, CommandMessage)`：查找本地目标消息 → `1UdN.Y2` 应用撤回 body →
 *      `1Uil.R2` 改写消息内容 → `g3` 写库 → `putExt` 写入撤回 ext；
 *    - `e0(int, CommandMessage, MessageBody)`：另一入口，内部直接调用 `f3(Message)` 用 `updateMessage` 写库；
 *    - `X/1Ubg`（`X/1UdN` 的另一子类）另行覆盖了 `V2/e0`。
 *    这些路径会把撤回状态持久化到本地数据库，重启/重新进入聊天仍显示撤回（即“缓存”问题）。
 *
 * 拦截策略（均受 [HotConfig] 热加载控制）：
 * - `Message.isRecalled()` → false；`Message.getExtValue()` 对撤回 key 返回 null（兜底：已缓存撤回 ext 的旧消息也按正常消息渲染）；
 * - `X/1UdX.y3(Message)` 直接返回 TRUE 不写 ext；`X/1UdX.k3(...)` 直接跳过（不再触发撤回观察者/删除逻辑）；
 * - `X/1Ud3.V2` 直接返回入参 CommonPreSaveData、`X/1Ud3.e0` 返回空结果对象，并兜底跳过 `f3/g3`（阻止撤回状态落库）；
 * - `X/1UdN` / `X/1Ubg` 的 `V2/e0` 执行前从 MessageBody.ext 剔除 `s:is_recalled`、`s:recalled`、`s:recall*` 等 key；
 * - 跳过 App 层 `GlobalMsgObserver.onRecallMessage`（会话列表预览不被改成撤回提示）。
 */
object AntiRecallHook {
    private const val TAG = "anti_recall"
    private const val MESSAGE_CLASS = "com.bytedance.im.core.model.Message"
    private const val RECALL_HELPER = "X.1UdX"
    private const val COMMAND_SAVE_HELPER = "X.1UdN"
    private const val RECALL_CMD_PROCESSOR = "X.1Ud3"
    private const val COMMAND_SAVE_SUBCLASS = "X.1Ubg"
    private const val COMMAND_RESULT = "X.1UcZ"
    private const val APP_OBSERVER = "com.ss.android.ugc.aweme.im.sdk.chat.GlobalMsgObserver"

    private val RECALL_KEYS = setOf("s:is_recalled", "s:recalled", "is_recalled", "s:recall_role")
    private val RECALL_PREFIX = "s:recall"

    fun install(classLoader: ClassLoader) {
        hookMessageAccessors(classLoader)
        hookMarkRecalled(classLoader)
        hookRecallCommandSkip(classLoader)
        hookRecallCmdProcessor(classLoader)
        hookCommandBodySanitizer(classLoader)
        hookAppRecallObserver(classLoader)
    }

    private fun isRecallKey(key: String?): Boolean =
        key != null && (key in RECALL_KEYS || key.startsWith(RECALL_PREFIX))

    /** 兜底：消息缓存/数据库里已经有撤回 ext 时，读取也按未撤回处理。 */
    private fun hookMessageAccessors(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(MESSAGE_CLASS, classLoader)
            XposedHelpers.findAndHookMethod(clazz, "isRecalled", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (HotConfig.current().antiRecall) param.result = false
                }
            })
            XposedHelpers.findAndHookMethod(
                clazz,
                "getExtValue",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().antiRecall) return
                        if (isRecallKey(param.args[0] as? String)) param.result = null
                    }
                }
            )
            HookLog.i("$TAG: hooks installed on $MESSAGE_CLASS.{isRecalled,getExtValue}")
        } catch (t: Throwable) {
            HookLog.e("$TAG: message accessor hook failed", t)
        }
    }

    private fun hookMarkRecalled(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(RECALL_HELPER, classLoader)
            val messageClass = XposedHelpers.findClass(MESSAGE_CLASS, classLoader)
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                clazz,
                "y3",
                messageClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().antiRecall) return
                        // 登记被撤回的目标消息，供聊天界面追加 tip 提示。
                        RecallTip.markMessage(param.args[0])
                        // 保留 SDK 的正常后处理流程，但不让 y3 往消息 ext 写 s:is_recalled。
                        param.result = java.lang.Boolean.TRUE
                        val now = System.currentTimeMillis()
                        if (now - lastLog.get() > 1000) {
                            lastLog.set(now)
                            val msg = param.args[0]
                            val id = runCatching {
                                XposedHelpers.callMethod(msg, "getMsgId").toString()
                            }.getOrDefault("?")
                            HookLog.i("$TAG: blocked recall mark on msgId=$id")
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $RECALL_HELPER.y3(Message)Boolean")
        } catch (t: Throwable) {
            HookLog.e("$TAG: y3 hook failed", t)
        }
    }

    /** 实时撤回指令入口 `X/1UdX.k3(1Uo9, 1UZ3)`：直接跳过，避免进入撤回处理与观察者分发。 */
    private fun hookRecallCommandSkip(classLoader: ClassLoader) {
        try {
            val helper = XposedHelpers.findClass(RECALL_HELPER, classLoader)
            val uo9 = XposedHelpers.findClass("X.1Uo9", classLoader)
            val uz3 = XposedHelpers.findClassIfExists("X.1UZ3", classLoader) ?: return
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                helper,
                "k3",
                uo9,
                uz3,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().antiRecall) return
                        // 1Uo9 包装对象：U2(0) 取出目标 Message 并登记。
                        runCatching {
                            val wrapper = param.args[0]
                            val msg = XposedHelpers.callMethod(wrapper, "U2", 0)
                            RecallTip.markMessage(msg)
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastLog.get() > 1000) {
                            lastLog.set(now)
                            HookLog.i("$TAG: skipped recall command in $RECALL_HELPER.k3")
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $RECALL_HELPER.k3(1Uo9,1UZ3)")
        } catch (t: Throwable) {
            HookLog.e("$TAG: k3 hook failed (non-fatal)", t)
        }
    }

    /**
     * 撤回命令落库处理器 `X/1Ud3`（RecallMsgCmdProcessor）：
     * 跳过 V2 / e0，并兜底跳过 f3 / g3，阻止撤回状态（ext/内容/数据库）被写入本地缓存。
     */
    private fun hookRecallCmdProcessor(classLoader: ClassLoader) {
        val helper = runCatching { XposedHelpers.findClass(RECALL_CMD_PROCESSOR, classLoader) }.getOrNull()
        if (helper == null) {
            HookLog.e("$TAG: $RECALL_CMD_PROCESSOR not found, skip")
            return
        }
        val bodyClass = runCatching {
            XposedHelpers.findClass("com.bytedance.im.core.proto.MessageBody", classLoader)
        }.getOrNull()
        val dataClass = runCatching {
            XposedHelpers.findClass(
                "com.bytedance.im.core.internal.data.save.bean.CommonPreSaveData", classLoader
            )
        }.getOrNull()
        val cmdClass = runCatching {
            XposedHelpers.findClass("com.bytedance.im.core.model.CommandMessage", classLoader)
        }.getOrNull()
        val messageClass = runCatching { XposedHelpers.findClass(MESSAGE_CLASS, classLoader) }.getOrNull()
        val resultClass = runCatching { XposedHelpers.findClass(COMMAND_RESULT, classLoader) }.getOrNull()

        // V2: 返回入参 preSaveData（不修改、不写库、不弹观察者）
        if (bodyClass != null && dataClass != null && cmdClass != null) {
            try {
                val lastLog = AtomicLong(0)
                XposedHelpers.findAndHookMethod(
                    helper,
                    "V2",
                    dataClass,
                    bodyClass,
                    cmdClass,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (!HotConfig.current().antiRecall) return
                            RecallTip.markFromBody(param.args[1])
                            param.result = param.args[0]
                            val now = System.currentTimeMillis()
                            if (now - lastLog.get() > 1000) {
                                lastLog.set(now)
                                HookLog.i("$TAG: skipped $RECALL_CMD_PROCESSOR.V2 (recall not persisted)")
                            }
                        }
                    }
                )
                HookLog.i("$TAG: hook installed on $RECALL_CMD_PROCESSOR.V2")
            } catch (t: Throwable) {
                HookLog.e("$TAG: $RECALL_CMD_PROCESSOR.V2 hook failed", t)
            }

            // e0: 返回空 LX/1UcZ，避免 f3/updateMessage 写库
            try {
                XposedHelpers.findAndHookMethod(
                    helper,
                    "e0",
                    Integer.TYPE,
                    cmdClass,
                    bodyClass,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (!HotConfig.current().antiRecall) return
                            RecallTip.markFromBody(param.args[2])
                            if (resultClass != null) {
                                param.result = XposedHelpers.newInstance(resultClass)
                            }
                        }
                    }
                )
                HookLog.i("$TAG: hook installed on $RECALL_CMD_PROCESSOR.e0")
            } catch (t: Throwable) {
                HookLog.e("$TAG: $RECALL_CMD_PROCESSOR.e0 hook failed (non-fatal)", t)
            }
        }

        // 兜底：f3(Message)Z / g3(CommonPreSaveData, Message)V
        if (messageClass != null) {
            try {
                XposedHelpers.findAndHookMethod(
                    helper,
                    "f3",
                    messageClass,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (HotConfig.current().antiRecall) param.result = false
                        }
                    }
                )
                HookLog.i("$TAG: hook installed on $RECALL_CMD_PROCESSOR.f3")
            } catch (_: Throwable) {
            }
        }
        if (dataClass != null && messageClass != null) {
            try {
                XposedHelpers.findAndHookMethod(
                    helper,
                    "g3",
                    dataClass,
                    messageClass,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (HotConfig.current().antiRecall) param.result = null
                        }
                    }
                )
                HookLog.i("$TAG: hook installed on $RECALL_CMD_PROCESSOR.g3")
            } catch (_: Throwable) {
            }
        }
    }

    /** 在其它基类/子类的指令保存入口落库前，从 MessageBody.ext 剔除撤回标记。 */
    private fun hookCommandBodySanitizer(classLoader: ClassLoader) {
        val bodyClass = runCatching {
            XposedHelpers.findClass("com.bytedance.im.core.proto.MessageBody", classLoader)
        }.getOrNull()
        val dataClass = runCatching {
            XposedHelpers.findClass(
                "com.bytedance.im.core.internal.data.save.bean.CommonPreSaveData", classLoader
            )
        }.getOrNull()
        val cmdClass = runCatching {
            XposedHelpers.findClass("com.bytedance.im.core.model.CommandMessage", classLoader)
        }.getOrNull()
        if (bodyClass == null || dataClass == null || cmdClass == null) {
            HookLog.e("$TAG: proto classes not found, skip command sanitizer")
            return
        }
        for (className in listOf(COMMAND_SAVE_HELPER, COMMAND_SAVE_SUBCLASS, RECALL_CMD_PROCESSOR)) {
            val helper = runCatching { XposedHelpers.findClass(className, classLoader) }.getOrNull()
            if (helper == null) {
                HookLog.e("$TAG: $className not found, skip command sanitizer")
                continue
            }
            hookSanitize(helper, "V2", dataClass, bodyClass, cmdClass)
            hookSanitize(helper, "e0", Integer.TYPE, cmdClass, bodyClass)
        }
    }

    private fun hookSanitize(helper: Class<*>, method: String, vararg params: Class<*>) {
        val lastLog = AtomicLong(0)
        try {
            XposedHelpers.findAndHookMethod(
                helper,
                method,
                *params,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().antiRecall) return
                        val body = param.args.firstOrNull { it != null && it.javaClass.name.endsWith("MessageBody") }
                            ?: return
                        try {
                            RecallTip.markFromBody(body)
                            val ext = XposedHelpers.getObjectField(body, "ext") as? MutableMap<*, *> ?: return
                            val removed = ArrayList<String>()
                            val it = ext.keys.iterator()
                            while (it.hasNext()) {
                                val k = it.next()
                                if (k is String && isRecallKey(k)) {
                                    it.remove()
                                    removed.add(k)
                                }
                            }
                            if (removed.isNotEmpty()) {
                                val now = System.currentTimeMillis()
                                if (now - lastLog.get() > 1000) {
                                    lastLog.set(now)
                                    HookLog.i("$TAG: stripped recall ext $removed before ${helper.simpleName}.$method()")
                                }
                            }
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: sanitize ext failed in ${helper.simpleName}.$method", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: sanitizer installed on ${helper.simpleName}.$method")
        } catch (t: Throwable) {
            HookLog.e("$TAG: sanitizer install failed for ${helper.simpleName}.$method", t)
        }
    }

    /** App 层撤回观察者：跳过原逻辑，防止会话最后一条消息预览被改成撤回提示。 */
    private fun hookAppRecallObserver(classLoader: ClassLoader) {
        try {
            val observer = XposedHelpers.findClass(APP_OBSERVER, classLoader)
            val messageClass = XposedHelpers.findClass(MESSAGE_CLASS, classLoader)
            XposedHelpers.findAndHookMethod(
                observer,
                "onRecallMessage",
                messageClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (HotConfig.current().antiRecall) {
                            RecallTip.markMessage(param.args[0])
                            param.result = null
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $APP_OBSERVER.onRecallMessage(Message)")
        } catch (t: Throwable) {
            HookLog.e("$TAG: app observer hook failed (non-fatal)", t)
        }
    }
}
