package com.stockpick.app.manage

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 雪球 Cookie 存储：`filesDir/market/xueqiu_cookie.txt`。
 *
 * 只落在应用私有目录，不写日志、不进仓库；空串视为未配置，源会被自动剔除。
 */
class XueqiuCookieStore(private val file: File) {
    suspend fun read(): String? = withContext(Dispatchers.IO) {
        runCatching { file.takeIf { it.isFile }?.readText()?.trim()?.ifBlank { null } }.getOrNull()
    }

    suspend fun save(raw: String): Outcome<Unit> = withContext(Dispatchers.IO) {
        val cookie = raw.trim()
        if (cookie.isEmpty()) {
            return@withContext Outcome.Failure(AppError.InvalidConfig("cookie", "Cookie 不能为空"))
        }
        write(cookie)
    }

    suspend fun clear(): Outcome<Unit> = withContext(Dispatchers.IO) {
        runCatching { file.delete() }.fold(
            onSuccess = { Outcome.Success(Unit) },
            onFailure = { Outcome.Failure(AppError.StorageFailure("clear cookie failed: ${it.message}", it)) },
        )
    }

    private fun write(cookie: String): Outcome<Unit> = runCatching {
        val parent = file.parentFile ?: error("no parent dir")
        parent.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        tmp.writeText(cookie)
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "rename cookie file failed" }
        }
    }.fold(
        onSuccess = { Outcome.Success(Unit) },
        onFailure = { Outcome.Failure(AppError.StorageFailure("save cookie failed: ${it.message}", it)) },
    )

    companion object {
        const val FILE_NAME = "xueqiu_cookie.txt"
    }
}
