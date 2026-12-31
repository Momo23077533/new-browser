// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import com.ribat.core.ContentPolicy
import com.ribat.core.FocusState
import com.ribat.core.FocusRule
import com.ribat.core.PolicySnapshot
import com.ribat.core.Reason
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension

class RuleAssets(val lines: List<String>, val terms: List<String>) {
    init { require(lines.size == 705 && terms.isNotEmpty()) }
    val engine = ContentPolicy(lines, terms)
}

class Shield(private val runtime: GeckoRuntime, app: android.app.Application,
             scope: kotlinx.coroutines.CoroutineScope, private val event: (String) -> Unit) {
    private val nativeApp = "ribat_shield"
    private val extensionId = "shield@ribat.browser"
    private var extension: WebExtension? = null
    private lateinit var rules: RuleAssets
    private lateinit var snapshot: PolicySnapshot
    private var onSynchronized: () -> Unit = {}
    private var worker: WebExtension.Port? = null
    private val documents = mutableMapOf<Tab, WebExtension.Port>()
    var pack by mutableStateOf("checking")
        private set

    internal val visual = VisualShield(app, runtime, scope) { worker?.let(::send) }

    fun download() {
        if (!ready || pack !in listOf("missing", "invalid")) return
        worker?.let { send(it, download = true) }
    }

    var revision by mutableLongStateOf(0L)
        private set
    var backgroundAck by mutableLongStateOf(0L)
        private set
    var diagnostics by mutableStateOf(false)
        private set
    var experiment by mutableStateOf(false)
        private set
    var privateReady by mutableStateOf(false)
        private set
    var status by mutableStateOf("Starting")
        private set
    val ready get() = extension != null && worker != null && revision > 0 && backgroundAck == revision
    val fixture get() = extension?.metaData?.baseUrl?.plus("fixture.html")
    fun blockedPage(reason: Reason): String {
        check(ready)
        return requireNotNull(extension).metaData.baseUrl + "blocked.html#" + reason.name
    }

    fun internal(url: String): Boolean {
        val base = extension?.metaData?.baseUrl ?: return false
        return url == "about:blank" || url == fixture || url.substringBefore('#') == base + "blocked.html"
    }

    fun install(initial: PolicySnapshot, assets: RuleAssets, onReady: () -> Unit) {
        rules = assets
        snapshot = initial
        revision = initial.revision
        onSynchronized = onReady
        runtime.webExtensionController.ensureBuiltIn(
            "resource://android/assets/extensions/ribat_shield/", extensionId
        ).accept({ installed ->
            fun attachWorker(addon: WebExtension, privateEnabled: Boolean) {
                extension = addon
                privateReady = privateEnabled
                addon.setMessageDelegate(Bridge(null), nativeApp)
                status = "Waiting for Shield"
            }
            val addon = requireNotNull(installed)
            if (addon.metaData.allowedInPrivateBrowsing) attachWorker(addon, true)
            else runtime.webExtensionController.setAllowedInPrivateBrowsing(addon, true).accept(
                { updated -> attachWorker(updated ?: addon, updated?.metaData?.allowedInPrivateBrowsing == true) },
                { attachWorker(addon, false) }
            )
        }, { error -> status = "Install failed: " + error?.javaClass?.simpleName })
    }

    fun attach(tab: Tab) {
        tab.session.webExtensionController.setMessageDelegate(requireNotNull(extension), Bridge(tab), nativeApp)
    }

    fun detach(tab: Tab) {
        documents.remove(tab)?.disconnect()
        tab.session.webExtensionController.setMessageDelegate(requireNotNull(extension), null, nativeApp)
    }

    fun configure(probe: Boolean, headers: Boolean) {
        diagnostics = probe
        experiment = probe && headers
        broadcast()
    }

    fun advance(next: PolicySnapshot) {
        require(next.revision > revision)
        if (next.voice.enabled) {
            diagnostics = false
            experiment = false
        }
        if (next.vision != snapshot.vision) visual.switchMode(next.vision)
        snapshot = next
        revision = next.revision
        broadcast()
    }

    private var restrictions = emptyMap<FocusRule, Reason>()

    fun restrict(state: FocusState, utc: Long?): Boolean {
        val next = state.rules.mapNotNull { rule -> state.reason(rule, utc)?.let { rule to it } }.toMap()
        if (restrictions == next) return false
        restrictions = next
        worker?.let(::send)
        return true
    }

    private fun broadcast() {
        backgroundAck = 0
        worker?.let(::send)
        documents.toMap().forEach { (tab, port) ->
            tab.ack = 0
            send(port)
        }
    }

    private fun send(port: WebExtension.Port, download: Boolean = false) {
        val flags = snapshot.feeds
        val state = JSONObject().put("ruleRevision", revision)
            .put("feeds", JSONObject().put("shorts", flags.shorts)
                .put("reels", flags.reels).put("tiktok", flags.tiktok))
            .put("vision", JSONObject().put("mode", snapshot.vision.code)
                .put("locked", snapshot.focus.locked).put("pack", visual.state))
            .put("voice", JSONObject().put("enabled", snapshot.voice.enabled)
                .put("stereo", snapshot.voice.stereo).put("download", download))
            .put("diagnostics", diagnostics && !snapshot.voice.enabled).put("experiment", experiment)
        if (port === worker) {
            val blocked = JSONArray()
            for ((rule, reason) in restrictions) {
                val hosts = rule.category?.hosts ?: listOf(rule.target.substringBefore('/'))
                blocked.put(JSONObject().put("hosts", JSONArray(hosts))
                    .put("path", "/" + rule.target.substringAfter('/', "")).put("reason", reason.name))
            }
            state.put("focus", blocked)
            state.put("base", JSONArray(rules.lines)).put("terms", JSONArray(rules.terms))
        }
        port.postMessage(state)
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
                backgroundAck = 0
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
                status = "Reconnecting"
                backgroundAck = 0
            } else if (tab != null && documents[tab] === port) {
                documents.remove(tab)
                tab.voiceState = "failed"
                tab.ack = 0
            }
        }

        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            if ((if (tab == null) worker else documents[tab]) !== port) return
            val payload = message as? JSONObject ?: return
            if (payload.optLong("ruleRevision") != revision) return
            when (payload.optString("type")) {
                "ack" -> if (tab == null) {
                    val first = !ready
                    backgroundAck = revision
                    status = "Active"
                    if (first) onSynchronized()
                } else tab.ack = revision
                "visualState" -> if (tab != null) tab.visualState = payload.optString("value")
                "scan" -> if (tab == null) {
                    val request = payload.optJSONObject("value") ?: return
                    val id = request.optLong("id")
                    val expected = revision
                    visual.scan(snapshot.vision, request.optString("jpeg")) { safe ->
                        if (worker === port && revision == expected) {
                            runCatching {
                                port.postMessage(JSONObject().put("scan", id).put("safe", safe)
                                    .put("ruleRevision", expected))
                            }
                        }
                    }
                }
                "pack" -> if (tab == null) pack = payload.optString("value")
                "voice" -> if (tab != null) tab.voiceState = payload.optString("value")
                "metric" -> if (diagnostics) {
                    val text = payload.optString("value").take(140).filter { !it.isISOControl() }
                    if (tab == null) event(text) else tab.log(text)
                }
            }
        }
    }
}
