package com.boxiaolanya2008.douyin.xposed

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicLong

/**
 * 信息流去广告。
 *
 * 抖音视频模型中 `Aweme.getAd()` 与 `Aweme.getIsAdAweme()` 是广告判定的核心入口：
 * 返回 false 后，广告视频不再被当作广告渲染商业组件，也不会被统计/跳转广告落地页。
 * 受 [HotConfig] 热加载控制。
 *
 * 目标：com.ss.android.ugc.aweme.feed.model.Aweme (40.7.0)。
 */
object AdBlockHook {
    private const val TAG = "ad_block"
    private const val AWEME_CLASS = "com.ss.android.ugc.aweme.feed.model.Aweme"

    fun install(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(AWEME_CLASS, classLoader)
            val isAdField = XposedHelpers.findField(clazz, "isAd")
            hookBoolean(clazz, "getAd", isAdField)
            hookBoolean(clazz, "getIsAdAweme", isAdField)
            HookLog.i("$TAG: hooks installed on $AWEME_CLASS.{getAd,getIsAdAweme}")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed", t)
        }
    }

    private fun hookBoolean(clazz: Class<*>, name: String, isAdField: java.lang.reflect.Field) {
        val lastLog = AtomicLong(0)
        val calls = AtomicLong(0)
        XposedHelpers.findAndHookMethod(clazz, name, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!HotConfig.current().blockAds) return
                param.result = false
                // 热路径优化：只在每 64 次调用时读取字段做日志采样，避免频繁反射拖慢列表滚动。
                if (calls.incrementAndGet() and 63L != 0L) return
                val wasAd = runCatching { isAdField.getBoolean(param.thisObject) }.getOrDefault(false)
                if (wasAd) {
                    val now = System.currentTimeMillis()
                    if (now - lastLog.get() > 1500) {
                        lastLog.set(now)
                        HookLog.i("$TAG: filtered ad aweme via $name()")
                    }
                }
            }
        })
    }
}
