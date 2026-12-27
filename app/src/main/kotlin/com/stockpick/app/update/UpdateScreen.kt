@file:Suppress("TooManyFunctions") // 升级页按「六张卡 + 检查/下载/安装/导入」聚合，拆文件只会让状态传递更绕

package com.stockpick.app.update

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.BackBar
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.update.model.UpdateManifest
import com.stockpick.domain.update.policy.UpdatePolicy
import com.stockpick.domain.update.policy.UpdateVerdict
import com.stockpick.domain.update.policy.VersionLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val TITLE_FONT = 15
private const val ROW_FONT = 13
private const val NOTE_FONT = 11
private const val CARD_PADDING = 12
private const val CARD_CORNER = 8
private const val THIN_DIVIDER = 0.5
private const val SIGNATURE_SHOWN = 16

/** 升级页依赖：管理器 + 偏好读写。 */
class UpdateDeps(val manager: UpdateManager, val settings: UpdateSettingsStore)

/** 升级页的可变状态：清单、判定、下载进度、待装包与体检结果。 */
private class UpdateState(deps: UpdateDeps) {
    var url by mutableStateOf(deps.settings.effectiveUrl())
    var autoCheck by mutableStateOf(deps.settings.autoCheckEnabled())
    var lastCheckAt by mutableStateOf(deps.settings.lastCheckAt())
    var checking by mutableStateOf(false)
    var latest by mutableStateOf<UpdateManifest?>(null)
    var verdict by mutableStateOf<UpdateVerdict?>(null)
    var notice by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var downloading by mutableStateOf(false)
    var done by mutableStateOf(0L)
    var total by mutableStateOf(0L)
    var apk by mutableStateOf<File?>(null)
    var inspection by mutableStateOf<ApkInspection?>(null)
    var shaOk by mutableStateOf(true)
    var localName by mutableStateOf<String?>(null)
}

/**
 * 软件升级：查清单、下载、验签、覆盖安装，另给一条「从本地文件装」的离线通路。
 *
 * 覆盖安装是本页的主线：只要新包同包名同签名且版本号不小于当前，系统安装器走的就是升级，
 * 应用数据目录不动——股票池、策略参数、持仓、本地行情库都保留。
 */
@Composable
fun UpdateScreen(deps: UpdateDeps, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(deps) { UpdateState(deps) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { scope.launch { importLocal(deps, state, it) } }
    }
    Column(modifier = Modifier.fillMaxSize().background(StockColors.Background)) {
        BackBar(title = "软件升级", onBack = onBack)
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(CARD_PADDING.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VersionCard(deps.manager)
            ManifestCard(
                state = state,
                settings = deps.settings,
                onCheck = { check(deps, state, scope) },
            )
            AutoCheckCard(state, deps.settings)
            StatusCard(state)
            ResultCard(state, onDownload = { download(deps, state, scope) }, onInstall = { install(deps, state) })
            LocalApkCard(state, onPick = { picker.launch(arrayOf(APK_MIME)) }, onInstall = { install(deps, state) })
            KeepDataHint()
        }
    }
}

private const val APK_MIME = "application/vnd.android.package-archive"

@Composable
private fun VersionCard(manager: UpdateManager) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card, RoundedCornerShape(CARD_CORNER.dp))
            .padding(CARD_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "当前版本 ${VersionLabel.of(manager.currentVersionName)} (build ${manager.currentVersionCode})",
            fontSize = TITLE_FONT.sp,
            fontWeight = FontWeight.SemiBold,
            color = StockColors.Text,
        )
        Text(
            text = "版本号 ${manager.currentVersionName}：前两段是正式版本，第三段是 Beta 序号",
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
        )
        Text(
            text = "签名 " + (manager.currentSignature()?.take(SIGNATURE_SHOWN) ?: "读取失败") + "…",
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "只有同签名的包才能覆盖安装；签名不同只能卸载重装，那样会清空本地配置。",
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
        )
    }
}

@Composable
private fun ManifestCard(state: UpdateState, settings: UpdateSettingsStore, onCheck: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card, RoundedCornerShape(CARD_CORNER.dp))
            .padding(CARD_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("升级清单", fontSize = ROW_FONT.sp, fontWeight = FontWeight.Medium, color = StockColors.Text)
        OutlinedTextField(
            value = state.url,
            onValueChange = { state.url = it },
            label = { Text("清单地址（http/https，指向 update.json）", fontSize = NOTE_FONT.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (settings.hasDefaultUrl()) {
            DefaultUrlRow(state, settings)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onCheck, enabled = !state.checking) {
                Text(if (state.checking) "检查中…" else "检查更新")
            }
            Text(
                "必填 versionCode / apkUrl，可选 sizeBytes / sha256 / notes",
                fontSize = NOTE_FONT.sp,
                color = StockColors.SubText,
            )
        }
    }
}

/** 内置了默认地址时给一条回退通路：改了又改错了不用手抄回来。 */
@Composable
private fun DefaultUrlRow(state: UpdateState, settings: UpdateSettingsStore) {
    val default = settings.defaultUrl()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "默认地址 $default",
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
            modifier = Modifier.weight(1f),
        )
        if (state.url.trim() != default) {
            TextButton(onClick = { state.url = default }) { Text("恢复默认") }
        }
    }
}

