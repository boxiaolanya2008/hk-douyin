package com.boxiaolanya2008.douyin.config

import android.content.Context
import android.net.Uri

/**
 * Xposed 侧（运行在抖音进程内）读取模块配置的客户端。
 *
 * 读取失败（例如模块本体被卸载、Provider 暂时不可用）时回退到 [ModuleConfig.DEFAULTS]，
 * 保证功能默认启用且不会因为配置读取异常影响抖音启动。
 */
object RemoteConfig {
    fun load(context: Context): ModuleConfig.Snapshot {
        return loadOrNull(context) ?: ModuleConfig.DEFAULTS
    }

    /** 尝试读取配置；Provider 不可用时返回 null（与默认值区分，供热加载保留旧快照）。 */
    fun loadOrNull(context: Context): ModuleConfig.Snapshot? {
        return try {
            val uri = Uri.parse("content://${ModuleConfig.AUTHORITY}")
            val bundle = context.contentResolver.call(uri, ConfigProvider.METHOD_GET_CONFIG, null, null)
                ?: return null
            ModuleConfig.Snapshot(
                noWatermark = bundle.getBoolean(ConfigProvider.KEY_NO_WATERMARK, ModuleConfig.DEFAULTS.noWatermark),
                antiRecall = bundle.getBoolean(ConfigProvider.KEY_ANTI_RECALL, ModuleConfig.DEFAULTS.antiRecall),
                blockAds = bundle.getBoolean(ConfigProvider.KEY_BLOCK_ADS, ModuleConfig.DEFAULTS.blockAds),
                blockSplash = bundle.getBoolean(ConfigProvider.KEY_BLOCK_SPLASH, ModuleConfig.DEFAULTS.blockSplash),
                allowScreenshot = bundle.getBoolean(
                    ConfigProvider.KEY_ALLOW_SCREENSHOT, ModuleConfig.DEFAULTS.allowScreenshot
                ),
                unlockDownload = bundle.getBoolean(
                    ConfigProvider.KEY_UNLOCK_DOWNLOAD, ModuleConfig.DEFAULTS.unlockDownload
                ),
                accountProbe = bundle.getBoolean(
                    ConfigProvider.KEY_ACCOUNT_PROBE, ModuleConfig.DEFAULTS.accountProbe
                ),
                hideVpn = bundle.getBoolean(
                    ConfigProvider.KEY_HIDE_VPN, ModuleConfig.DEFAULTS.hideVpn
                ),
            )
        } catch (_: Throwable) {
            null
        }
    }
}
