package com.boxiaolanya2008.douyin.xposed

import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicLong

/**
 * 允许截屏 / 录屏。
 *
 * 抖音在部分页面（直播间、短剧、版权视频等）会给 Window 设置 `FLAG_SECURE` 阻止截屏录屏。
 * Android 17 的 `PhoneWindow#setFlags(int,int)` 不一定以精确声明形式存在于当前类（可能在不同父类/
 * 实现类或被 final 化），因此这里沿类继承链反射查找所有名为 `setFlags(int,int)` / `addFlags(int)`
 * 的方法并逐个 hook，找到任意一个即生效；全都找不到时只记录警告，不影响其它功能。
 * 受 [HotConfig] 热加载控制。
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
            var hooked = 0

            val setFlagsCallback = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().allowScreenshot) return
                    if (param.args.size != 2) return
                    val flags = param.args[0] as? Int ?: return
                    if ((flags and FLAG_SECURE) != 0) {
                        param.args[0] = flags and FLAG_SECURE.inv()
                        logOnce(lastLog)
                    }
                }
            }
            val addFlagsCallback = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().allowScreenshot) return
                    if (param.args.size != 1) return
                    val flags = param.args[0] as? Int ?: return
                    if ((flags and FLAG_SECURE) != 0) {
                        param.args[0] = flags and FLAG_SECURE.inv()
                        logOnce(lastLog)
                    }
                }
            }

            var c: Class<*>? = clazz
            val seen = HashSet<Class<*>>()
            while (c != null && c != Any::class.java && seen.add(c)) {
                for (m in runCatching { c.declaredMethods }.getOrDefault(emptyArray())) {
                    if (m.isSynthetic || m.isBridge) continue
                    val name = m.name
                    val types = m.parameterTypes
                    if (name == "setFlags" && types.size == 2 &&
                        types[0] == Int::class.javaPrimitiveType && types[1] == Int::class.javaPrimitiveType
                    ) {
                        if (hookMethod(m, setFlagsCallback)) hooked++
                    } else if (name == "addFlags" && types.size == 1 &&
                        types[0] == Int::class.javaPrimitiveType
                    ) {
                        if (hookMethod(m, addFlagsCallback)) hooked++
                    }
                }
                c = c.superclass
            }
            if (hooked > 0) {
                HookLog.i("$TAG: $hooked flag hook(s) installed on $PHONE_WINDOW hierarchy")
            } else {
                HookLog.e("$TAG: no setFlags/addFlags(int) found in $PHONE_WINDOW hierarchy, skip")
            }
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed", t)
        }
    }

    private fun hookMethod(m: Method, cb: XC_MethodHook): Boolean {
        return runCatching {
            m.isAccessible = true
            XposedBridge.hookMethod(m, cb)
            true
        }.getOrDefault(false)
    }

    private fun logOnce(lastLog: AtomicLong) {
        val now = System.currentTimeMillis()
        if (now - lastLog.get() > 1000) {
            lastLog.set(now)
            HookLog.i("$TAG: stripped FLAG_SECURE")
        }
    }
}
