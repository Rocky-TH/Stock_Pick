package com.stockpick.app.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.CompactChip
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.model.CodePlaceholders
import com.stockpick.core.model.SourceProtocol
import com.stockpick.domain.manage.model.CustomSourceSpec
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.market.selection.ElectionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

/** 数据源页视图：配置 + 最近一次选源结果（用于展示分数与剔除原因）。 */
private data class SourceView(val settings: SourceSettings, val election: ElectionResult?)

/** 数据源行模型。 */
private data class SourceRowModel(val id: String, val name: String, val enabled: Boolean, val note: String)

private const val ROW_FONT = 12
private const val NOTE_FONT_SRC = 10

@Composable
fun SourceTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<CustomSourceSpec?>(null) }
    val view = SourceView(snapshot.source, ctx.router.lastSelection())
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader("选源模式", "自动按实测权重打分；钉选源失败仍按备选链降级")
        ModeChips(ctx, scope, view)
        HorizontalDivider(color = StockColors.Divider)
        SourceList(ctx, scope, view, onDelete = { deleting = it })
        HorizontalDivider(color = StockColors.Divider)
        SourceExtras(ctx, scope)
    }

    deleting?.let { spec ->
        ConfirmDialog(
            title = "删除数据源",
            message = "将删除 ${spec.displayName}（${spec.id}）。已停用/钉选状态一并清除，确定吗？",
            confirmLabel = "删除",
            onConfirm = {
                deleting = null
                ctx.run(scope) { ctx.repository.removeCustomSource(spec.id) }
            },
            onDismiss = { deleting = null },
        )
    }
}

/** 页尾两块低频表单：添加数据源、雪球凭证，默认都收起。 */
@Composable
private fun SourceExtras(ctx: ManagerContext, scope: CoroutineScope) {
    var addingOpen by remember { mutableStateOf(false) }
    var credentialsOpen by remember { mutableStateOf(false) }
    var storedCookie by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { storedCookie = ctx.credentials.read() }
    SectionToggle(
        title = "添加数据源",
        subtitle = "URL 用 {code} 占位，加入后立即参与打分",
        open = addingOpen,
        onToggle = { addingOpen = !addingOpen },
    )
    if (addingOpen) AddSourceForm(ctx, scope)
    SectionToggle(
        title = "雪球凭证",
        subtitle = if (storedCookie.isNullOrBlank()) "未配置：雪球自动剔除" else "已配置",
        open = credentialsOpen,
        onToggle = { credentialsOpen = !credentialsOpen },
    )
    if (credentialsOpen) {
        CredentialSection(SourceHandles(ctx, scope), storedCookie) { storedCookie = it }
    }
}

@Composable
private fun ModeChips(ctx: ManagerContext, scope: CoroutineScope, view: SourceView) {
    SourceModeRow(ctx, scope, view)
    if (view.settings.mode == SourceMode.MANUAL) PinnedChips(ctx, scope, view.settings)
}

/** 模式二选一 + 当前生效源的一行提示。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SourceModeRow(ctx: ManagerContext, scope: CoroutineScope, view: SourceView) {
    val settings = view.settings
    val candidates = ctx.knownSources(settings)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        CompactChip(
            text = "自动打分",
            selected = settings.mode == SourceMode.AUTO,
            onClick = { ctx.run(scope) { ctx.repository.setSourceMode(SourceMode.AUTO, null) } },
        )
        CompactChip(
            text = "手动指定",
            selected = settings.mode == SourceMode.MANUAL,
            onClick = {
                val first = candidates.firstOrNull()?.first
                ctx.run(scope) { ctx.repository.setSourceMode(SourceMode.MANUAL, first) }
            },
        )
        CurrentSourceText(view.election)
    }
}

/** 当前生效源：主源 id 一行，钉选时补个「（钉选）」。 */
@Composable
private fun RowScope.CurrentSourceText(election: ElectionResult?) {
    if (election == null) return
    val head = election.primary?.sourceId ?: "无可用源"
    val manual = if (election.manual) "（钉选）" else ""
    Text(
        text = "当前：$head$manual",
        fontSize = 10.sp,
        color = StockColors.SubText,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        modifier = Modifier.weight(1f),
    )
}

/** 手动模式下的钉选源列表。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PinnedChips(ctx: ManagerContext, scope: CoroutineScope, settings: SourceSettings) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        ctx.knownSources(settings).forEach { (id, _) ->
            CompactChip(
                text = id,
                selected = settings.pinnedSourceId == id,
                onClick = { ctx.run(scope) { ctx.repository.setSourceMode(SourceMode.MANUAL, id) } },
            )
        }
    }
}

@Suppress("LongParameterList") // 四个参数是"上下文 + 作用域 + 视图 + 删除动作"，再包对象只会更难读
@Composable
private fun SourceList(
    ctx: ManagerContext,
    scope: CoroutineScope,
    view: SourceView,
    onDelete: (CustomSourceSpec) -> Unit,
) {
    SectionHeader("数据源", "开关立即生效；点一行看 ID、协议与打分")
    val customIds = view.settings.customSources.map { it.id }.toSet()
    ctx.knownSources(view.settings)
        .filter { (id, _) -> id !in customIds }
        .forEach { (id, name) ->
            val enabled = id !in view.settings.disabledSourceIds
            SourceRow(
                model = SourceRowModel(id, name, enabled, statusOf(id, view.election)),
                detail = "源 ID：$id · 参加同一套打分，失败会自动降级到下一名",
                actions = SourceRowActions(
                    onToggle = { next -> ctx.run(scope) { ctx.repository.setSourceEnabled(id, next) } },
                    onDelete = null,
                ),
            )
        }
    view.settings.customSources.forEach { spec ->
        val enabled = spec.id !in view.settings.disabledSourceIds
        SourceRow(
            model = SourceRowModel(spec.id, spec.displayName, enabled, statusOf(spec.id, view.election)),
            detail = "源 ID：${spec.id} · ${spec.protocol.label} · 先验 ${spec.priorScore}",
            actions = SourceRowActions(
                onToggle = { next -> ctx.run(scope) { ctx.repository.setSourceEnabled(spec.id, next) } },
                onDelete = { onDelete(spec) },
            ),
        )
    }
}

/** 数据源行上的两个动作：启停、删除（内置源没有删除）。 */
private class SourceRowActions(val onToggle: (Boolean) -> Unit, val onDelete: (() -> Unit)?)

