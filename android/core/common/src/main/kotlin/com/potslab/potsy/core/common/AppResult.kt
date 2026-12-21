package com.potslab.potsy.core.common

sealed class AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>()

    data class Error(val message: String, val cause: Throwable? = null) : AppResult<Nothing>()

    val isSuccess: Boolean
        get() = this is Success

    fun getOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): Error? = this as? Error

    inline fun <R> map(transform: (T) -> R): AppResult<R> =
        when (this) {
            is Success -> Success(transform(value))
            is Error -> this
        }

    inline fun onSuccess(action: (T) -> Unit): AppResult<T> {
        if (this is Success) action(value)
        return this
    }

    inline fun onError(action: (Error) -> Unit): AppResult<T> {
        if (this is Error) action(this)
        return this
    }
}

fun <T> AppResult<T>.getOrThrow(): T =
    when (this) {
        is AppResult.Success -> value
        is AppResult.Error -> throw IllegalStateException(message, cause)
    }
