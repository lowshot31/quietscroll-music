package com.music.laya.data

import kotlinx.coroutines.withTimeoutOrNull

/** A whole Home request budget, including context bootstrap and retries. Parent cancellation propagates. */
internal suspend fun <T> boundedHomeRequest(
    timeoutMillis: Long = 20_000,
    request: suspend () -> Result<T>,
): Result<T> = withTimeoutOrNull(timeoutMillis) { request() }
    ?: Result.failure(IllegalStateException("Home request timeout"))
