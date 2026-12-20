package com.boxiaolanya2008.douyin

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.boxiaolanya2008.douyin.config.FeedMonitorStore
import com.boxiaolanya2008.douyin.ui.theme.Hk抖音Theme
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 推流分析界面：展示抖音进程内抓取到的推荐流请求（`/aweme/v1/feed/`）。
 *
 * 数据来源：FeedMonitorHook → ConfigProvider("pushFeedRecord") → FeedMonitorStore。
 * 每条记录展示请求参数（pull_type / refresh_index / count 等）、响应概况（has_more / cursor / impr_id）
 * 以及返回的作品列表（类型、是否广告、是否 AIGC、作者、文案、时长、推荐理由）。
 */
class FeedMonitorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Hk抖音Theme { FeedMonitorScreen(onBack = { finish() }) }
        }
    }
}

private data class FeedRecord(
    val ts: Long,
    val query: String,
    val status: Int,
    val hasMore: Int,
    val cursor: Long,
    val imprId: String,
    val items: List<FeedItem>,
)

private data class FeedItem(
    val id: String,
    val desc: String,
    val type: Int,
    val ad: Boolean,
    val aigc: Boolean,
    val author: String,
    val duration: Int,
    val recommend: String,
)

private fun parseRecords(raw: List<String>): List<FeedRecord> = raw.mapNotNull { s ->
    runCatching {
        val o = JSONObject(s)
        val q = o.optJSONObject("query")
        val queryText = buildString {
            if (q != null) {
                val keys = q.keys()
                var first = true
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (!first) append("  ")
                    first = false
                    append(k).append('=').append(q.optString(k))
                }
            }
        }
        val arr = o.optJSONArray("items")
        val items = ArrayList<FeedItem>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                items.add(
                    FeedItem(
                        id = it.optString("id"),
                        desc = it.optString("desc"),
                        type = it.optInt("type"),
                        ad = it.optBoolean("ad"),
                        aigc = it.optBoolean("aigc"),
                        author = it.optString("author"),
                        duration = it.optInt("duration"),
                        recommend = it.optString("recommend"),
                    )
                )
            }
        }
        FeedRecord(
            ts = o.optLong("ts"),
            query = queryText,
            status = o.optInt("status", -1),
            hasMore = o.optInt("hasMore"),
            cursor = o.optLong("cursor"),
            imprId = o.optString("imprId"),
            items = items,
        )
    }.getOrNull()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedMonitorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }
    val records = remember(refreshTick) { parseRecords(FeedMonitorStore.list(context)) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feed_monitor_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                },
                actions = {
                    TextButton(onClick = { refreshTick++ }) { Text(stringResource(R.string.refresh)) }
                    TextButton(onClick = {
                        FeedMonitorStore.clear(context)
                        refreshTick++
                    }) { Text(stringResource(R.string.clear)) }
                },
            )
        }
    ) { innerPadding ->
        if (records.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.feed_monitor_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val totalItems = records.sumOf { it.items.size }
            val totalAds = records.sumOf { r -> r.items.count { it.ad } }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.feed_monitor_summary, records.size, totalItems, totalAds),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.feed_monitor_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(records) { rec -> RecordCard(rec) }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun RecordCard(rec: FeedRecord) {
    val time = remember(rec.ts) {
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(rec.ts))
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.feed_monitor_pull, time, rec.items.size),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "status=${rec.status} has_more=${rec.hasMore}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (rec.query.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = rec.query,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (rec.cursor != 0L || rec.imprId.isNotBlank()) {
                Text(
                    text = "cursor=${rec.cursor}  impr_id=${rec.imprId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            rec.items.forEachIndexed { index, item ->
                val tags = buildList {
                    add("type=${item.type}")
                    if (item.ad) add(stringResource(R.string.feed_monitor_tag_ad))
                    if (item.aigc) add("AIGC")
                }.joinToString(" ")
                Text(
                    text = "#${index + 1} [$tags] ${item.author} · ${item.duration}s",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                )
                val descLine = buildString {
                    append(item.desc.ifBlank { "(${item.id})" })
                    if (item.recommend.isNotBlank()) append("  ⟵ ").append(item.recommend.take(40))
                }
                Text(
                    text = descLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (index != rec.items.lastIndex) Spacer(Modifier.height(6.dp))
            }
        }
    }
}
