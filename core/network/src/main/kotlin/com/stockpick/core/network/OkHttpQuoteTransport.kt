package com.stockpick.core.network

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.RawResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * OkHttp 实现的行情传输层。
 *
 * 时间预算：连接 2s、读 3s、整体 3s。行情是高频短请求，
 * 宁可快速失败换源，也不要在单源上吊死。
 */
class OkHttpQuoteTransport(
    private val client: OkHttpClient,
    private val clockNanos: () -> Long = System::nanoTime,
) : QuoteTransport {
    override suspend fun get(url: String, headers: Map<String, String>): Outcome<RawResponse> =
        withContext(Dispatchers.IO) {
            val startedAt = clockNanos()
            try {
                Outcome.Success(execute(url, headers, startedAt))
            } catch (error: SocketTimeoutException) {
                Outcome.Failure(AppError.Network("timeout: ${error.message}", error))
            } catch (error: IOException) {
                Outcome.Failure(AppError.Network("io: ${error.message}", error))
            }
        }

    private fun execute(url: String, headers: Map<String, String>, startedAt: Long): RawResponse {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code)
            }
            return RawResponse(body, response.code, elapsedMs(startedAt))
        }
    }

    private fun elapsedMs(startedAt: Long): Long = (clockNanos() - startedAt) / NANOS_PER_MS

    /** 非 2xx 直接抛给上层归类为 HTTP 失败，避免调用方重复判断。 */
    private class HttpStatusException(val status: Int) : IOException("http $status")

    companion object {
        private const val NANOS_PER_MS = 1_000_000L
        private const val CONNECT_TIMEOUT_SECONDS = 2L
        private const val READ_TIMEOUT_SECONDS = 3L
        private const val CALL_TIMEOUT_SECONDS = 3L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        /** 给上层装配用的工厂：上层不必直接依赖 okhttp 类型。 */
        fun createDefault(): OkHttpQuoteTransport = OkHttpQuoteTransport(defaultClient())

        /**
         * 历史 K 线用的宽松时间预算：单只 90 根日线报文更大、服务端更慢，
         * 仍用 3s 会被误判成"源挂了"（实测 push2his 首包经常 3s+）。
         */
        fun createForHistory(): OkHttpQuoteTransport = OkHttpQuoteTransport(
            OkHttpClient.Builder()
                .connectTimeout(HISTORY_CONNECT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(HISTORY_READ_SECONDS, TimeUnit.SECONDS)
                .callTimeout(HISTORY_CALL_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build(),
        )

        private const val HISTORY_CONNECT_SECONDS = 3L
        private const val HISTORY_READ_SECONDS = 8L
        private const val HISTORY_CALL_SECONDS = 10L
    }
}
