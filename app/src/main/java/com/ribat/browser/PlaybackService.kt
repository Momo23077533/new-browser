// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession as Player

/** One system transport follows the most recently playing eligible tab. */
class PlaybackOwner(private val app: Application, private val foreground: () -> Boolean) {
    private var current: Tab? = null
    var player: Player? = null
        private set
    var playing = false
        private set
    var title = ""
        private set
    var service: PlaybackService? = null

    fun detach(tab: Tab) {
        if (tab !== current) return
        current = null
        player = null
        playing = false
        service?.stopSelf()
    }

    fun delegate(tab: Tab) = object : Player.Delegate {
        private var label = ""
        override fun onMetadata(session: GeckoSession, mediaSession: Player, metadata: Player.Metadata) {
            label = if (tab.privateMode) "" else metadata.title.orEmpty().take(120)
            if (current === tab) {
                title = label
                service?.refresh()
            }
        }
        override fun onPlay(session: GeckoSession, mediaSession: Player) {
            if (tab !in tab.profile.tabs || tab.blocked != null) {
                mediaSession.pause()
                return
            }
            if (service == null && !foreground()) {
                mediaSession.pause()
                return
            }
            if (player !== mediaSession) player?.pause()
            player = mediaSession
            current = tab
            playing = true
            title = label
            val running = service
            if (running != null) running.refresh() else try {
                app.startForegroundService(Intent(app, PlaybackService::class.java))
            } catch (_: RuntimeException) {
                detach(tab)
                mediaSession.pause()
            }
        }
        override fun onPause(session: GeckoSession, mediaSession: Player) {
            if (current !== tab) return
            playing = false
            service?.refresh()
        }
        override fun onStop(session: GeckoSession, mediaSession: Player) = detach(tab)
        override fun onDeactivated(session: GeckoSession, mediaSession: Player) = detach(tab)
    }
}

class PlaybackService : Service() {
    private val owner get() = (application as RibatApp).browser.playback
    private val channel = "ribat.playback"
    private lateinit var transport: MediaSession
    private val handler = Handler(Looper.getMainLooper())
    private val finish = Runnable { if (!owner.playing) stopSelf() }
    private val manager by lazy { getSystemService(AudioManager::class.java) }
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener { if (it < 0) owner.player?.pause() }
        .build()
    private var focused = false

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, getString(R.string.playback), NotificationManager.IMPORTANCE_LOW))
        transport = MediaSession(this, "Ribat").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPause() { owner.player?.pause() }
                override fun onPlay() { owner.player?.play() }
                override fun onStop() { owner.player?.stop(); stopSelf() }
            })
            isActive = true
        }
        owner.service = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refresh()
        if (owner.player == null) stopSelf()
        return START_NOT_STICKY
    }

    fun refresh() {
        handler.removeCallbacks(finish)
        val playing = owner.playing
        val title = owner.title.ifBlank { getString(R.string.app_name) }
        transport.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
        transport.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) 1f else 0f).build())
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ribat)
            .setContentTitle(title).setContentIntent(open).setOnlyAlertOnce(true)
            .setStyle(Notification.MediaStyle().setMediaSession(transport.sessionToken))
            .setOngoing(playing).setVisibility(Notification.VISIBILITY_PRIVATE).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(51, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(51, notification)
        if (playing && !focused) {
            focused = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!focused) owner.player?.pause()
        } else if (!playing) {
            abandon()
            handler.postDelayed(finish, 30000)
        }
    }

    private fun abandon() {
        if (focused) manager.abandonAudioFocusRequest(request)
        focused = false
    }

    override fun onDestroy() {
        handler.removeCallbacks(finish)
        owner.service = null
        if (owner.playing) owner.player?.pause()
        transport.release()
        abandon()
        super.onDestroy()
    }
}
