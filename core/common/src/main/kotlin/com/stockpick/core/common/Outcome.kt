package com.stockpick.core.common

/**
 * 全局业务错误模型。所有跨层错误都在边界处转换成 AppError，
 * 禁止把原始异常字符串直接抛给 UI。
 */
sealed interface AppError {
    data class Network(val reason: String, val cause: Throwable? = null) : AppError

    data class DataUnavailable(val symbol: String?, val reason: String) : AppError

    data class InvalidConfig(val field: String, val reason: String) : AppError {
        init {
            require(field.isNotBlank()) { "field must not be blank" }
        }
    }

    data class AlgorithmFailure(val algorithmId: String, val reason: String) : AppError

    data class StorageFailure(val reason: String, val cause: Throwable? = null) : AppError

    data object Unauthorized : AppError

    data object Cancelled : AppError
}

/** 业务结果：成功携带数据，失败携带 [AppError]，不承载异常堆栈。 */
sealed interface Outcome<out T> {
    data class Success<T>(val data: T) : Outcome<T>

    data class Failure(val error: AppError) : Outcome<Nothing>
}

inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> = when (this) {
    is Outcome.Success -> Outcome.Success(transform(data))
    is Outcome.Failure -> this
}

inline fun <T> Outcome<T>.onFailure(action: (AppError) -> Unit): Outcome<T> {
    if (this is Outcome.Failure) action(error)
    return this
}
