package com.boxiaolanya2008.douyin

import com.boxiaolanya2008.douyin.config.ConfigProvider
import com.boxiaolanya2008.douyin.config.ModuleConfig
import com.boxiaolanya2008.douyin.xposed.XposedInit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM 单元测试：校验配置默认值、各模块开关 key 一致性与 hook 目标常量。
 * 涉及 Android/Xposed 运行时的行为在真机验收中验证（见 docs/ACCEPTANCE_CRITERIA.md）。
 */
class ConfigUnitTest {

    @Test
    fun defaults_enable_all_features() {
        val d = ModuleConfig.DEFAULTS
        assertTrue(d.noWatermark)
        assertTrue(d.antiRecall)
        assertTrue(d.blockAds)
        assertTrue(d.blockSplash)
        assertTrue(d.allowScreenshot)
        assertTrue(d.unlockDownload)
        assertTrue(d.accountProbe)
        assertTrue(d.hideVpn)
    }

    @Test
    fun provider_keys_match_module_keys() {
        assertEquals(ModuleConfig.KEY_NO_WATERMARK, ConfigProvider.KEY_NO_WATERMARK)
        assertEquals(ModuleConfig.KEY_ANTI_RECALL, ConfigProvider.KEY_ANTI_RECALL)
        assertEquals(ModuleConfig.KEY_BLOCK_ADS, ConfigProvider.KEY_BLOCK_ADS)
        assertEquals(ModuleConfig.KEY_BLOCK_SPLASH, ConfigProvider.KEY_BLOCK_SPLASH)
        assertEquals(ModuleConfig.KEY_ALLOW_SCREENSHOT, ConfigProvider.KEY_ALLOW_SCREENSHOT)
        assertEquals(ModuleConfig.KEY_UNLOCK_DOWNLOAD, ConfigProvider.KEY_UNLOCK_DOWNLOAD)
        assertEquals(ModuleConfig.KEY_ACCOUNT_PROBE, ConfigProvider.KEY_ACCOUNT_PROBE)
        assertEquals(ModuleConfig.KEY_HIDE_VPN, ConfigProvider.KEY_HIDE_VPN)
    }

    @Test
    fun authority_belongs_to_module_package() {
        assertEquals("com.boxiaolanya2008.douyin.config", ModuleConfig.AUTHORITY)
        assertTrue(ModuleConfig.AUTHORITY.startsWith(BuildConfig.APPLICATION_ID))
    }

    @Test
    fun target_package_is_douyin() {
        assertEquals("com.ss.android.ugc.aweme", XposedInit.TARGET_PACKAGE)
        assertFalse(XposedInit.TARGET_PACKAGE == BuildConfig.APPLICATION_ID)
    }
}
