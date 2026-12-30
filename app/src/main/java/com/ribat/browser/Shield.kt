// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension

class Shield(private val runtime: GeckoRuntime, private val event: (String) -> Unit) {
    private val nativeApp = "ribat_shield"
    private val extensionId = "shield@ribat.browser"
    private lateinit var extension: WebExtension
    private var worker: WebExtension.Port? = null
    private val documents = mutableMapOf<Tab, WebExtension.Port>()
    var revision by mutableLongStateOf(0L)
        private set
    var backgroundAck by mutableLongStateOf(0L)
        private set
    var diagnostics by mutableStateOf(false)
        private set
    var experiment by mutableStateOf(false)
        private set
    var status by mutableStateOf("Starting")
        private set
    val fixture get() = extension.metaData.baseUrl + "fixture.html"

    fun install(initial: Long, ready: () -> Unit) {
        revision = initial
        runtime.webExtensionController.ensureBuiltIn(
            "resource://android/assets/extensions/ribat_shield/", extensionId
        ).accept({ installed ->
            extension = requireNotNull(installed)
            extension.setMessageDelegate(Bridge(null), nativeApp)
            status = "Installed"
            ready()
        }, { error -> status = "Install failed: " + error?.javaClass?.simpleName })
    }

    fun attach(tab: Tab) {
        tab.session.webExtensionController.setMessageDelegate(extension, Bridge(tab), nativeApp)
    }

    fun detach(tab: Tab) {
        documents.remove(tab)?.disconnect()
        tab.session.webExtensionController.setMessageDelegate(extension, null, nativeApp)
    }

    fun configure(probe: Boolean, headers: Boolean) {
        diagnostics = probe
        experiment = probe && headers
        broadcast()
    }

    fun advance(next: Long) {
        require(next > revision)
        revision = next
        broadcast()
    }

    private fun broadcast() {
        backgroundAck = 0
        worker?.let(::send)
        documents.toMap().forEach { (tab, port) ->
            tab.ack = 0
            send(port)
        }
    }

    private fun send(port: WebExtension.Port) {
        port.postMessage(JSONObject().put("ruleRevision", revision)
            .put("diagnostics", diagnostics).put("experiment", experiment))
    }

    private inner class Bridge(private val tab: Tab?) :
        WebExtension.MessageDelegate, WebExtension.PortDelegate {
        override fun onConnect(port: WebExtension.Port) {
            val sender = port.sender
            if (sender.webExtension.id != extensionId || sender.session !== tab?.session ||
                (tab != null && (!sender.isTopLevel || !tab.session.isOpen)) ||
                (tab == null && sender.environmentType != WebExtension.MessageSender.ENV_TYPE_EXTENSION)
            ) {
                port.disconnect()
                return
            }
            if (tab == null) {
                val old = worker
                worker = port
                old?.disconnect()
            } else {
                documents.put(tab, port)?.disconnect()
                tab.ack = 0
            }
            port.setDelegate(this)
            send(port)
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (tab == null && worker === port) {
                worker = null
                backgroundAck = 0
            } else if (tab != null && documents[tab] === port) {
                documents.remove(tab)
                tab.ack = 0
            }
        }

        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            if ((if (tab == null) worker else documents[tab]) !== port) return
            val payload = message as? JSONObject ?: return
            if (payload.optLong("ruleRevision") != revision) return
            when (payload.optString("type")) {
                "ack" -> if (tab == null) backgroundAck = revision else tab.ack = revision
                "metric" -> if (diagnostics) {
                    val text = payload.optString("value").take(140).filter { !it.isISOControl() }
                    if (tab == null) event(text) else tab.log(text)
                }
            }
        }
    }
}
