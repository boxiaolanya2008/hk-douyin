package com.boxiaolanya2008.douyin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.boxiaolanya2008.douyin.config.ModuleConfig
import com.boxiaolanya2008.douyin.ui.theme.Hk抖音Theme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root 系统代理工具（抓包测试用）。
 *
 * 原理：通过 `su -c settings put global http_proxy HOST:PORT` 设置 Android 全局 HTTP 代理
 * （等价于在 Wi-Fi 设置里手动填代理，但不需要用户界面操作，且对移动数据/所有网络生效）。
 * 配合模块的“隐藏 VPN / 代理检测”开关：系统网络栈（OkHttp/WebView/TTNet）仍走代理完成抓包，
 * 而抖音 App 层读取代理/VPN 状态的检测调用会被隐藏，用来验证能否绕过检测。
 *
 * 注意：
 * - 需要 root（su）；
 * - 代理关闭命令：`settings put global http_proxy :0` 并删除 `http_proxy` 设置项；
 * - 仅用于本机调试/学习抓包，抓包结束请务必关闭代理，否则断网。
 */
class ProxyToolActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Hk抖音Theme { ProxyToolScreen(onBack = { finish() }) }
        }
    }
}

private data class CmdResult(val ok: Boolean, val output: String)

/** 在 root shell 中执行命令；失败时返回错误信息。 */
private fun runRoot(command: String): CmdResult {
    return try {
        val proc = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val code = proc.waitFor()
        CmdResult(code == 0, out.trim().ifEmpty { "exit=$code" })
    } catch (t: Throwable) {
        CmdResult(false, t.javaClass.simpleName + ": " + (t.message ?: ""))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProxyToolScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var host by remember { mutableStateOf("192.168.1.100") }
    var port by remember { mutableStateOf("8080") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScopeCompat()

    fun refreshStatus() {
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runRoot("echo ROOT:\$(id -u); echo PROXY:\$(settings get global http_proxy)")
            }
            status = r.output
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { refreshStatus() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.proxy_tool_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.back)) } },
                actions = {
                    TextButton(onClick = { refreshStatus() }) { Text(stringResource(R.string.refresh)) }
                },
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.proxy_tool_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = host,
                onValueChange = { host = it.trim() },
                label = { Text(stringResource(R.string.proxy_tool_host)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter { ch -> ch.isDigit() }.take(5) },
                label = { Text(stringResource(R.string.proxy_tool_port)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !busy && host.isNotBlank() && port.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runRoot("settings put global http_proxy ${host.trim()}:${port.trim()}")
                            }
                            status = (if (r.ok) "ENABLE OK\n" else "ENABLE FAILED\n") + r.output
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.proxy_tool_enable)) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runRoot("settings put global http_proxy :0; settings delete global http_proxy")
                            }
                            status = (if (r.ok) "DISABLE OK\n" else "DISABLE FAILED\n") + r.output
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.proxy_tool_disable)) }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(R.string.proxy_tool_checklist_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    val hideVpn = ModuleConfig.read(context).hideVpn
                    Text(
                        text = stringResource(
                            R.string.proxy_tool_hide_vpn_state,
                            if (hideVpn) stringResource(R.string.state_on) else stringResource(R.string.state_off)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hideVpn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.proxy_tool_tips),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(R.string.proxy_tool_status),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = status.ifBlank { stringResource(R.string.proxy_tool_status_empty) },
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberCoroutineScopeCompat(): CoroutineScope {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    return scope
}
