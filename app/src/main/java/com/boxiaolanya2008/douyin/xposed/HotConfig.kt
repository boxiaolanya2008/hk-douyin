package com.boxiaolanya2008.douyin.xposed

import android.content.Context
import com.boxiaolanya2008.douyin.config.ModuleConfig
import com.boxiaolanya2008.douyin.config.RemoteConfig
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 热加载配置中心（运行在抖音进程内）。
 *
 * 性能设计（避免在 hook 热点路径上做 IPC）：
 * - [current] 只是读取一个 volatile 快照，**不阻塞、不做 binder 调用**，可以在主线程/每帧调用；
 * - 配置同步由独立的后台守护线程每 [POLL_INTERVAL_MS] 毫秒通过 ConfigProvider 拉取一次，
 *   在后台线程完成 ContentResolver.call，结果写入 volatile 快照；
 * - 读取失败时保留上一次成功拉取的快照（首次失败使用默认值）。
 *
 * 因此在模块界面切换开关后，约 1 秒内对后续触发的 hook 生效，无需重启抖音，也不会造成 UI 卡顿。
 */
object HotConfig {
    private const val POLL_INTERVAL_MS = 800L

    @Volatile
    private var snapshot: ModuleConfig.Snapshot = ModuleConfig.DEFAULTS

    @Volatile
    private var appContext: Context? = null

    private var scheduler: ScheduledExecutorService? = null

    fun init(context: Context) {
        appContext = context.applicationContext ?: context
        synchronized(this) {
            if (scheduler == null) {
                val exec = Executors.newSingleThreadScheduledExecutor { r ->
                    Thread(r, "hk-config-poller").apply { isDaemon = true }
                }
                scheduler = exec
                exec.scheduleWithFixedDelay(
                    { refreshOnce() },
                    0L,
                    POLL_INTERVAL_MS,
                    TimeUnit.MILLISECONDS,
                )
            }
        }
    }

    /** 热路径入口：仅读取 volatile 快照，无锁、无 IPC。 */
    fun current(): ModuleConfig.Snapshot = snapshot

    /** 后台线程执行：拉取最新配置并更新快照。 */
    private fun refreshOnce() {
        try {
            val ctx = appContext ?: return
            val loaded = RemoteConfig.loadOrNull(ctx) ?: return
            val old = snapshot
            if (loaded != old) {
                snapshot = loaded
                HookLog.i(
                    "hot_config reloaded: noWatermark ${old.noWatermark}->${loaded.noWatermark}, " +
                        "antiRecall ${old.antiRecall}->${loaded.antiRecall}, " +
                        "blockAds ${old.blockAds}->${loaded.blockAds}, " +
                        "blockSplash ${old.blockSplash}->${loaded.blockSplash}, " +
                        "allowScreenshot ${old.allowScreenshot}->${loaded.allowScreenshot}, " +
                        "unlockDownload ${old.unlockDownload}->${loaded.unlockDownload}, " +
                    "accountProbe ${old.accountProbe}->${loaded.accountProbe}, " +
                    "hideVpn ${old.hideVpn}->${loaded.hideVpn}"
                )
            }
        } catch (_: Throwable) {
        }
    }
}
