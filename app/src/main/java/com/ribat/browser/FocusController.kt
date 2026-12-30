// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ribat.core.Edition
import com.ribat.core.FeedSettings
import com.ribat.core.FocusRule
import com.ribat.core.FocusState
import com.ribat.core.PolicySnapshot
import com.ribat.core.PortableBackup
import com.ribat.core.UsageLedger
import com.ribat.core.WebUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Mutations and the single foreground cursor are confined to the main thread.
 * The writer commits immutable generations in order, even during rapid tab changes. */
class FocusController private constructor(
    private val app: Application,
    private val scope: CoroutineScope,
    private val trusted: () -> Long?,
    private val publish: (PolicySnapshot) -> Unit,
) {
    companion object {
        private var owner: FocusController? = null

        @Synchronized
        fun acquire(app: Application, scope: CoroutineScope, trusted: () -> Long?,
                    publish: (PolicySnapshot) -> Unit): FocusController {
            check(owner == null) { "Focus already has a process owner" }
            return FocusController(app, scope, trusted, publish).also { owner = it }
        }
    }

    private val store = SecureState(app)
    private val backup = PortableBackup(Edition(app.packageName))
    private val ledger = UsageLedger()
    private val queue = Channel<PolicySnapshot>(Channel.UNLIMITED)
    private var lastWrite = 0L
    private var address: String? = null
    var policy by mutableStateOf<PolicySnapshot?>(null)
        private set
    var live by mutableStateOf(FocusState())
        private set
    var now by mutableStateOf<Long?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(true)
        private set
    var transferring by mutableStateOf(false)
        private set
    var status by mutableStateOf(app.getString(R.string.loading))
        private set
    var message by mutableStateOf("")
        private set

    init {
        scope.launch {
            for (snapshot in queue) {
                try {
                    withContext(Dispatchers.IO) { store.save(snapshot) }
                    if (policy === snapshot) saved()
                } catch (error: Exception) {
                    fail(error)
                    break
                }
            }
        }
    }

    private fun saved() {
        busy = false
        status = app.getString(R.string.verified_state, policy?.generation ?: 0L)
    }

    fun fail(error: Exception) {
        failed = true
        status = app.getString(R.string.state_failed) + " · " + error.javaClass.simpleName
    }

    suspend fun initialize(): PolicySnapshot {
        val initial = withContext(Dispatchers.IO) {
            val previous = store.read()
            when {
                previous == null -> PolicySnapshot.restore(1, 4).also(store::save)
                previous.schemaVersion < 4 -> previous.next().also(store::save)
                else -> previous
            }
        }
        policy = initial
        live = initial.focus
        saved()
        return initial
    }

    fun time() = live.checkedTime(trusted())

    private fun commit(next: PolicySnapshot) {
        check(!failed)
        val changed = policy?.revision != next.revision
        policy = next
        live = next.focus
        busy = true
        status = app.getString(R.string.saving, next.generation)
        lastWrite = SystemClock.uptimeMillis()
        check(queue.trySend(next).isSuccess)
        if (changed) publish(next)
    }

    fun track(url: String?, checkpoint: Boolean = false) {
        val current = policy ?: return
        if (failed) return
        val ticks = SystemClock.uptimeMillis()
        now = time()
        val changed = address != url
        address = url
        live = ledger.transition(live, ticks, now, url?.let(WebUrls::parse))
        val expiry = live.locked && (now ?: 0L) >= live.untilUtcMs
        if (expiry || (live !== current.focus && (changed || checkpoint || ticks - lastWrite >= 15_000L))) {
            commit(current.checkpoint(live, now))
        }
    }

    /** Settlement and validation use the latest local state, including while a SAF picker was open. */
    private fun change(transform: (PolicySnapshot) -> PolicySnapshot) {
        if (failed || policy == null) return
        track(address, true)
        try {
            val next = transform(requireNotNull(policy))
            commit(next)
            message = app.getString(R.string.updated)
        } catch (_: IllegalArgumentException) {
            message = app.getString(R.string.rejected)
        }
    }

    fun vision(mode: com.ribat.core.VisionMode) = change { it.next(vision = mode) }

    fun voice(enabled: Boolean, stereo: Boolean) = change {
        it.next(voice = com.ribat.core.VoiceSettings(enabled, stereo))
    }

    fun feeds(flags: FeedSettings) = change { it.next(feeds = flags) }
    fun put(rule: FocusRule) = change { it.next(focus = it.focus.put(rule)) }
    fun remove(rule: FocusRule) = change { it.next(focus = it.focus.edit(it.focus.rules - rule)) }
    fun lock(until: Long) = change {
        val utc = requireNotNull(time())
        require(until > maxOf(utc, it.focus.untilUtcMs))
        it.next(focus = it.focus.edit(it.focus.rules, until).verified(utc))
    }

    fun transfer(uri: Uri, importing: Boolean, password: CharArray) {
        if (transferring || failed || policy == null) {
            password.fill('\u0000')
            return
        }
        transferring = true
        message = app.getString(R.string.processing)
        scope.launch {
            try {
                track(address, true)
                if (importing) {
                    val imported = withContext(Dispatchers.IO) {
                        val data = ByteArrayOutputStream()
                        requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                            val chunk = ByteArray(8192)
                            while (true) {
                                val count = input.read(chunk)
                                if (count < 0) break
                                require(data.size() + count <= PortableBackup.MAX_BYTES)
                                data.write(chunk, 0, count)
                            }
                        }
                        backup.open(data.toByteArray(), password)
                    }
                    change { it.importBackup(imported) }
                } else {
                    val snapshot = requireNotNull(policy)
                    withContext(Dispatchers.IO) {
                        val bytes = backup.export(snapshot, password)
                        requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    }
                    message = app.getString(R.string.exported)
                }
            } catch (_: Exception) {
                message = app.getString(R.string.backup_error)
            } finally {
                password.fill('\u0000')
                transferring = false
            }
        }
    }
}