/** 启动时自动检查：开关 + 节流口径 + 上次检查时间，三样都在这一张卡里说清。 */
@Composable
private fun AutoCheckCard(state: UpdateState, settings: UpdateSettingsStore) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card, RoundedCornerShape(CARD_CORNER.dp))
            .padding(CARD_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("启动时自动检查", fontSize = ROW_FONT.sp, fontWeight = FontWeight.Medium, color = StockColors.Text)
                Text(
                    "每 24 小时最多查一次清单；只在发现新版本时在「我的」页提示，不自动下载。",
                    fontSize = NOTE_FONT.sp,
                    color = StockColors.SubText,
                )
            }
            Switch(
                checked = state.autoCheck,
                onCheckedChange = {
                    state.autoCheck = it
                    settings.setAutoCheckEnabled(it)
                },
            )
        }
        Text("上次检查：${formatCheckedAt(state.lastCheckAt)}", fontSize = NOTE_FONT.sp, color = StockColors.SubText)
    }
}

private fun formatCheckedAt(millis: Long): String =
    if (millis <= 0L) {
        "尚未检查"
    } else {
        DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(millis))
    }

@Composable
private fun StatusCard(state: UpdateState) {
    if (state.error == null && state.notice == null) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card, RoundedCornerShape(CARD_CORNER.dp))
            .padding(CARD_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        state.notice?.let { Text(it, fontSize = ROW_FONT.sp, color = StockColors.Text) }
        state.error?.let { Text(it, fontSize = NOTE_FONT.sp, color = StockColors.Accent) }
    }
}

@Composable
private fun ResultCard(state: UpdateState, onDownload: () -> Unit, onInstall: () -> Unit) {
    val manifest = state.latest ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card, RoundedCornerShape(CARD_CORNER.dp))
            .padding(CARD_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "${manifest.versionName} (${manifest.versionCode}) · ${UpdatePolicy.sizeText(manifest.sizeBytes)}",
            fontSize = TITLE_FONT.sp,
            fontWeight = FontWeight.SemiBold,
            color = StockColors.Text,
        )
        if (manifest.notes.isNotBlank()) {
            Text(manifest.notes, fontSize = NOTE_FONT.sp, color = StockColors.Text)
        }
        manifest.normalizedSha256?.let {
            Text("sha256 $it", fontSize = NOTE_FONT.sp, color = StockColors.SubText, fontFamily = FontFamily.Monospace)
        }
        HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
        DownloadArea(state, onDownload = onDownload, onInstall = onInstall, verdict = state.verdict)
    }
}

@Suppress("LongParameterList") // 下载区：状态、两个动作、版本判定
@Composable
private fun DownloadArea(state: UpdateState, onDownload: () -> Unit, onInstall: () -> Unit, verdict: UpdateVerdict?) {
    when {
        state.downloading -> {
            LinearProgressIndicator(
                progress = { if (state.total > 0) state.done.toFloat() / state.total else 0f },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                color = StockColors.Accent,
            )
            Text(
                text = "已下载 ${UpdatePolicy.sizeText(state.done)}" +
                    if (state.total > 0) " / ${UpdatePolicy.sizeText(state.total)}" else "",
                fontSize = NOTE_FONT.sp,
                color = StockColors.SubText,
            )
        }
        state.apk != null -> InstallArea(state, onInstall)
        else -> Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onDownload, enabled = verdict == UpdateVerdict.NEWER) { Text("下载安装包") }
            if (verdict != UpdateVerdict.NEWER) {
                Text(
                    if (verdict == UpdateVerdict.SAME) "已经是最新版本" else "清单版本不高于已装版本",
                    fontSize = NOTE_FONT.sp,
                    color = StockColors.SubText,
                )
            }
        }
    }
}

@Composable
private fun InstallArea(state: UpdateState, onInstall: () -> Unit) {
    val inspection = state.inspection
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "已下载 ${UpdatePolicy.sizeText(state.apk?.length())}" +
                if (state.shaOk) " · 摘要一致" else " · 摘要不一致",
            fontSize = NOTE_FONT.sp,
            color = if (state.shaOk) StockColors.SubText else StockColors.Accent,
        )
        inspection?.problems?.forEach {
            Text("不能覆盖安装：$it", fontSize = NOTE_FONT.sp, color = StockColors.Accent)
        }
        Button(onClick = onInstall, enabled = inspection?.installable == true && state.shaOk) {
            Text("安装（覆盖升级）")
        }
    }
}

