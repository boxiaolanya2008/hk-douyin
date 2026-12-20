package com.boxiaolanya2008.douyin.xposed

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicLong

/**
 * 解除“禁止下载 / 无法保存 / 只给链接”限制（AI 生成视频、作者关闭下载、受限作品）。
 *
 * 抖音 40.7.0 的保存动作是 `LX/0wSc`（DownloadAction，implements SheetAction）：
 * 1. `LX/0wSc.LIZ(Aweme, Z)Z`：静态前置校验，命中 `IPrivacyPermissionService.LJJJJIZL(aweme) == 1`
 *    时直接弹 toast 拒绝保存（未命中则继续）。
 * 2. `LX/0wSc.execute(Context, SharePackage)`：先调用
 *    `ConsumerPermissionServiceImp.LJ(Aweme)` 拿到 `LX/0wQU`（`LIZ: LX/0wQS` 枚举
 *    NORMAL=0 / GRAYED=1 / HIDDEN=2，`LIZIZ: LX/0wSg` 提示文案）。
 *    - NORMAL → 走 `UGFileUtilsKt.LJIILL(...)` 真正执行下载；
 *    - GRAYED/HIDDEN → 执行 `LX/0wDJ.LIZ(...)` 复制链接并提示“作品暂时无法保存,链接已复制”。
 * 3. `LPPSaveVideoModule` 长按面板 / 分享面板是否显示保存入口由
 *    `ShareExtServiceImpl.needDownloadAction`、`AwemePermissionCtrlUtils.LIZ/LIZIZ`、
 *    `AwemeUtils.LJJLI/LJJIIZ`、`AwemeACLStruct$ServerExtra` 等决定。
 *
 * 本 hook 在开关开启时把以上判定全部改为“允许/正常”，使受限作品也能进入真正的下载流程
 * （下载地址由 NoWatermarkHook 替换为无水印播放源）。受 [HotConfig] 热加载控制。
 */