/** 折叠状态与切换，行内外两层都要用。 */
private class RowExpand(val open: Boolean, val onToggle: () -> Unit)

/**
 * 数据源行：默认一行「名称 + 状态 + 开关」，点一下才展开 ID、协议、先验分。
 *
 * 之前每行两行小字，六个源就把一屏占满；现在一屏能同时看到模式、全部源和折叠入口。
 */
@Composable
private fun SourceRow(model: SourceRowModel, detail: String, actions: SourceRowActions) {
    var open by remember(model.id, model.note) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
            SourceRowHead(model, actions.onToggle)
            SourceRowLine(model, RowExpand(open) { open = !open }, actions.onDelete)
            if (open) {
                Text(detail, color = StockColors.SubText, fontSize = NOTE_FONT_SRC.sp)
            }
        }
    }
}

/** 首行：名称 + 状态（首选用红字）+ 开关。 */
@Composable
private fun SourceRowHead(model: SourceRowModel, onToggle: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = model.name,
            fontSize = ROW_FONT.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = model.note,
            color = if (model.note.startsWith("首选")) StockColors.Accent else StockColors.SubText,
            fontSize = NOTE_FONT_SRC.sp,
            maxLines = 1,
        )
        Switch(
            checked = model.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** 次行：折叠入口 + 源 id + 删除。 */
@Composable
private fun SourceRowLine(model: SourceRowModel, expand: RowExpand, onDelete: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (expand.open) "▴ 收起" else "▾ 详情",
            color = StockColors.Accent,
            fontSize = NOTE_FONT_SRC.sp,
            modifier = Modifier
                .clickable(onClick = expand.onToggle)
                .padding(vertical = 1.dp),
        )
        Text(
            text = model.id,
            color = StockColors.SubText,
            fontSize = NOTE_FONT_SRC.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        onDelete?.let { SmallAction("删除", onClick = it) }
    }
}

@Composable
private fun ProtocolChips(selected: SourceProtocol, onSelect: (SourceProtocol) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SourceProtocol.entries.forEach { protocol ->
            CompactChip(text = protocol.label, selected = protocol == selected, onClick = { onSelect(protocol) })
        }
    }
}

@Suppress("LongMethod") // 添加源的四个字段 + 协议提示是一个连续表单，拆开反而丢焦点
@Composable
private fun AddSourceForm(ctx: ManagerContext, scope: CoroutineScope) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var prior by remember { mutableStateOf("50") }
    var protocol by remember { mutableStateOf(SourceProtocol.TENCENT_TEXT) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
        ProtocolChips(selected = protocol, onSelect = { protocol = it })
        Text(
            if (protocol == SourceProtocol.TENCENT_TEXT) {
                "占位符 {code}=sh600519；响应需与 qt.gtimg.cn 文本同格式"
            } else {
                "占位符 {code}/{secid}/{xqcode}；响应为 JSON，按 code/price/last 等字段名自动识别"
            },
            fontSize = 10.sp,
            color = StockColors.SubText,
        )
        OutlinedTextField(
            value = prior,
            onValueChange = { prior = it },
            label = { Text("先验分 0~100") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = name.isNotBlank() && CodePlaceholders.ALL.any(url::contains),
            onClick = {
                val autoId = CustomSourceSpec.ID_PREFIX + UUID.randomUUID().toString().take(ID_SUFFIX)
                val spec = CustomSourceSpec(
                    id = autoId,
                    displayName = name.trim(),
                    urlTemplate = url.trim(),
                    priorScore = prior.toDoubleOrNull() ?: PRIOR_DEFAULT,
                    protocol = protocol,
                )
                ctx.run(scope) { ctx.repository.addCustomSource(spec) }
                name = ""
                url = "https://"
                prior = "50"
            },
        ) { Text("加入数据源", fontSize = 12.sp) }
    }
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
    election.primary?.sourceId == id -> "首选 · ${"%.1f".format(election.primary?.total ?: 0.0)}"
    election.chain.any { it.sourceId == id } -> "备选"
    election.excluded.any { it.sourceId == id && it.reason.startsWith("credentials") } -> "未配置凭证"
    election.excluded.any { it.sourceId == id } -> "未参与"
    else -> "待打分"
}