@Suppress("LongParameterList") // 本地安装卡：状态 + 选文件 + 安装
@Composable
private fun LocalApkCard(state: UpdateState, onPick: () -> Unit, onInstall: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card, RoundedCornerShape(CARD_CORNER.dp))
            .padding(CARD_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("从本地文件安装", fontSize = ROW_FONT.sp, fontWeight = FontWeight.Medium, color = StockColors.Text)
        Text(
            "手上有 APK 时直接选它：同样先验包名、签名与版本号，再交给系统安装器。",
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
        )
        state.localName?.let { Text("已选 $it", fontSize = NOTE_FONT.sp, color = StockColors.Text) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onPick) { Text("选择安装包") }
            if (state.inspection?.installable == true && state.apk != null && state.localName != null) {
                Button(onClick = onInstall) { Text("安装") }
            }
        }
    }
}

@Composable
private fun KeepDataHint() {
    Text(
        text = "覆盖升级不会清数据：股票池、策略参数、持仓成本、本地行情库都保留；" +
            "只有「卸载重装」或换签名才会丢，所以升级前别卸载。",
        fontSize = NOTE_FONT.sp,
        color = StockColors.SubText,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp),
    )
}

/** 校验通过后调起系统安装器；失败原因直接落在状态里。 */
private fun install(deps: UpdateDeps, state: UpdateState) {
    val apk = state.apk ?: return
    if (!state.shaOk) {
        state.error = "摘要与清单不一致，拒绝安装"
        return
    }
    if (!deps.manager.canInstallPackages()) {
        state.error = "需要先允许「安装未知应用」，已跳到设置页"
        deps.manager.openUnknownSourceSettings()
        return
    }
    when (val result = deps.manager.install(apk)) {
        is Outcome.Success -> state.error = null
        is Outcome.Failure -> state.error = "拉起安装器失败：${result.error}"
    }
}

private fun check(deps: UpdateDeps, state: UpdateState, scope: CoroutineScope) {
    val url = state.url.trim()
    if (url.isBlank()) {
        state.error = "先填清单地址"
        return
    }
    deps.settings.saveManifestUrl(url)
    state.checking = true
    state.notice = null
    state.error = null
    state.latest = null
    state.verdict = null
    state.apk = null
    state.inspection = null
    scope.launch {
        when (val result = deps.manager.fetchManifest(url)) {
            is Outcome.Success -> {
                state.latest = result.data
                state.verdict = UpdatePolicy.verdict(deps.manager.currentVersionCode, result.data)
                state.notice = when (state.verdict) {
                    UpdateVerdict.NEWER -> "发现新版本 ${result.data.versionName} (${result.data.versionCode})"
                    UpdateVerdict.SAME -> "已经是最新版本"
                    else -> "清单上的版本低于已装版本，不提供升级"
                }
                UpdatePolicy.minSdkBlockedReason(result.data.minSdk, android.os.Build.VERSION.SDK_INT)
                    ?.let { state.error = it }
                // 手动查一次也算「检查过」，静默检查的 24 小时节流从这一刻起算
                val checkedAt = System.currentTimeMillis()
                deps.settings.markChecked(checkedAt)
                state.lastCheckAt = checkedAt
            }
            is Outcome.Failure -> state.error = "检查失败：${result.error}"
        }
        state.checking = false
    }
}

private fun download(deps: UpdateDeps, state: UpdateState, scope: CoroutineScope) {
    val manifest = state.latest ?: return
    state.downloading = true
    state.done = 0
    state.total = manifest.sizeBytes ?: 0
    state.error = null
    scope.launch {
        when (val result = deps.manager.download(manifest) { done, total ->
                state.done = done
                if (total > 0) state.total = total
            }) {
            is Outcome.Success -> {
                state.apk = result.data
                state.inspection = deps.manager.inspect(result.data)
                val actual = deps.manager.sha256Of(result.data)
                state.shaOk = UpdatePolicy.shaMatches(manifest.normalizedSha256, actual)
                if (!state.shaOk) state.error = "下载包的 sha256 与清单不一致，别装"
            }
            is Outcome.Failure -> state.error = "下载失败：${result.error}"
        }
        state.downloading = false
    }
}

private suspend fun importLocal(deps: UpdateDeps, state: UpdateState, uri: Uri) {
    state.localName = uri.lastPathSegment ?: "已选文件"
    when (val result = deps.manager.importFrom(uri)) {
        is Outcome.Success -> {
            state.apk = result.data
            state.inspection = deps.manager.inspect(result.data)
            state.shaOk = true
            state.error = state.inspection?.problems?.joinToString("；")
        }
        is Outcome.Failure -> state.error = "导入失败：${result.error}"
    }
}
