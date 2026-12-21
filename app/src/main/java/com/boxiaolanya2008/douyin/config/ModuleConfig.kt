package com.boxiaolanya2008.douyin.config

import android.content.Context
import android.content.SharedPreferences

/**
 * 模块配置存储。
 *
 * 模块本体进程（UI）与抖音进程（Xposed 侧）不共享内存，因此：
 * - UI 进程直接写 SharedPreferences；
 * - 抖音进程通过已导出的 [ConfigProvider] 周期性读取配置快照（热加载），不直接碰 SharedPreferences 文件。
 *
 * 所有开关默认开启，保证安装后在 LSPosed 中勾选作用域即可生效。
 */
object ModuleConfig {
    const val PREFS_NAME = "hk_douyin_config"
    const val AUTHORITY = "com.boxiaolanya2008.douyin.config"

    const val KEY_NO_WATERMARK = "enable_no_watermark"
    const val KEY_ANTI_RECALL = "enable_anti_recall"
    const val KEY_BLOCK_ADS = "enable_block_ads"
    const val KEY_BLOCK_SPLASH = "enable_block_splash"
    const val KEY_ALLOW_SCREENSHOT = "enable_allow_screenshot"

    /** 解除下载限制（一次性解锁全部：AI 视频、作者关闭下载、仅复制链接、蓝V/企业号/知名人士、普通作者）。 */
    const val KEY_UNLOCK_DOWNLOAD = "enable_unlock_download"
    /** 账号找回页面拦截探针（只读诊断日志）。 */
    const val KEY_ACCOUNT_PROBE = "enable_account_probe"
    /** 隐藏 VPN / 代理状态，避免抖音检测到 VPN 后断网。 */
    const val KEY_HIDE_VPN = "enable_hide_vpn"

    /** 对外暴露的配置快照，字段名与 Bundle key 保持一致。 */
    data class Snapshot(
        val noWatermark: Boolean,
        val antiRecall: Boolean,
        val blockAds: Boolean,
        val blockSplash: Boolean,
        val allowScreenshot: Boolean,
        val unlockDownload: Boolean,
        val accountProbe: Boolean,
        val hideVpn: Boolean,
    )

    /** 默认全部开启。 */
    val DEFAULTS = Snapshot(
        noWatermark = true,
        antiRecall = true,
        blockAds = true,
        blockSplash = true,
        allowScreenshot = true,
        unlockDownload = true,
        accountProbe = true,
        hideVpn = true,
    )

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun read(context: Context): Snapshot {
        val p = prefs(context)
        return Snapshot(
            noWatermark = p.getBoolean(KEY_NO_WATERMARK, DEFAULTS.noWatermark),
            antiRecall = p.getBoolean(KEY_ANTI_RECALL, DEFAULTS.antiRecall),
            blockAds = p.getBoolean(KEY_BLOCK_ADS, DEFAULTS.blockAds),
            blockSplash = p.getBoolean(KEY_BLOCK_SPLASH, DEFAULTS.blockSplash),
            allowScreenshot = p.getBoolean(KEY_ALLOW_SCREENSHOT, DEFAULTS.allowScreenshot),
            unlockDownload = p.getBoolean(KEY_UNLOCK_DOWNLOAD, DEFAULTS.unlockDownload),
            accountProbe = p.getBoolean(KEY_ACCOUNT_PROBE, DEFAULTS.accountProbe),
            hideVpn = p.getBoolean(KEY_HIDE_VPN, DEFAULTS.hideVpn),
        )
    }

    fun setFlag(context: Context, key: String, value: Boolean) {
        prefs(context).edit().putBoolean(key, value).apply()
    }
}
