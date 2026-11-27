package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.common.Outcome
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

@Composable
fun SourceTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<CustomSourceSpec?>(null) }
    val view = SourceView(snapshot.source, ctx.router.lastSelection())
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader("选源模式", "自动按实测权重打分，或钉死一个源；钉选源失败仍按备选链降级")
        ModeChips(ctx, scope, view)
        SourceList(ctx, scope, view, onDelete = { deleting = it })
        HorizontalDivider()
        AddSourceForm(ctx, scope)
        HorizontalDivider()
        CredentialSection(ctx, scope)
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

@Suppress("LongParameterList") // 四个参数是"上下文 + 作用域 + 视图 + 删除动作"，再包对象只会更难读
@Composable
private fun SourceList(
    ctx: ManagerContext,
    scope: CoroutineScope,
    view: SourceView,
    onDelete: (CustomSourceSpec) -> Unit,
) {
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
        val note = statusOf(spec.id, view.election) + " · " + spec.protocol.label + " · 先验 ${spec.priorScore}"
        CustomRow(
            model = SourceRowModel(spec.id, spec.displayName, enabled, note),
            onToggle = { next -> ctx.run(scope) { ctx.repository.setSourceEnabled(spec.id, next) } },
            onDelete = { onDelete(spec) },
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
private fun ProtocolChips(selected: SourceProtocol, onSelect: (SourceProtocol) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SourceProtocol.entries.forEach { protocol ->
            FilterChip(
                selected = protocol == selected,
                onClick = { onSelect(protocol) },
                label = { Text(protocol.label) },
            )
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
    SectionHeader("添加数据源", "URL 用 {code} 占位；ID 自动生成，加入后立即参与打分")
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
            "占位符 {code}=sh600519；响应需与 qt.gtimg.cn 文本同格式（v_sh600519=\"…\"）"
        } else {
            "占位符 {code}/{secid}/{xqcode}；响应为 JSON，按 code/price/last/current 等字段名自动识别"
        },
        fontSize = 11.sp,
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
    ) { Text("加入数据源") }
}

@Suppress("LongMethod") // 状态文本 + 输入框 + 保存/清除两个动作，属于同一个凭证表单
@Composable
private fun CredentialSection(ctx: ManagerContext, scope: CoroutineScope) {
    var cookie by remember { mutableStateOf("") }
    var stored by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        stored = ctx.credentials.read()
        cookie = stored.orEmpty()
    }
    SectionHeader("雪球凭证", "Cookie 只写入应用私有目录；为空时雪球自动剔除，保存后立即重算选源")
    Text(if (stored.isNullOrBlank()) "状态：未配置" else "状态：已配置", fontSize = 11.sp)
    OutlinedTextField(
        value = cookie,
        onValueChange = { cookie = it },
        label = { Text("Cookie（整段粘贴 xq_a_token 等）") },
        minLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            scope.launch {
                when (val result = ctx.credentials.save(cookie)) {
                    is Outcome.Failure -> ctx.messenger.onError("保存失败：${result.error}")
                    is Outcome.Success -> {
                        ctx.messenger.onError(null)
                        ctx.messenger.onNotice("雪球 Cookie 已保存")
                        ctx.reselect()
                        stored = ctx.credentials.read()
                        cookie = stored.orEmpty()
                    }
                }
            }
        }) { Text("保存") }
        TextButton(onClick = {
            scope.launch {
                ctx.credentials.clear()
                cookie = ""
                stored = null
                ctx.messenger.onNotice("雪球 Cookie 已清除")
                ctx.reselect()
            }
        }) { Text("清除") }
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
    election.primary?.sourceId == id -> "首选 · 总分 ${"%.1f".format(election.primary?.total ?: 0.0)}"
    election.chain.any { it.sourceId == id } -> "备选"
    election.excluded.any { it.sourceId == id && it.reason.startsWith("credentials") } -> "未配置凭证"
    election.excluded.any { it.sourceId == id } -> "未参与"
    else -> "待打分"
}
