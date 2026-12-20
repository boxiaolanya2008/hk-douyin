package com.boxiaolanya2008.douyin.xposed

import android.content.Context
import android.os.SystemClock
import com.boxiaolanya2008.douyin.config.ModuleConfig
import com.boxiaolanya2008.douyin.config.RemoteConfig

/**
 * 热加载配置中心（运行在抖音进程内）。
 *
 * 所有 hook 在启动时一次性安装，每次命中时通过 [current] 读取开关；[current] 内部带有
 * 约 400ms 的 TTL 缓存，过期后通过 ConfigProvider 重新拉取模块 UI 中的最新开关。
 * 因此在模块界面切换开关后，无需重启抖音，最迟约 1 秒内对后续触发的 hook 生效。
 *
 * 读取失败时保留上一次成功拉取的快照（首次失败则使用默认值），避免 UI 进程被卸载/杀进程时误关功能。
 */
object HotConfig {
    private const val TTL_MS = 400L

    @Volatile
    private var snapshot: ModuleConfig.Snapshot = ModuleConfig.DEFAULTS

    @Volatile
    private var lastRefreshUptime: Long = 0L

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext ?: context
        refresh(force = true)
    }

    fun current(): ModuleConfig.Snapshot {
        val now = SystemClock.elapsedRealtime()
        if (now - lastRefreshUptime > TTL_MS) {
            refresh(force = false)
        }
        return snapshot
    }

    @Synchronized
    private fun refresh(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRefreshUptime <= TTL_MS) return
        val ctx = appContext ?: return
        val loaded = RemoteConfig.loadOrNull(ctx)
        lastRefreshUptime = now
        if (loaded != null && loaded != snapshot) {
            val old = snapshot
            snapshot = loaded
            HookLog.i(
                "hot_config reloaded: noWatermark ${old.noWatermark}->${loaded.noWatermark}, " +
                    "antiRecall ${old.antiRecall}->${loaded.antiRecall}, " +
                    "blockAds ${old.blockAds}->${loaded.blockAds}, " +
                    "blockSplash ${old.blockSplash}->${loaded.blockSplash}, " +
                    "allowScreenshot ${old.allowScreenshot}->${loaded.allowScreenshot}, " +
                    "unlockDownload ${old.unlockDownload}->${loaded.unlockDownload}, " +
                    "feedMonitor ${old.feedMonitor}->${loaded.feedMonitor}"
            )
        } else if (loaded != null && force) {
            snapshot = loaded
        }
    }
}