object DownloadUnlockHook {
    private const val TAG = "unlock_download"
    private const val AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme"
    private const val SHARE_EXT_IMPL = "com.ss.android.ugc.aweme.share.ShareExtServiceImpl"
    private const val PERMISSION_UTILS = "com.ss.android.ugc.aweme.utils.AwemePermissionCtrlUtils"
    private const val PERMISSION_SERVICE = "com.ss.android.ugc.aweme.payment.service.AwemePermissionCtrlUtilsService"
    private const val ACL_SERVER_EXTRA = "com.ss.android.ugc.aweme.share.AwemeACLStruct\$ServerExtra"
    private const val AWEME_UTILS = "com.ss.android.ugc.aweme.feed.utils.AwemeUtils"
    private const val DOWNLOAD_ACTION = "X.0wSc"
    // DownloadAction 实例 -> 原始 Aweme 是否被作者/平台限制下载（在字段被清理前记录）
    private val restrictedActions = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any, Boolean>())
    private const val CONSUMER_PERM_IMPL = "com.ss.android.ugc.aweme.spi.ConsumerPermissionServiceImp"

    fun install(classLoader: ClassLoader) {
        val awemeClass = runCatching { XposedHelpers.findClass(AWEME, classLoader) }.getOrNull()
        if (awemeClass == null) {
            HookLog.e("$TAG: Aweme class not found, skip")
            return
        }
        hookReturnTrue(SHARE_EXT_IMPL, "needDownloadAction", classLoader, awemeClass, String::class.java)
        hookReturnFalse(PERMISSION_UTILS, "LIZ", classLoader, awemeClass)
        hookReturnFalse(PERMISSION_UTILS, "LIZIZ", classLoader, awemeClass)
        hookReturnFalse(PERMISSION_SERVICE, "LIZ", classLoader, awemeClass)
        hookReturnFalse(PERMISSION_SERVICE, "LIZIZ", classLoader, awemeClass)
        hookReturnFalse(AWEME_UTILS, "LJJLI", classLoader, awemeClass)
        hookReturnFalse(AWEME_UTILS, "LJJIIZ", classLoader, awemeClass)
        hookAclServerExtra(classLoader, awemeClass)
        hookDownloadActionCheck(classLoader, awemeClass)
        hookConsumerPermissionLJ(classLoader, awemeClass)
        hookDownloadActionCtor(classLoader)
    }

    private fun hookReturnTrue(
        className: String,
        method: String,
        classLoader: ClassLoader,
        vararg params: Class<*>,
    ) = hookBoolean(className, method, classLoader, fixedResult = true, params = params)

    private fun hookReturnFalse(
        className: String,
        method: String,
        classLoader: ClassLoader,
        vararg params: Class<*>,
    ) = hookBoolean(className, method, classLoader, fixedResult = false, params = params)

    private fun hookBoolean(
        className: String,
        method: String,
        classLoader: ClassLoader,
        fixedResult: Boolean,
        vararg params: Class<*>,
    ) {
        try {
            val clazz = XposedHelpers.findClass(className, classLoader)
            val lastLog = AtomicLong(0)
            val callback = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().unlockDownload) return
                    param.result = fixedResult
                    val now = System.currentTimeMillis()
                    if (now - lastLog.get() > 2000) {
                        lastLog.set(now)
                        HookLog.i("$TAG: $className.$method forced to $fixedResult")
                    }
                }
            }
            val types = arrayOf<Any>(*params, callback)
            XposedHelpers.findAndHookMethod(clazz, method, *types)
            HookLog.i("$TAG: hook installed on $className.$method -> $fixedResult")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed for $className.$method", t)
        }
    }

    /**
     * 蓝V / 企业号 / 知名人士：作者下载权限由 `VideoControl.allowDownload / downloadSetting / preventDownloadType`
     * 与 `Aweme.preventDownload` 控制，模型在 `X.0wSc` 构造时传入。构造完成后统一清掉这些限制。
     */
    private fun hookDownloadActionCtor(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(DOWNLOAD_ACTION, classLoader)
            val lastLog = AtomicLong(0)
            XposedBridge.hookAllConstructors(clazz, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().unlockDownload) return
                    for (arg in param.args) {
                        if (arg != null && arg.javaClass.name == AWEME) {
                            if (stripAccountRestrictions(arg)) {
                                val now = System.currentTimeMillis()
                                if (now - lastLog.get() > 1000) {
                                    lastLog.set(now)
                                    HookLog.i(
                                        "$TAG: stripped download restriction on DownloadAction aweme " +
                                            "(authorType=${authorCategory(arg)})"
                                    )
                                }
                            }
                        }
                    }
                }
            })
            HookLog.i("$TAG: verified-account hook installed on $DOWNLOAD_ACTION.<init>")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed for $DOWNLOAD_ACTION.<init>", t)
        }
    }

    /**
     * 清除模型层下载限制字段：
     * - `Aweme.preventDownload = false`
     * - `VideoControl.allowDownload = true`, `downloadSetting = 0`, `preventDownloadType = 0`
     * 返回是否发生了修改。
     */
    fun stripAccountRestrictions(aweme: Any): Boolean {
        if (!HotConfig.current().unlockDownload) return false
        var changed = false
        val videoControl = readField(aweme, "videoControl")
        if (videoControl != null) {
            val allow = readField(videoControl, "allowDownload")
            if (allow != java.lang.Boolean.TRUE) {
                changed = writeField(videoControl, "allowDownload", java.lang.Boolean.TRUE) || changed
            }
            if ((readField(videoControl, "downloadSetting") as? Int ?: 0) != 0) {
                changed = writeField(videoControl, "downloadSetting", 0) || changed
            }
            if ((readField(videoControl, "preventDownloadType") as? Int ?: 0) != 0) {
                changed = writeField(videoControl, "preventDownloadType", 0) || changed
            }
        }
        if (readField(aweme, "preventDownload") == java.lang.Boolean.TRUE) {
            changed = writeField(aweme, "preventDownload", false) || changed
        }
        return changed
    }

    /**
     * 判断作者类型（仅用于日志，下载解锁对所有类型一视同仁）：
     * - enterprise：`enterpriseVerifyReason` 或 `accountCertInfo` 非空 → 企业号 / 蓝V
     * - celebrity：`customVerify` 非空 → 知名人士 / 个人认证
     * - regular：其它普通作者
     */
    fun authorCategory(aweme: Any): String {
        val author = readField(aweme, "author") ?: return "regular"
        val enterprise = !isBlank(readField(author, "enterpriseVerifyReason")) ||
            !isBlank(readField(author, "accountCertInfo"))
        if (enterprise) return "enterprise"
        if (!isBlank(readField(author, "customVerify"))) return "celebrity"
        return "regular"
    }

    private fun isBlank(v: Any?): Boolean = v == null || (v is String && v.isBlank())

    private fun findField(target: Any, name: String): Field? {
        var c: Class<*>? = target.javaClass
        while (c != null) {
            try {
                val f = c.getDeclaredField(name)
                f.isAccessible = true
                return f
            } catch (_: NoSuchFieldException) {
                c = c.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun readField(target: Any, name: String): Any? = try {
        findField(target, name)?.get(target)
    } catch (_: Throwable) {
        null
    }

    private fun writeField(target: Any, name: String, value: Any): Boolean = try {
        val f = findField(target, name) ?: return false
        f.set(target, value)
        true
    } catch (_: Throwable) {
        false
    }

    /** `LX/0wSc.LIZ(Aweme, Z)Z`：返回 false 表示不做前置拒绝。 */
    private fun hookDownloadActionCheck(classLoader: ClassLoader, awemeClass: Class<*>) {
        try {
            val clazz = XposedHelpers.findClass(DOWNLOAD_ACTION, classLoader)
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                clazz,
                "LIZ",
                awemeClass,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().unlockDownload) return
                        param.result = false
                        val now = System.currentTimeMillis()
                        if (now - lastLog.get() > 2000) {
                            lastLog.set(now)
                            HookLog.i("$TAG: DownloadAction.LIZ pre-check bypassed")
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $DOWNLOAD_ACTION.LIZ(Aweme, Z)")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed for $DOWNLOAD_ACTION.LIZ", t)
        }
    }

    /**
     * `ConsumerPermissionServiceImp.LJ(Aweme)LX/0wQU;`：
     * 把权限结果改为 `LX/0wQS.NORMAL`，让 DownloadAction 走真正的下载流程而不是“复制链接”。
     */
    private fun hookConsumerPermissionLJ(classLoader: ClassLoader, awemeClass: Class<*>) {
        try {
            val impl = XposedHelpers.findClass(CONSUMER_PERM_IMPL, classLoader)
            val quClass = XposedHelpers.findClass("X.0wQU", classLoader)
            val qsClass = XposedHelpers.findClass("X.0wQS", classLoader)
            val normal = XposedHelpers.getStaticObjectField(qsClass, "NORMAL")
            val ctor = runCatching {
                XposedHelpers.findConstructorExact(
                    quClass,
                    qsClass,
                    XposedHelpers.findClass("X.0wSg", classLoader),
                )
            }.getOrNull()
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                impl,
                "LJ",
                awemeClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().unlockDownload) return
                        val aweme = param.args[0] ?: return
                        stripAccountRestrictions(aweme)
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().unlockDownload) return
                        val original = param.result ?: return
                        val oldState = runCatching { XposedHelpers.getObjectField(original, "LIZ") }.getOrNull()
                        if (oldState == normal) return
                        try {
                            val message = runCatching { XposedHelpers.getObjectField(original, "LIZIZ") }.getOrNull()
                            val replacement = if (ctor != null) {
                                ctor.newInstance(normal, message)
                            } else {
                                XposedHelpers.setObjectField(original, "LIZ", normal)
                                original
                            }
                            param.result = replacement
                            val now = System.currentTimeMillis()
                            if (now - lastLog.get() > 1000) {
                                lastLog.set(now)
                                HookLog.i("$TAG: download permission $oldState -> NORMAL")
                            }
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: rewrite permission result failed", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $CONSUMER_PERM_IMPL.LJ(Aweme)")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed for $CONSUMER_PERM_IMPL.LJ", t)
        }
    }

    /** 把打包给分享面板的 ACL 字段改成允许下载。 */
    private fun hookAclServerExtra(classLoader: ClassLoader, awemeClass: Class<*>) {
        try {
            val clazz = XposedHelpers.findClass(ACL_SERVER_EXTRA, classLoader)
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                clazz,
                "LIZ",
                awemeClass,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().unlockDownload) return
                        val extra = param.result ?: return
                        try {
                            val wasBlocked = XposedHelpers.getObjectField(extra, "ap") == java.lang.Boolean.TRUE ||
                                (XposedHelpers.getObjectField(extra, "avp") as? Int ?: 0) != 0
                            XposedHelpers.setObjectField(extra, "ap", java.lang.Boolean.FALSE)
                            XposedHelpers.setObjectField(extra, "avp", Integer.valueOf(0))
                            // aad = author.downloadSetting；0 表示所有人可下载（蓝V/企业号默认非 0）
                            XposedHelpers.setObjectField(extra, "aad", Integer.valueOf(0))
                            if (wasBlocked) {
                                val now = System.currentTimeMillis()
                                if (now - lastLog.get() > 1000) {
                                    lastLog.set(now)
                                    HookLog.i("$TAG: cleared ACL download restriction (ap=false, avp=0)")
                                }
                            }
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: patch ServerExtra failed", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $ACL_SERVER_EXTRA.LIZ")
        } catch (t: Throwable) {
            HookLog.e("$TAG: ACL hook install failed (non-fatal)", t)
        }
    }
}
