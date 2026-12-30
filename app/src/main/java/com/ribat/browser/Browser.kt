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
import com.ribat.core.ClockAnchor
import com.ribat.core.ConsensusClock
import com.ribat.core.HttpDates
import com.ribat.core.PolicySnapshot
import com.ribat.core.WebUrls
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
import java.util.UUID

enum class Profile(val title: String) { DEFAULT("Default"), A("Profile A"), B("Profile B") }

class Tab(val profile: Profile, val contextId: String) {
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
    private val store = SecureState(app)
    private val identities = app.getSharedPreferences("ribat.profiles", Context.MODE_PRIVATE)
    private val clock = ConsensusClock(DeviceClock(app), HttpDates(), listOf(
        URL("https://www.google.com/generate_204"),
        URL("https://www.cloudflare.com/"),
        URL("https://www.mozilla.org/")
    ))
    private var anchor by mutableStateOf<ClockAnchor?>(null)
    private var policy: PolicySnapshot? = null
    private val stacks = Profile.entries.associateWith { mutableStateListOf<Tab>() }
    var selected by mutableStateOf(Profile.DEFAULT)
        private set
    val tabs get() = stacks.getValue(selected)
    val active get() = tabs.lastOrNull()
    val shield = Shield(runtime) { text -> active?.log(text) }
    var persistence by mutableStateOf("Opening secure state")
        private set
    var busy by mutableStateOf(false)
        private set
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
        updatePolicy()
        refreshTime()
    }

    fun updatePolicy() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val previous = policy
                val snapshot = withContext(Dispatchers.IO) {
                    if (previous == null) {
                        store.read() ?: PolicySnapshot.restore(1, 1).also(store::save)
                    } else previous.next().also(store::save)
                }
                policy = snapshot
                persistence = "State verified · schema ${snapshot.schemaVersion}"
                if (previous == null) shield.install(snapshot.revision) { switch(Profile.DEFAULT) }
                else shield.advance(snapshot.revision)
            } catch (error: Exception) {
                persistence = "State unavailable · ${error.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun clockDisplay(): String = anchor?.let {
        clock.now(it)?.let { date -> Instant.ofEpochMilli(date).toString() } ?: "Anchor invalid"
    } ?: "Unverified"

    fun refreshTime() {
        if (syncing) return
        syncing = true
        scope.launch {
            try {
                val old = anchor
                val fresh = withContext(Dispatchers.IO) { clock.synchronize(old) }
                if (fresh != null) anchor = fresh
                sampleStatus = if (fresh != null) "Consensus" else "No quorum"
            } catch (_: Exception) {
                sampleStatus = "Sample failed"
            } finally {
                syncing = false
            }
        }
    }

    private fun identity(profile: Profile): String =
        identities.getString(profile.name, null) ?: rotate(profile)

    private fun rotate(profile: Profile): String {
        val id = UUID.randomUUID().toString()
        check(identities.edit().putString(profile.name, id).commit())
        return id
    }

    fun switch(profile: Profile) {
        selected = profile
        if (tabs.isEmpty()) newTab()
    }

    fun newTab() {
        val tab = create(selected)
        tab.session.open(runtime)
        tabs.add(tab)
        tab.session.loadUri(shield.fixture)
    }

    private fun create(profile: Profile): Tab {
        val tab = Tab(profile, identity(profile))
        shield.attach(tab)
        tab.session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession, url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                tab.address = if (url == shield.fixture) "" else url.orEmpty()
            }
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                val stack = stacks.getValue(profile)
                if (tab !in stack || uri.startsWith("moz-extension:")) return null
                val child = create(profile)
                stack.add(child)
                return GeckoResult.fromValue(child.session)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.back = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.forward = canGoForward }
        }
        return tab
    }

    private fun close(tab: Tab) {
        shield.detach(tab)
        tab.session.navigationDelegate = null
        tab.session.close()
    }

    fun closeTab() {
        if (tabs.size > 1) close(tabs.removeAt(tabs.lastIndex))
    }

    fun clearProfile() {
        val old = identity(selected)
        tabs.toList().forEach(::close)
        tabs.clear()
        runtime.storageController.clearDataForSessionContext(old)
        rotate(selected)
        newTab()
    }

    fun navigate(input: String): Boolean {
        val raw = input.trim()
        val url = if ("://" in raw) raw else "https://$raw"
        if (WebUrls.parse(url) == null) return false
        active?.session?.loadUri(url) ?: return false
        return true
    }

    fun lifecycle(label: String) {
        if (shield.diagnostics) {
            val power = app.getSystemService(PowerManager::class.java)
            active?.log("$label interactive=${power.isInteractive}")
        }
    }
}
