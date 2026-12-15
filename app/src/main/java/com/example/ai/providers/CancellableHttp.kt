package com.example.ai.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Executes an OkHttp [Request] and ties the lifetime of the underlying [okhttp3.Call]
 * to the caller's coroutine [Job] so coroutine cancellation / user Stop immediately aborts
 * socket connects and blocking SSE stream reads.
 */
suspend inline fun <T> OkHttpClient.executeCancellable(
    request: Request,
    crossinline block: suspend (Response) -> T
): T {
    currentCoroutineContext().ensureActive()
    val call = newCall(request)
    val job = currentCoroutineContext()[Job]
    val completionHandle = job?.invokeOnCompletion { cause ->
        if (cause != null) {
            runCatching { call.cancel() }
        }
    }
    return try {
        val response = call.execute()
        response.use { r ->
            currentCoroutineContext().ensureActive()
            block(r)
        }
    } catch (ce: CancellationException) {
        runCatching { call.cancel() }
        throw ce
    } catch (t: Throwable) {
        currentCoroutineContext().ensureActive()
        throw t
    } finally {
        completionHandle?.dispose()
    }
}
