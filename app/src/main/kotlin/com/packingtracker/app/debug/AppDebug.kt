package com.packingtracker.app.debug

import android.util.Log
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * Interruptor global de logs de depuración en el dispositivo.
 * Pon [enabled] en `false` para silenciar todos los helpers de debug.
 */
object AppDebug {
    @JvmField
    var enabled: Boolean = true

    private const val TAG = "PackingTrackerDebug"
    private const val CHUNK = 3500

    fun d(section: String, message: String) {
        if (!enabled) return
        val prefix = "[$section] "
        if (message.length <= CHUNK) {
            Log.d(TAG, prefix + message)
            return
        }
        var offset = 0
        var part = 1
        while (offset < message.length) {
            val end = minOf(offset + CHUNK, message.length)
            Log.d(TAG, "$prefix(part $part) ${message.substring(offset, end)}")
            offset = end
            part += 1
        }
    }

    fun httpInterceptor(): Interceptor = HttpDebugInterceptor()

    private class HttpDebugInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (!enabled) {
                return chain.proceed(request)
            }

            val requestBody = request.body
            val requestBodyText = if (requestBody == null) {
                "<empty>"
            } else {
                runCatching {
                    val buffer = Buffer()
                    requestBody.writeTo(buffer)
                    val charset = requestBody.contentType()
                        ?.charset(Charsets.UTF_8)
                        ?: Charsets.UTF_8
                    buffer.readString(charset)
                }.getOrElse { "<unreadable body: ${it.message}>" }
            }

            d(
                "HTTP",
                buildString {
                    appendLine("→ ${request.method} ${request.url}")
                    appendLine(formatHeaders(request.headers))
                    append("body: $requestBodyText")
                },
            )

            val started = System.nanoTime()
            val response = try {
                chain.proceed(request)
            } catch (error: Exception) {
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                d(
                    "HTTP",
                    "← ${request.method} ${request.url} FAILED after ${elapsedMs}ms: ${error.message}",
                )
                throw error
            }

            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            val rawBody = response.body
            val contentType = rawBody?.contentType()
            val bodyBytes = rawBody?.bytes() ?: ByteArray(0)
            val responseBodyText = if (bodyBytes.isEmpty()) {
                "<empty>"
            } else {
                val charset: Charset = contentType?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                String(bodyBytes, charset)
            }

            d(
                "HTTP",
                buildString {
                    appendLine("← ${response.code} ${request.method} ${request.url} (${elapsedMs}ms)")
                    appendLine(formatHeaders(response.headers))
                    append("body: $responseBodyText")
                },
            )

            return response.newBuilder()
                .body(bodyBytes.toResponseBody(contentType))
                .build()
        }

        private fun formatHeaders(headers: Headers): String {
            if (headers.size == 0) return "headers: <none>"
            return buildString {
                appendLine("headers:")
                for (i in 0 until headers.size) {
                    val name = headers.name(i)
                    val value = if (name.equals("Authorization", ignoreCase = true) ||
                        name.equals("X-Device-Token", ignoreCase = true)
                    ) {
                        redact(headers.value(i))
                    } else {
                        headers.value(i)
                    }
                    appendLine("  $name: $value")
                }
            }.trimEnd()
        }

        private fun redact(value: String): String {
            if (value.length <= 12) return "***"
            return value.take(6) + "…" + value.takeLast(4)
        }
    }
}
