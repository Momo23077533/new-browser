// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeoutException
import javax.net.ssl.HttpsURLConnection

internal const val PACK_TIMEOUT = 90_000
internal const val PACK_ACCEPT = "application/octet-stream, */*;q=0.8"

internal class PackResponse(
    val status: Int,
    val location: String? = null,
    val body: InputStream? = null,
    private val release: () -> Unit = {},
) : Closeable {
    override fun close() {
        try { body?.close() } finally { release() }
    }
}

internal fun interface PackTransport {
    fun open(url: URL): PackResponse
}

internal object AndroidHttps : PackTransport {
    override fun open(url: URL): PackResponse {
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20_000
            connection.readTimeout = PACK_TIMEOUT
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile) Ribat/0.6.1")
            connection.setRequestProperty("Accept", PACK_ACCEPT)
            connection.setRequestProperty("Accept-Encoding", "identity")
            val code = connection.responseCode
            return PackResponse(code, connection.getHeaderField("Location"),
                if (code == 200) connection.inputStream else connection.errorStream) { connection.disconnect() }
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }
}

internal class PackHttp(val status: Int) : IOException("HTTP $status")
internal class PackIntegrity(val reason: String) : IllegalArgumentException(reason)
internal class PackFailure(val item: String, val stage: String, error: Throwable) :
    IOException("$item:$stage", error) {
    // Never surface exception messages, signed redirect URLs, storage paths or response bodies.
    val detail = "$item:$stage · " + when (error) {
        is PackHttp -> "HTTP ${error.status}"
        is PackIntegrity -> error.reason
        is SocketTimeoutException, is TimeoutException -> "timeout"
        else -> error.javaClass.simpleName.take(45)
    }
}

internal fun <T> packStep(key: String, stage: String, run: () -> T): T = try {
    run()
} catch (failure: PackFailure) {
    throw failure
} catch (cancelled: java.util.concurrent.CancellationException) {
    throw cancelled
} catch (error: Exception) {
    throw PackFailure(key, stage, error)
}

private fun validateTarget(target: URL) {
    val host = target.toURI().host?.lowercase() ?: throw PackIntegrity("host")
    if (target.protocol != "https" || target.port !in listOf(-1, 443) || target.userInfo != null ||
        !(host == "storage.openvinotoolkit.org" || host == "huggingface.co" ||
            host.endsWith(".hf.co") || host.endsWith(".huggingface.co"))) throw PackIntegrity("redirect")
}

internal fun VisionFile.download(file: java.io.File, transport: PackTransport) {
    var target = URL(url)
    repeat(5) {
        packStep(key, "redirect") { validateTarget(target) }
        val response = packStep(key, "connect") { transport.open(target) }
        var completed = false
        packStep(key, "response") {
            response.use {
                when (it.status) {
                    200 -> {
                        install(file, it.body ?: throw IOException("Missing response body"))
                        completed = true
                    }
                    301, 302, 303, 307, 308 -> target = packStep(key, "redirect") {
                        URL(target, it.location ?: throw PackIntegrity("location"))
                    }
                    else -> throw PackHttp(it.status)
                }
            }
        }
        if (completed) return
    }
    throw PackFailure(key, "redirect", PackIntegrity("limit"))
}
