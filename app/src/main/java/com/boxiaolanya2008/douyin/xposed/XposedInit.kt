package com.boxiaolanya2008.douyin.xposed

import android.app.Application
import android.content.Context
import com.boxiaolanya2008.douyin.BuildConfig
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * LSPosed 模块入口（由 assets/xposed_init 声明）。
 *
 * 只在抖音 `com.ss.android.ugc.aweme` 进程中生效：
 * - Application.attach 完成后初始化 [HotConfig]（通过 ConfigProvider 读取模块开关）；
 * - **一次性安装全部 hook**，每个 hook 命中时实时读取 [HotConfig.current] 决定是否生效。
 *   因此在模块界面切换开关后无需重启抖音即可热加载生效（约 400ms 内同步）。
 * - 每组 hook 独立 try/catch，任何一组因版本差异失败都不会影响其它功能或抖音启动。
 */
class XposedInit : IXposedHookZygoteInit, IXposedHookLoadPackage {

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        HookLog.i("module loaded, version=${BuildConfig.VERSION_NAME}, path=${startupParam.modulePath}")
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PACKAGE) return

        XposedHelpers.findAndHookMethod(
            Application::class.java,
            "attach",
            Context::class.java,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    installHooks(lpparam, param.args[0] as? Context)
                }
            }
        )
    }

    private fun installHooks(lpparam: XC_LoadPackage.LoadPackageParam, context: Context?) {
        val ctx = context ?: runCatching {
            XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", lpparam.classLoader),
                "currentApplication"
            ) as? Context
        }.getOrNull() ?: return

        HotConfig.init(ctx)
        val cfg = HotConfig.current()
        val loader = lpparam.classLoader
        val pkgInfo = runCatching { ctx.packageManager.getPackageInfo(lpparam.packageName, 0) }.getOrNull()
        HookLog.i(
            "hooks installing on ${lpparam.packageName} v${pkgInfo?.versionName}(${pkgInfo?.longVersionCode}) " +
                "(hot reload enabled, ttl=400ms): noWatermark=${cfg.noWatermark} antiRecall=${cfg.antiRecall} " +
                "blockAds=${cfg.blockAds} blockSplash=${cfg.blockSplash} allowScreenshot=${cfg.allowScreenshot} " +
                "unlockDownload=${cfg.unlockDownload} accountProbe=${cfg.accountProbe}"
        )

        runCatching { NoWatermarkHook.install(loader) }
            .onFailure { HookLog.e("no_watermark: install failed", it) }
        runCatching { AntiRecallHook.install(loader) }
            .onFailure { HookLog.e("anti_recall: install failed", it) }
        runCatching { AdBlockHook.install(loader) }
            .onFailure { HookLog.e("ad_block: install failed", it) }
        runCatching { SplashAdHook.install(loader) }
            .onFailure { HookLog.e("splash_ad: install failed", it) }
        runCatching { ScreenshotHook.install(loader) }
            .onFailure { HookLog.e("allow_screenshot: install failed", it) }
        runCatching { DownloadUnlockHook.install(loader) }
            .onFailure { HookLog.e("unlock_download: install failed", it) }
        runCatching { RecallTipHook.install(loader) }
            .onFailure { HookLog.e("recall_tip: install failed", it) }
        runCatching { AccountRecoverProbeHook.install(loader) }
            .onFailure { HookLog.e("account_probe: install failed", it) }
        HookLog.i("all hook groups processed")
    }

    companion object {
        const val TARGET_PACKAGE = "com.ss.android.ugc.aweme"
    }
}
