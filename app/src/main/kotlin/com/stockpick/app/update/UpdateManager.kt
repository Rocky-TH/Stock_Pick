package com.stockpick.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.stockpick.app.BuildConfig
import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.update.codec.UpdateManifestParser
import com.stockpick.domain.update.model.UpdateManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val UPDATE_DIR = "update"
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 15_000
private const val BUFFER_SIZE = 8 * 1024
private const val HTTP_OK_MIN = 200
private const val HTTP_OK_MAX = 299
private const val APK_MIME = "application/vnd.android.package-archive"
private const val BYTE_MASK = 0xFF
private const val DIGEST_ALGORITHM = "SHA-256"

/** APK 体检结果：能不能覆盖装、为什么。 */
data class ApkInspection(
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val signature: String?,
    val problems: List<String>,
) {
    val installable: Boolean get() = problems.isEmpty()
}

/**
 * 应用内升级：查清单、下 APK、验签名、拉起系统安装器。
 *
 * 覆盖升级靠三件事成立：同一个 applicationId、同一个签名证书、versionCode 不小于当前。
 * 前两条由 [inspect] 在点安装前挡掉，第三条在挑版本时用 [UpdatePolicy] 判——
 * 只要签名一致，系统安装器走的就是"升级"，data 目录原样保留，池、策略、持仓、本地库都还在。
 */
@Suppress("TooManyFunctions") // 查、下、验、装是同一件事的四个阶段，拆开要共享包管理器与缓存目录
class UpdateManager(private val context: Context) {
    private val packageManager: PackageManager = context.packageManager

    val currentVersionCode: Int get() = BuildConfig.VERSION_CODE

    val currentVersionName: String get() = BuildConfig.VERSION_NAME

    /** minSdk 26 起就能直接问系统「本应用有没有装应用的权限」。 */
    fun canInstallPackages(): Boolean = packageManager.canRequestPackageInstalls()

    /** 去系统设置开「安装未知应用」；用户从设置返回后再点安装即可。 */
    fun unknownSourceIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 当前安装包的签名证书摘要（小写 hex），显示给用户看，也用于和 APK 比对。 */
    fun currentSignature(): String? = runCatching {
        val info = packageInfo(context.packageName, signingFlags())
        signaturesOf(info).firstOrNull()?.let(::digestOf)
    }.getOrNull()

    /** 拉清单：10 秒连接、15 秒读，失败只回错误文案，不抛异常给 UI。 */
    suspend fun fetchManifest(url: String): Outcome<UpdateManifest> = withContext(Dispatchers.IO) {
        val text = runCatching { httpGet(url) }.getOrElse {
            return@withContext Outcome.Failure(AppError.Network("清单拉取失败：${it.message}"))
        }
        UpdateManifestParser.parse(text)
    }

    /** 下载到 cache/update，边下边回报进度；返回文件路径。 */
    suspend fun download(
        manifest: UpdateManifest,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): Outcome<File> = withContext(Dispatchers.IO) {
        val target = File(updateDir(), "StockPick-${manifest.versionName}.apk")
        runCatching { streamTo(manifest.apkUrl, target, onProgress) }
            .mapCatching { target }
            .fold(
                onSuccess = { Outcome.Success(it) },
                onFailure = { Outcome.Failure(AppError.Network("下载失败：${it.message}")) },
            )
    }

    /** 体检：包名、签名、版本号逐项对比，任何一项不满足都不让装。 */
    fun inspect(file: File): ApkInspection {
        val info = packageManager.getPackageArchiveInfo(file.absolutePath, signingFlags())
            ?: return ApkInspection("", 0, "", null, listOf("这个文件不是可解析的 APK"))
        val pkg = info.packageName.orEmpty()
        val signature = signaturesOf(info).firstOrNull()?.let(::digestOf)
        val apkCode = versionCodeOf(info)
        val problems = buildList {
            if (pkg != context.packageName) add("包名是 $pkg，本机是 ${context.packageName}")
            if (signature == null || signature != currentSignature()) add("签名与本机不一致，只能卸载后重装")
            if (apkCode < currentVersionCode) {
                add("版本号 $apkCode 低于已装的 $currentVersionCode")
            }
        }
        return ApkInspection(
            packageName = pkg,
            versionCode = apkCode.toInt(),
            versionName = info.versionName.orEmpty(),
            signature = signature,
            problems = problems,
        )
    }

    /** `longVersionCode` 要 API 28，而 minSdk 是 26：Android 8.x 上退回旧字段，避免 NoSuchMethodError。 */
    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    /** 拉起系统安装器：同签名同包名时它是"升级"，不是"安装"。 */
    fun install(file: File): Outcome<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.fold(
        onSuccess = { Outcome.Success(Unit) },
        onFailure = { Outcome.Failure(AppError.StorageFailure("拉起安装器失败：${it.message}")) },
    )

    /** 下载好的包留在缓存里，装完或换版本时清掉，别让 cache 越攒越大。 */
    fun clearDownloads() {
        updateDir().listFiles()?.forEach { it.delete() }
    }

    /** 算文件摘要（小写 hex），用来和清单里写的 sha256 比对。 */
    fun sha256Of(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance(DIGEST_ALGORITHM)
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
    }.getOrNull()

    /** 跳「安装未知应用」授权页；系统设置返回后用户再点一次安装。 */
    fun openUnknownSourceSettings(): Outcome<Unit> = runCatching {
        context.startActivity(unknownSourceIntent())
    }.fold(
        onSuccess = { Outcome.Success(Unit) },
        onFailure = { Outcome.Failure(AppError.StorageFailure("打不开安装权限设置：${it.message}")) },
    )

    /** 从文件选择器导入 APK：复制到 cache/update，后续走同一套体检与安装。 */
    suspend fun importFrom(uri: Uri): Outcome<File> = withContext(Dispatchers.IO) {
        val target = File(updateDir(), "picked.apk")
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("读不到这个文件")
            target
        }.fold(
            onSuccess = { Outcome.Success(it) },
            onFailure = { Outcome.Failure(AppError.StorageFailure("导入安装包失败：${it.message}")) },
        )
    }

    private fun updateDir(): File = File(context.cacheDir, UPDATE_DIR).apply { mkdirs() }

    private fun packageInfo(name: String, flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(name, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(name, flags)
        }

    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun signaturesOf(info: PackageInfo): List<Signature> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.toList().orEmpty()
        }

    private fun digestOf(signature: Signature): String {
        val bytes = MessageDigest.getInstance(DIGEST_ALGORITHM).digest(signature.toByteArray())
        return bytes.joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
    }

    private fun httpGet(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
        }
        try {
            val code = connection.responseCode
            if (code !in HTTP_OK_MIN..HTTP_OK_MAX) throw IllegalStateException("HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun streamTo(url: String, target: File, onProgress: (Long, Long) -> Unit) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
        }
        try {
            val code = connection.responseCode
            if (code !in HTTP_OK_MIN..HTTP_OK_MAX) throw IllegalStateException("HTTP $code")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: 0L
            var done = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
            if (total > 0 && done != total) throw IllegalStateException("下载不完整：$done/$total")
        } finally {
            connection.disconnect()
        }
    }

}
