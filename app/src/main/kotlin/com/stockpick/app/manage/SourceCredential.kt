package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 数据源页的一对上下文：管理仓库 + 页面协程域，多次透传时打包。 */
internal class SourceHandles(val ctx: ManagerContext, val scope: CoroutineScope)

private const val NOTE_FONT_CRED = 10
private const val ACTION_FONT_CRED = 12

/**
 * 雪球凭证表单：一段 Cookie 输入 + 保存/清除。
 *
 * 折叠着不显示时不会读凭证，展开才由 [SourceTab] 读一次当前值传进来。
 */
@Composable
internal fun CredentialSection(handles: SourceHandles, stored: String?, onStored: (String?) -> Unit) {
    var cookie by remember { mutableStateOf(stored.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = if (stored.isNullOrBlank()) "状态：未配置（雪球不参与打分）" else "状态：已配置",
            fontSize = NOTE_FONT_CRED.sp,
            color = StockColors.SubText,
        )
        OutlinedTextField(
            value = cookie,
            onValueChange = { cookie = it },
            label = { Text("Cookie（整段粘贴 xq_a_token 等）") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        CredentialActions(
            handles = handles,
            cookie = cookie,
            onCookie = { saved ->
                cookie = saved.orEmpty()
                onStored(saved)
            },
        )
    }
}

/** 保存 / 清除；成功后刷新选源结果，并把最新 Cookie 回传给页面（null 表示已清除）。 */
@Composable
private fun CredentialActions(handles: SourceHandles, cookie: String, onCookie: (String?) -> Unit) {
    val ctx = handles.ctx
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = {
            handles.scope.launch {
                when (val result = ctx.credentials.save(cookie)) {
                    is Outcome.Failure -> ctx.messenger.onError("保存失败：${result.error}")
                    is Outcome.Success -> {
                        ctx.messenger.onError(null)
                        ctx.messenger.onNotice("雪球 Cookie 已保存")
                        ctx.reselect()
                        onCookie(ctx.credentials.read())
                    }
                }
            }
        }) { Text("保存", fontSize = ACTION_FONT_CRED.sp) }
        SmallAction("清除") {
            handles.scope.launch {
                ctx.credentials.clear()
                onCookie(null)
                ctx.messenger.onNotice("雪球 Cookie 已清除")
                ctx.reselect()
            }
        }
    }
}
