package com.packingtracker.app.debug

import android.content.Context
import android.util.Log
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.File
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Interruptor global de logs de depuración en el dispositivo.
 * Arranca apagado; [init] lo enciende solo en builds debuggables.
 * Pon [enabled] en `false` para silenciar todos los helpers de debug.
 *
 * En algunos equipos (p. ej. con depuración inalámbrica) Logcat no es legible
 * (`0 B readable`). Por eso también se escribe en un archivo local:
 * `files/debug/packing-debug.log`
 *
 * Nunca registra cuerpos de login ni tokens en claro.
 */
object AppDebug {
    @JvmField
    var enabled: Boolean = false

    private const val TAG = "PackingTrackerDebug"
    private const val CHUNK = 3500
    private const val LOG_FILE_NAME = "packing-debug.log"
    private const val MAX_LOG_BYTES = 2L * 1024L * 1024L

    @Volatile
    private var logFile: File? = null

    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val lock = Any()

    fun init(context: Context) {
        val debuggable = (context.applicationInfo.flags and
            android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        enabled = debuggable
        if (!enabled) {
            return
        }
        val dir = File(context.applicationContext.filesDir, "debug")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        logFile = File(dir, LOG_FILE_NAME)
        announce()
    }

    fun logFileOrNull(): File? = logFile?.takeIf { it.exists() }

    fun clearLogs() {
        synchronized(lock) {
            logFile?.writeText("")
        }
        d("AppDebug", "logs cleared")
    }

    fun announce() {
        if (!enabled) return
        val path = logFile?.absolutePath ?: "(sin archivo)"
        val message = "AppDebug ENABLED — archivo: $path"
        Log.i(TAG, message)
        appendFile("I", "AppDebug", message)
    }

    fun d(section: String, message: String) {
        if (!enabled) return
        val prefix = "[$section] "
        // Info: en Logcat el nivel Debug suele estar oculto.
        if (message.length <= CHUNK) {
            Log.i(TAG, prefix + message)
        } else {
            var offset = 0
            var part = 1
            while (offset < message.length) {
                val end = minOf(offset + CHUNK, message.length)
                Log.i(TAG, "$prefix(part $part) ${message.substring(offset, end)}")
                offset = end
                part += 1
            }
        }
        appendFile("I", section, message)
    }

    fun httpInterceptor(): Interceptor = HttpDebugInterceptor()

    private fun appendFile(level: String, section: String, message: String) {
        val file = logFile ?: return
        val stamp = timeFormat.format(Date())
        val line = "$stamp $level [$section] $message\n"
        synchronized(lock) {
            runCatching {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val trimmed = file.readText().takeLast((MAX_LOG_BYTES / 2).toInt())
                    file.writeText("…(truncated)…\n$trimmed")
                }
                file.appendText(line)
            }
        }
    }

    private class HttpDebugInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (!enabled) {
                return chain.proceed(request)
            }

            val sensitive = isSensitiveRequest(request.url.encodedPath)
            val requestBody = request.body
            val requestBodyText = when {
                requestBody == null -> "<empty>"
                sensitive -> "<redacted>"
                else -> runCatching {
                    val buffer = Buffer()
                    requestBody.writeTo(buffer)
                    val charset = requestBody.contentType()
                        ?.charset(Charsets.UTF_8)
                        ?: Charsets.UTF_8
                    redactSecrets(buffer.readString(charset))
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
            val responseBodyText = when {
                bodyBytes.isEmpty() -> "<empty>"
                sensitive -> "<redacted>"
                else -> {
                    val charset: Charset = contentType?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                    redactSecrets(String(bodyBytes, charset))
                }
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

        private fun isSensitiveRequest(path: String): Boolean {
            val normalized = path.lowercase(Locale.US)
            return normalized.endsWith("/auth/login") ||
                normalized.contains("/auth/login?") ||
                normalized.endsWith("/auth/refresh")
        }

        private fun redactSecrets(body: String): String {
            return body
                .replace(
                    Regex(""""(CONTRASENA|PASSWORD|TOKEN|ACCESS_TOKEN|REFRESH_TOKEN)"\s*:\s*"[^"]*"""", RegexOption.IGNORE_CASE),
                    """"$1":"***"""",
                )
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
