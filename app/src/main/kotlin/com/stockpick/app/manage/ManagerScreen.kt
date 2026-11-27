package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class ManageTab(val label: String) {
    SOURCE("数据源"),
    POOL("股票池"),
    STRATEGY("策略"),
}

/** 提示自动消失，避免"已保存"字样一直挂在页面上。 */
private const val NOTICE_MILLIS = 4000L

/** 管理中心：三块配置在一个页面内切换，写完立即同步给路由。 */
@Suppress("LongMethod") // 页面骨架：标题、页签、两行提示、分隔线与内容挂载，属于同一个作用域
@Composable
fun ManagerScreen(ctx: ManagerContext, modifier: Modifier = Modifier) {
    val snapshot by ctx.repository.state.collectAsState()
    var tab by remember { mutableStateOf(ManageTab.SOURCE) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val bound = remember(ctx) {
        ManagerContext(
            ctx.repository,
            ctx.router,
            ctx.transport,
            ctx.universe,
            ctx.credentials,
            Messenger(onError = { error = it }, onNotice = { notice = it }),
        )
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MILLIS)
            notice = null
        }
    }
    Scaffold(modifier = modifier) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("管理中心", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ManageTab.entries.forEach { entry ->
                    FilterChip(selected = tab == entry, onClick = { tab = entry }, label = { Text(entry.label) })
                }
            }
            error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            notice?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
            HorizontalDivider()
            Box(modifier = Modifier.fillMaxSize()) {
                when (tab) {
                    ManageTab.SOURCE -> SourceTab(bound, snapshot)
                    ManageTab.POOL -> PoolTab(bound, snapshot)
                    ManageTab.STRATEGY -> StrategyTab(bound, snapshot)
                }
            }
        }
    }
}
