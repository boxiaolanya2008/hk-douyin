package com.boxiaolanya2008.douyin.xposed

import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicLong

/**
 * 允许截屏 / 录屏。
 *
 * 抖音在部分页面（直播间、短剧、版权视频等）会给 Window 设置 `FLAG_SECURE` 阻止截屏录屏。
 * 这里 hook `PhoneWindow` 的 `setFlags` / `addFlags`，在开关开启时剥离 `FLAG_SECURE`。
 * 该行为不涉及任何数据访问，仅作用于本进程（抖音）窗口。受 [HotConfig] 热加载控制。
 */
object ScreenshotHook {
    private const val TAG = "allow_screenshot"
    private const val PHONE_WINDOW = "com.android.internal.policy.PhoneWindow"
    private const val FLAG_SECURE = WindowManager.LayoutParams.FLAG_SECURE

    fun install(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClassIfExists(PHONE_WINDOW, classLoader)
            if (clazz == null) {
                HookLog.e("$TAG: $PHONE_WINDOW not found, skip")
                return
            }
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                clazz,
                "setFlags",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().allowScreenshot) return
                        val flags = param.args[0] as Int
                        if ((flags and FLAG_SECURE) != 0) {
                            param.args[0] = flags and FLAG_SECURE.inv()
                            logOnce(lastLog)
                        }
                    }
                }
            )
            XposedHelpers.findAndHookMethod(
                clazz,
                "addFlags",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().allowScreenshot) return
                        val flags = param.args[0] as Int
                        if ((flags and FLAG_SECURE) != 0) {
                            param.args[0] = flags and FLAG_SECURE.inv()
                            logOnce(lastLog)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hooks installed on $PHONE_WINDOW.{setFlags,addFlags}")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed", t)
        }
    }

    private fun logOnce(lastLog: AtomicLong) {
        val now = System.currentTimeMillis()
        if (now - lastLog.get() > 1000) {
            lastLog.set(now)
            HookLog.i("$TAG: stripped FLAG_SECURE")
        }
    }
}
