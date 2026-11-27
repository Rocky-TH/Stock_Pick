package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.domain.manage.model.CustomSourceSpec
import java.util.UUID
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.market.selection.ElectionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

enum class ManageTab(val label: String) {
    SOURCE("数据源"),
    POOL("股票池"),
    STRATEGY("策略"),
}

/** 数据源页视图：配置 + 最近一次选源结果（用于展示分数与剔除原因）。 */
private data class SourceView(val settings: SourceSettings, val election: ElectionResult?)

/** 数据源行模型。 */
private data class SourceRowModel(val id: String, val name: String, val enabled: Boolean, val note: String)

/** 管理中心：三块配置在一个页面内切换，写完立即同步给路由。 */
@Composable
fun ManagerScreen(ctx: ManagerContext, modifier: Modifier = Modifier) {
    val snapshot by ctx.repository.state.collectAsState()
    var tab by remember { mutableStateOf(ManageTab.SOURCE) }
    var message by remember { mutableStateOf<String?>(null) }
    val bound = remember(ctx) {
        ManagerContext(ctx.repository, ctx.router, ctx.transport) { message = it }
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
                    FilterChip(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        label = { Text(entry.label) },
                    )
                }
            }
            message?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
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

@Composable
private fun SourceTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    val view = SourceView(snapshot.source, ctx.router.lastSelection())
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader("选源模式", "自动按实测权重打分，或钉死一个源；钉选源失败仍按备选链降级")
        ModeChips(ctx, scope, view)
        SourceList(ctx, scope, view)
        HorizontalDivider()
        AddSourceForm(ctx, scope)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeChips(ctx: ManagerContext, scope: CoroutineScope, view: SourceView) {
    val settings = view.settings
    val candidates = ctx.knownSources(settings)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = settings.mode == SourceMode.AUTO,
            onClick = { ctx.run(scope) { ctx.repository.setSourceMode(SourceMode.AUTO, null) } },
            label = { Text("自动打分") },
        )
        FilterChip(
            selected = settings.mode == SourceMode.MANUAL,
            onClick = {
                val first = candidates.firstOrNull()?.first
                ctx.run(scope) { ctx.repository.setSourceMode(SourceMode.MANUAL, first) }
            },
            label = { Text("手动指定") },
        )
    }
    if (settings.mode == SourceMode.MANUAL) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            candidates.forEach { (id, _) ->
                FilterChip(
                    selected = settings.pinnedSourceId == id,
                    onClick = { ctx.run(scope) { ctx.repository.setSourceMode(SourceMode.MANUAL, id) } },
                    label = { Text(id) },
                )
            }
        }
    }
    view.election?.let {
        val head = it.primary?.sourceId ?: "无可用源"
        val manual = if (it.manual) "（手动钉选）" else ""
        Text("当前选源：$head$manual", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun SourceList(ctx: ManagerContext, scope: CoroutineScope, view: SourceView) {
    SectionHeader("数据源", "开关立即生效；自定义源参加同一套打分")
    val customIds = view.settings.customSources.map { it.id }.toSet()
    ctx.knownSources(view.settings)
        .filter { (id, _) -> id !in customIds }
        .forEach { (id, name) ->
            val enabled = id !in view.settings.disabledSourceIds
            SourceRow(SourceRowModel(id, name, enabled, statusOf(id, view.election))) { next ->
                ctx.run(scope) { ctx.repository.setSourceEnabled(id, next) }
            }
        }
    view.settings.customSources.forEach { spec ->
        val enabled = spec.id !in view.settings.disabledSourceIds
        val note = statusOf(spec.id, view.election) + " · 先验 ${spec.priorScore}"
        CustomRow(
            model = SourceRowModel(spec.id, spec.displayName, enabled, note),
            onToggle = { next -> ctx.run(scope) { ctx.repository.setSourceEnabled(spec.id, next) } },
            onDelete = { ctx.run(scope) { ctx.repository.removeCustomSource(spec.id) } },
        )
    }
}

@Composable
private fun SourceRow(model: SourceRowModel, onToggle: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(model.name, fontSize = 14.sp)
                Text("${model.id} · ${model.note}", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Switch(checked = model.enabled, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun CustomRow(model: SourceRowModel, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(model.name, fontSize = 14.sp)
                Text("${model.id} · ${model.note}", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Switch(checked = model.enabled, onCheckedChange = onToggle)
            TextButton(onClick = onDelete) { Text("删除") }
        }
    }
}

@Composable
private fun AddSourceForm(ctx: ManagerContext, scope: CoroutineScope) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var prior by remember { mutableStateOf("50") }
    SectionHeader("添加数据源", "URL 用 {code} 占位；响应需与腾讯 qt.gtimg.cn 同格式，ID 自动生成")
    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("显示名称") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text("URL 模板") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = prior,
        onValueChange = { prior = it },
        label = { Text("先验分 0~100") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        enabled = name.isNotBlank() && url.contains("{code}"),
        onClick = {
            val autoId = CustomSourceSpec.ID_PREFIX + UUID.randomUUID().toString().take(ID_SUFFIX)
            val spec = CustomSourceSpec(autoId, name.trim(), url.trim(), prior.toDoubleOrNull() ?: PRIOR_DEFAULT)
            ctx.run(scope) { ctx.repository.addCustomSource(spec) }
            name = ""
            url = "https://"
            prior = "50"
        },
    ) { Text("加入数据源") }
}

private const val ID_SUFFIX = 8
private const val PRIOR_DEFAULT = 50.0

private fun ManagerContext.knownSources(settings: SourceSettings): List<Pair<String, String>> {
    val builtIns = listOf(
        "tencent" to "腾讯行情",
        "eastmoney" to "东方财富",
        "sina" to "新浪财经",
        "xueqiu" to "雪球（需 Cookie）",
    )
    return builtIns + settings.customSources.map { it.id to it.displayName }
}

private fun statusOf(id: String, election: ElectionResult?): String = when {
    election == null -> "尚未选源"
    election.primary?.sourceId == id -> "首选 · 总分 ${"%.1f".format(election.primary?.total ?: 0.0)}"
    election.chain.any { it.sourceId == id } -> "备选"
    election.excluded.any { it.sourceId == id && it.reason.startsWith("credentials") } -> "未配置凭证"
    election.excluded.any { it.sourceId == id } -> "未参与"
    else -> "待打分"
}





