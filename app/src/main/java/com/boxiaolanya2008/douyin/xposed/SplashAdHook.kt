package com.boxiaolanya2008.douyin.xposed

import android.os.Bundle
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicLong

/**
 * 跳过开屏广告。
 *
 * 抖音 40.7.0 的开屏广告由独立 Activity `SplashAdActivity` 展示（启动页 `SplashActivity` 不受影响）。
 * 在 `SplashAdActivity.onCreate(Bundle)` 执行完成后立即 finish 并清空广告数据，直接进入主界面。
 * 受 [HotConfig] 热加载控制。
 */
object SplashAdHook {
    private const val TAG = "splash_ad"
    private const val SPLASH_AD_ACTIVITY =
        "com.bytedance.ies.ugc.aweme.commercialize.splash.show.SplashAdActivity"
    private const val SPLASH_AD_SERVICE =
        "com.bytedance.ies.ugc.aweme.commercialize.splash.service.SplashAdServiceImpl"

    fun install(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(SPLASH_AD_ACTIVITY, classLoader)
            val lastLog = AtomicLong(0)
            XposedHelpers.findAndHookMethod(
                clazz,
                "onCreate",
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().blockSplash) return
                        try {
                            val activity = param.thisObject
                            XposedHelpers.callMethod(activity, "finish")
                            val now = System.currentTimeMillis()
                            if (now - lastLog.get() > 500) {
                                lastLog.set(now)
                                HookLog.i("$TAG: SplashAdActivity dismissed")
                            }
                        } catch (t: Throwable) {
                            HookLog.e("$TAG: dismiss failed", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG: hook installed on $SPLASH_AD_ACTIVITY.onCreate")
        } catch (t: Throwable) {
            HookLog.e("$TAG: install failed", t)
        }
        // 可选：清理预加载的广告数据，减少流量消耗（失败不影响主流程）。
        runCatching {
            val service = XposedHelpers.findClass(SPLASH_AD_SERVICE, classLoader)
            XposedHelpers.findAndHookMethod(
                service,
                "LJJIFFI",
                "com.ss.android.ugc.aweme.feed.model.AwemeRawAd",
                String::class.java,
                String::class.java,
                Map::class.java,
                Map::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (HotConfig.current().blockSplash) param.result = null
                    }
                }
            )
        }
    }
}
