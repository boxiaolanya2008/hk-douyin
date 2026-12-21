package com.boxiaolanya2008.douyin.config

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * 跨进程配置读取入口。
 *
 * 抖音进程中的 Xposed 代码通过 [android.content.ContentResolver.call] 调用本 Provider
 * 的 `getConfig` 方法拿到配置快照（热加载轮询）；这里只暴露若干布尔开关，不包含任何敏感数据，
 * 因此允许导出（exported=true）。写入仅在模块进程内由 UI 直接完成，`setConfig` 只接受模块自身调用。
 */
class ConfigProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        return when (method) {
            METHOD_GET_CONFIG -> {
                val ctx = context ?: return null
                val snap = ModuleConfig.read(ctx)
                Bundle().apply {
                    putBoolean(KEY_NO_WATERMARK, snap.noWatermark)
                    putBoolean(KEY_ANTI_RECALL, snap.antiRecall)
                    putBoolean(KEY_BLOCK_ADS, snap.blockAds)
                    putBoolean(KEY_BLOCK_SPLASH, snap.blockSplash)
                    putBoolean(KEY_ALLOW_SCREENSHOT, snap.allowScreenshot)
                    putBoolean(KEY_UNLOCK_DOWNLOAD, snap.unlockDownload)
                    putBoolean(KEY_ACCOUNT_PROBE, snap.accountProbe)
                    putBoolean(KEY_HIDE_VPN, snap.hideVpn)
                }
            }

            METHOD_SET_CONFIG -> {
                val ctx = context ?: return null
                // 仅允许模块自身进程写入，防止其他应用篡改模块开关。
                if (callingPackage != ctx.packageName) {
                    return Bundle().apply { putBoolean(KEY_OK, false) }
                }
                extras?.let { b ->
                    if (b.containsKey(KEY_NO_WATERMARK)) {
                        ModuleConfig.setFlag(ctx, KEY_NO_WATERMARK, b.getBoolean(KEY_NO_WATERMARK))
                    }
                    if (b.containsKey(KEY_ANTI_RECALL)) {
                        ModuleConfig.setFlag(ctx, KEY_ANTI_RECALL, b.getBoolean(KEY_ANTI_RECALL))
                    }
                    if (b.containsKey(KEY_BLOCK_ADS)) {
                        ModuleConfig.setFlag(ctx, KEY_BLOCK_ADS, b.getBoolean(KEY_BLOCK_ADS))
                    }
                    if (b.containsKey(KEY_BLOCK_SPLASH)) {
                        ModuleConfig.setFlag(ctx, KEY_BLOCK_SPLASH, b.getBoolean(KEY_BLOCK_SPLASH))
                    }
                    if (b.containsKey(KEY_ALLOW_SCREENSHOT)) {
                        ModuleConfig.setFlag(ctx, KEY_ALLOW_SCREENSHOT, b.getBoolean(KEY_ALLOW_SCREENSHOT))
                    }
                    if (b.containsKey(KEY_UNLOCK_DOWNLOAD)) {
                        ModuleConfig.setFlag(ctx, KEY_UNLOCK_DOWNLOAD, b.getBoolean(KEY_UNLOCK_DOWNLOAD))
                    }
                    if (b.containsKey(KEY_ACCOUNT_PROBE)) {
                        ModuleConfig.setFlag(ctx, KEY_ACCOUNT_PROBE, b.getBoolean(KEY_ACCOUNT_PROBE))
                    }
                    if (b.containsKey(KEY_HIDE_VPN)) {
                        ModuleConfig.setFlag(ctx, KEY_HIDE_VPN, b.getBoolean(KEY_HIDE_VPN))
                    }
                }
                Bundle().apply { putBoolean(KEY_OK, true) }
            }

            METHOD_PUSH_LOG -> {
                val ctx = context ?: return null
                val caller = callingPackage
                if (caller != null && caller != FEED_SOURCE_PACKAGE && caller != ctx.packageName) {
                    return Bundle().apply { putBoolean(KEY_OK, false) }
                }
                val line = extras?.getString(EXTRA_LOG_LINE)
                if (line != null) LogStore.add(ctx, line)
                Bundle().apply { putBoolean(KEY_OK, line != null) }
            }

            METHOD_GET_LOGS -> {
                val ctx = context ?: return null
                Bundle().apply { putStringArrayList(EXTRA_LOG_LINES, ArrayList(LogStore.list(ctx))) }
            }

            METHOD_CLEAR_LOGS -> {
                val ctx = context ?: return null
                LogStore.clear(ctx)
                Bundle().apply { putBoolean(KEY_OK, true) }
            }

            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val METHOD_GET_CONFIG = "getConfig"
        const val METHOD_SET_CONFIG = "setConfig"
        const val KEY_NO_WATERMARK = ModuleConfig.KEY_NO_WATERMARK
        const val KEY_ANTI_RECALL = ModuleConfig.KEY_ANTI_RECALL
        const val KEY_BLOCK_ADS = ModuleConfig.KEY_BLOCK_ADS
        const val KEY_BLOCK_SPLASH = ModuleConfig.KEY_BLOCK_SPLASH
        const val KEY_ALLOW_SCREENSHOT = ModuleConfig.KEY_ALLOW_SCREENSHOT
        const val KEY_UNLOCK_DOWNLOAD = ModuleConfig.KEY_UNLOCK_DOWNLOAD
        const val KEY_ACCOUNT_PROBE = ModuleConfig.KEY_ACCOUNT_PROBE
        const val KEY_HIDE_VPN = ModuleConfig.KEY_HIDE_VPN
        const val METHOD_PUSH_LOG = "pushLog"
        const val METHOD_GET_LOGS = "getLogs"
        const val METHOD_CLEAR_LOGS = "clearLogs"
        const val EXTRA_LOG_LINE = "line"
        const val EXTRA_LOG_LINES = "lines"
        const val FEED_SOURCE_PACKAGE = "com.ss.android.ugc.aweme"
        const val KEY_OK = "ok"
    }
}
