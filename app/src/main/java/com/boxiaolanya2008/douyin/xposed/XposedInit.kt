package com.boxiaolanya2008.douyin.xposed

import android.app.Application
import android.content.Context
import com.boxiaolanya2008.douyin.BuildConfig
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed 模块入口（由 assets/xposed_init 声明）。
 *
 * 只在抖音主进程 `com.ss.android.ugc.aweme` 中生效：
 * - 通过 `lpparam.processName` 过滤掉 :push / :webview / 其它子进程，避免每个子进程重复安装全部 hook
 *   造成额外内存、CPU 与日志刷屏；
 * - 同一进程内用 [installed] 保证只安装一次（防止 Application.attach 多次回调导致 hook 叠加）；
 * - Application.attach 完成后初始化 [HotConfig]（后台线程轮询 ConfigProvider）；
 * - 所有 hook 只安装一次，命中时读取 [HotConfig.current] 的 volatile 快照（无 IPC），切换开关约 1 秒内生效；
 * - 每组 hook 独立 try/catch，任何一组因版本差异失败都不会影响其它功能或抖音启动。
 */
class XposedInit : IXposedHookZygoteInit, IXposedHookLoadPackage {

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        HookLog.i("module loaded, version=${BuildConfig.VERSION_NAME}")
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PACKAGE) return
        // 只在抖音主进程生效；子进程直接跳过，不安装任何 hook。
        val proc = lpparam.processName
        if (!proc.isNullOrEmpty() && proc != TARGET_PACKAGE) return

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
        if (!installed.compareAndSet(false, true)) return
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
                "process=${procName(lpparam)}: noWatermark=${cfg.noWatermark} antiRecall=${cfg.antiRecall} " +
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

    private fun procName(lpparam: XC_LoadPackage.LoadPackageParam): String =
        lpparam.processName ?: lpparam.packageName

    companion object {
        const val TARGET_PACKAGE = "com.ss.android.ugc.aweme"
        private val installed = AtomicBoolean(false)
    }
}
