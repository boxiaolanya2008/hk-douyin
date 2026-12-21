package com.boxiaolanya2008.douyin

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.boxiaolanya2008.douyin.config.ModuleConfig
import com.boxiaolanya2008.douyin.ui.theme.Hk抖音Theme

/**
 * 模块设置界面。
 *
 * 所有开关实时写入 SharedPreferences；抖音进程内的 Xposed 侧通过 ConfigProvider
 * 周期性轮询（约 400ms）实现热加载，修改后无需重启抖音即可生效。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Hk抖音Theme {
                SettingsScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen() {
    val context = LocalContext.current
    val initial = remember { ModuleConfig.read(context) }
    var noWatermark by remember { mutableStateOf(initial.noWatermark) }
    var antiRecall by remember { mutableStateOf(initial.antiRecall) }
    var blockAds by remember { mutableStateOf(initial.blockAds) }
    var blockSplash by remember { mutableStateOf(initial.blockSplash) }
    var allowScreenshot by remember { mutableStateOf(initial.allowScreenshot) }
    var unlockDownload by remember { mutableStateOf(initial.unlockDownload) }
    var accountProbe by remember { mutableStateOf(initial.accountProbe) }
    var hideVpn by remember { mutableStateOf(initial.hideVpn) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.app_name)) })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FeatureCard(
                title = stringResource(R.string.feature_no_watermark_title),
                description = stringResource(R.string.feature_no_watermark_desc),
                checked = noWatermark,
                onCheckedChange = {
                    noWatermark = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_NO_WATERMARK, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_anti_recall_title),
                description = stringResource(R.string.feature_anti_recall_desc),
                checked = antiRecall,
                onCheckedChange = {
                    antiRecall = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_ANTI_RECALL, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_block_ads_title),
                description = stringResource(R.string.feature_block_ads_desc),
                checked = blockAds,
                onCheckedChange = {
                    blockAds = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_BLOCK_ADS, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_block_splash_title),
                description = stringResource(R.string.feature_block_splash_desc),
                checked = blockSplash,
                onCheckedChange = {
                    blockSplash = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_BLOCK_SPLASH, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_allow_screenshot_title),
                description = stringResource(R.string.feature_allow_screenshot_desc),
                checked = allowScreenshot,
                onCheckedChange = {
                    allowScreenshot = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_ALLOW_SCREENSHOT, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_unlock_download_title),
                description = stringResource(R.string.feature_unlock_download_desc),
                checked = unlockDownload,
                onCheckedChange = {
                    unlockDownload = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_UNLOCK_DOWNLOAD, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_account_probe_title),
                description = stringResource(R.string.feature_account_probe_desc),
                checked = accountProbe,
                onCheckedChange = {
                    accountProbe = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_ACCOUNT_PROBE, it)
                },
            )
            FeatureCard(
                title = stringResource(R.string.feature_hide_vpn_title),
                description = stringResource(R.string.feature_hide_vpn_desc),
                checked = hideVpn,
                onCheckedChange = {
                    hideVpn = it
                    ModuleConfig.setFlag(context, ModuleConfig.KEY_HIDE_VPN, it)
                },
            )
            OpenProxyToolCard()
            OpenLogViewerCard()
            InfoCard()
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun FeatureCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.padding(8.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun InfoCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.info_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.info_target, "40.7.0", 400701),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.info_module_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.info_how_to_enable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OpenLogViewerCard() {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        onClick = { context.startActivity(Intent(context, LogViewerActivity::class.java)) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.open_log_viewer),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun OpenProxyToolCard() {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        onClick = { context.startActivity(Intent(context, ProxyToolActivity::class.java)) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.open_proxy_tool),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
