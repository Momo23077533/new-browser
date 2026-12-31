// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import java.net.URL
import java.util.concurrent.TimeoutException
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest

/** Only called from the IO dispatcher. Each redirect is validated before a separate fetch. */
internal class GeckoPackTransport(runtime: GeckoRuntime) : PackTransport {
    private val executor = GeckoWebExecutor(runtime)

    // GeckoView 162 exports the native fetch bitmask as IntDef without flag=true.
    // Keep all three protections together, including manual redirect validation.
    @android.annotation.SuppressLint("WrongConstant")
    override fun open(url: URL): PackResponse {
        val request = WebRequest.Builder(url.toExternalForm())
            .method("GET").cacheMode(WebRequest.CACHE_MODE_NO_STORE)
            .header("Accept", PACK_ACCEPT).build()
        val result = executor.fetch(request, GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or
            GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS or GeckoWebExecutor.FETCH_FLAGS_PRIVATE)
        val response = try {
            result.poll(PACK_TIMEOUT.toLong()) ?: throw TimeoutException()
        } catch (timeout: TimeoutException) {
            result.cancel()
            throw timeout
        }
        try {
            if (response.redirected) throw PackIntegrity("redirect")
            response.setReadTimeoutMillis(PACK_TIMEOUT.toLong())
            return PackResponse(response.statusCode,
                response.headers.entries.firstOrNull { it.key.equals("location", true) }?.value, response.body)
        } catch (error: Exception) {
            response.body?.close()
            throw error
        }
    }
}
