// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import com.ribat.core.VerifiedTime
import com.ribat.core.WebUrls
import com.ribat.core.popupTarget
import org.mozilla.geckoview.WebResponse
import kotlinx.coroutines.delay
import com.ribat.core.ConsensusClock
import com.ribat.core.HttpDates
import com.ribat.core.PolicySnapshot
import com.ribat.core.AddressBar
import com.ribat.core.Decision
import com.ribat.core.FeedSettings
import com.ribat.core.Reason
import org.mozilla.geckoview.AllowOrDeny
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import java.net.URL
import java.time.Instant

class Tab(val profile: Profile) {
    val contextId = profile.id
    var pendingLocation: String? = null
    var blocked by mutableStateOf<Reason?>(null)
    val session = GeckoSession(GeckoSessionSettings.Builder().contextId(contextId).build())
    var address by mutableStateOf("")
    var back by mutableStateOf(false)
    var forward by mutableStateOf(false)
    var ack by mutableLongStateOf(0L)
    val events = mutableStateListOf<String>()

    fun log(value: String) {
        events.add(0, "${SystemClock.elapsedRealtime() / 1000}s  $value")
        if (events.size > 80) events.removeAt(events.lastIndex)
    }
}

class Browser(private val app: Application, private val runtime: GeckoRuntime) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val catalog = Catalog(app)
    val profiles get() = catalog.profiles
    private val clock = ConsensusClock(DeviceClock(app), HttpDates(), listOf(
        URL("https://www.google.com/generate_204"),
        URL("https://www.cloudflare.com/"),
        URL("https://www.mozilla.org/")
    ))
    private val verified = VerifiedTime(clock)
    private var resumed = false
    private var interactive = app.getSystemService(PowerManager::class.java).isInteractive
    private val onStartup = catalog.pending.toSet()
    private var startupPass = false
    private lateinit var rules: RuleAssets
    val feeds get() = focus.policy?.feeds ?: FeedSettings()
    var selected by mutableStateOf(profiles.first())
        private set
    val tabs get() = selected.tabs
    val ready get() = shield.ready && !focus.failed
    var cleanup by mutableStateOf("")
        private set
    val active get() = tabs.lastOrNull()
    val shield = Shield(runtime) { text -> active?.log(text) }
    val focus = FocusController(app, scope, verified::now) { next ->
        shield.restrict(next.focus, verified.now())
        shield.advance(next)
    }
    val persistence get() = focus.status
    val busy get() = focus.busy
    var syncing by mutableStateOf(false)
        private set
    var sampleStatus by mutableStateOf("Not sampled")
        private set

    init {
        val screenEvents = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                lifecycle(intent.action?.substringAfterLast('.') ?: return)
            }
        }, screenEvents, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            try {
                rules = withContext(Dispatchers.IO) {
                    fun asset(name: String) = app.assets.open("policy/$name").bufferedReader().use { it.readLines() }
                    RuleAssets(asset("ribat_base_blocklist.txt"), asset("terms.txt"))
                }
                val initial = focus.initialize()
                shield.restrict(initial.focus, null)
                shield.install(initial, rules, ::onReady)
            } catch (error: Exception) {
                focus.fail(error)
                return@launch
            }
            var retry = 0L
            while (!focus.failed) {
                track()
                val changed = shield.restrict(focus.live, focus.now)
                if (changed && ready) recheck()
                if (SystemClock.elapsedRealtime() >= retry) {
                    refreshTime()
                    retry = SystemClock.elapsedRealtime() + if (focus.now == null) 60_000 else 3_600_000
                }
                delay(500)
            }
            profiles.flatMap { it.tabs }.forEach { it.session.stop() }
        }
    }

    fun updatePolicy(settings: FeedSettings = feeds) {
        if (ready) focus.feeds(settings)
    }

    fun foreground(value: Boolean) {
        resumed = value
        interactive = app.getSystemService(PowerManager::class.java).isInteractive
        track(true)
        if (value && ready) recheck()
    }

    private fun track(checkpoint: Boolean = false) {
        val url = active?.takeIf { resumed && interactive && ready && it.blocked == null }?.address
        focus.track(url?.takeIf { it.isNotEmpty() }, checkpoint)
    }

    fun clockDisplay() = verified.now()?.let { Instant.ofEpochMilli(it).toString() } ?: "Unverified"

    fun refreshTime() {
        if (syncing) return
        syncing = true
        scope.launch {
            try {
                val old = verified.anchor
                val fresh = withContext(Dispatchers.IO) { clock.synchronize(old) }
                val accepted = fresh != null && verified.accept(fresh, focus.live.verifiedFloor)
                sampleStatus = if (accepted) "Consensus" else "No quorum"
                if (accepted) track(true)
            } catch (_: Exception) {
                sampleStatus = "Sample failed"
            } finally {
                syncing = false
            }
        }
    }

    private fun onReady() {
        if (!startupPass) {
            startupPass = true
            onStartup.forEach { purge(it, confirmation = true) }
        }
        if (tabs.isEmpty()) newTab()
        track()
        recheck()
    }

    private fun recheck() {
        for (profile in profiles) for (tab in profile.tabs) {
            val url = tab.pendingLocation ?: tab.address
            if (url.isNotEmpty()) verifyLocation(tab, url, record = tab.pendingLocation != null)
        }
    }

    fun switch(profile: Profile) {
        if (!ready || profile !in profiles) return
        selected = profile
        if (tabs.isEmpty()) newTab()
        track(true)
    }

    fun nameProfile(name: String, create: Boolean) {
        val title = name.trim()
        if (!ready || title.length !in 1..40 || profiles.any { it.title.equals(title, true) }) return
        if (create) switch(catalog.create(title)) else catalog.rename(selected, title)
    }

    fun newTab() {
        if (!ready) return
        val tab = create(selected)
        tabs.add(tab)
        tab.session.open(runtime)
        tab.session.loadUri("about:blank")
        track(true)
    }

    fun selectTab(tab: Tab) {
        if (ready && tabs.remove(tab)) {
            tabs.add(tab)
            track(true)
        }
    }

    private fun decision(tab: Tab, url: String, document: Boolean = true): Decision {
        val current = focus.policy
        if (!ready || current == null || tab !in tab.profile.tabs) return Decision.Block(Reason.WAITING)
        if (shield.internal(url)) return Decision.Allow
        val result = rules.engine.decide(url, current, document)
        if (result is Decision.Block) return result
        val site = WebUrls.parse(url) ?: return Decision.Block(Reason.INVALID)
        return focus.live.reason(site, focus.time())?.let { Decision.Block(it) } ?: result
    }

    private fun load(tab: Tab, url: String) {
        if (!ready || tab !in tab.profile.tabs) return
        val result = decision(tab, url)
        if (result is Decision.Block) {
            tab.blocked = result.reason
            track(true)
            return
        }
        tab.blocked = null
        tab.session.loadUri(if (result is Decision.Redirect) result.target else url)
    }

    // A history update can already have committed by the time we learn of it.
    // Replace that entry so Back cannot repeatedly land on the rejected route.
    private fun replaceLocation(tab: Tab, url: String) {
        tab.session.load(GeckoSession.Loader().uri(url).flags(GeckoSession.LOAD_FLAGS_REPLACE_HISTORY))
    }

    private fun verifyLocation(tab: Tab, url: String, record: Boolean = true) {
        if (tab !in tab.profile.tabs) return
        if (!ready) {
            tab.pendingLocation = url
            return
        }
        tab.pendingLocation = null
        when (val result = decision(tab, url)) {
            is Decision.Block -> {
                tab.session.stop()
                tab.blocked = null
                tab.address = ""
                replaceLocation(tab, shield.blockedPage(result.reason))
            }
            is Decision.Redirect -> replaceLocation(tab, result.target)
            Decision.Allow -> {
                tab.address = if (shield.internal(url)) "" else url
                if (record && tab.address.isNotEmpty()) catalog.visit(tab.profile, url)
            }
        }
        if (tab === active) track()
    }

    private fun create(profile: Profile): Tab {
        val tab = Tab(profile)
        shield.attach(tab)
        tab.session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                // There is no external download handler. Never forward streams or intents.
                tab.blocked = Reason.EXTERNAL
                track(true)
                scope.launch(Dispatchers.IO) { runCatching { response.body?.close() } }
            }
        }
        tab.session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny> {
                when (val result = decision(tab, request.uri)) {
                    Decision.Allow -> return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                    is Decision.Block -> if (ready) {
                        tab.blocked = result.reason
                        track(true)
                    }
                    is Decision.Redirect -> if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) {
                        openRedirect(profile, result.target)
                    } else load(tab, result.target)
                }
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }

            override fun onSubframeLoadRequest(
                session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny> {
                val url = request.uri
                val local = url.startsWith("blob:") || url.startsWith("data:") || url == "about:srcdoc"
                val allowed = ready && tab in profile.tabs && (local || decision(tab, url, document = false) !is Decision.Block)
                return GeckoResult.fromValue(if (allowed) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }

            override fun onLocationChange(
                session: GeckoSession, url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (!url.isNullOrEmpty()) verifyLocation(tab, url)
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                val result = decision(tab, uri)
                val target = result.popupTarget(uri) ?: return null
                if (result is Decision.Redirect) {
                    // The opener would otherwise load the original URI into the returned session.
                    openRedirect(profile, target)
                    return null
                }
                val child = create(profile)
                profile.tabs.add(child)
                track(true)
                return GeckoResult.fromValue(child.session)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.back = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.forward = canGoForward }
        }
        return tab
    }

    private fun openRedirect(profile: Profile, target: String) {
        val child = create(profile)
        profile.tabs.add(child)
        child.session.open(runtime)
        load(child, target)
        track(true)
    }

    private fun close(tab: Tab) {
        shield.detach(tab)
        tab.session.navigationDelegate = null
        tab.session.contentDelegate = null
        tab.session.close()
    }

    fun closeTab(tab: Tab) {
        if (!ready || !tabs.remove(tab)) return
        close(tab)
        if (tabs.isEmpty()) newTab()
        track(true)
    }

    private fun purge(id: String, confirmation: Boolean = false) {
        // GeckoView dispatches this asynchronously and exposes no completion callback.
        try {
            runtime.storageController.clearDataForSessionContext(id)
            if (confirmation) catalog.cleared(id)
            if (catalog.pending.isEmpty()) cleanup = ""
        } catch (_: RuntimeException) {
            cleanup = "Site data cleanup pending. Ribat will retry at next startup."
        }
    }

    fun removeProfile(delete: Boolean) {
        if (!ready || (delete && profiles.size == 1)) return
        val old = selected
        val index = profiles.indexOf(old)
        tabs.toList().forEach(::close)
        tabs.clear()
        catalog.retire(old, replace = !delete)
        purge(old.id)
        switch(if (delete) profiles.first() else profiles[index])
    }

    fun navigate(input: String) {
        if (input.isBlank() || !ready) return
        active?.let { load(it, AddressBar.resolve(input)) }
    }

    fun fixture() {
        val url = shield.fixture ?: return
        active?.let { load(it, url) }
    }

    fun bookmark(url: String) {
        if (ready && url.isNotEmpty()) catalog.bookmark(selected, url)
    }

    fun back() {
        val tab = active ?: return
        if (!ready) return
        if (tab.blocked != null) tab.blocked = null else if (tab.back) tab.session.goBack()
        track()
    }

    fun forward() {
        if (ready) active?.takeIf { it.forward && it.blocked == null }?.session?.goForward()
    }

    fun reload() {
        if (ready) active?.takeIf { it.blocked == null }?.session?.reload()
    }

    fun lifecycle(label: String) {
        if (label == "SCREEN_OFF" || label == "SCREEN_ON" || label == "USER_PRESENT") {
            interactive = label != "SCREEN_OFF" && !app.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
            track(true)
        }
        if (shield.diagnostics) {
            val power = app.getSystemService(PowerManager::class.java)
            active?.log("$label interactive=${power.isInteractive}")
        }
    }
}
