package com.example.peachbrowser.service

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import com.example.peachbrowser.webview.AndroidTabWebViewPool
import com.example.peachbrowser.webview.AppBackgroundTracker
import java.util.concurrent.Executor

/**
 * WebView owns audio focus. A second request from Peach would interrupt Chromium.
 * Observe anonymized active playback and call mode only while the media service runs.
 */
internal class PlaybackInterruptions(
    private val audio: AudioManager,
    private val handler: Handler,
    private val executor: Executor,
    private val owner: () -> String?,
    private val playing: () -> Boolean
) : AudioManager.AudioPlaybackCallback() {
    private val gate = InterruptionGate()
    private var generation = 0
    private var previous = emptyList<AudioPlaybackConfiguration>()
    private var unregisterMode: (() -> Unit)? = null
    private var closed = false
    val awaitingResume: Boolean get() = gate.tab != null

    fun start() {
        previous = mediaPlayers(audio.activePlaybackConfigurations)
        audio.registerAudioPlaybackCallback(this, handler)
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnModeChangedListener { checkPlayback(audio.activePlaybackConfigurations) }
            audio.addOnModeChangedListener(executor, listener)
            unregisterMode = { audio.removeOnModeChangedListener(listener) }
        }
    }

    private fun mediaPlayers(configs: List<AudioPlaybackConfiguration>) = configs.filter {
        when (it.audioAttributes.usage) {
            AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_UNKNOWN -> true
            else -> false
        }
    }

    private fun inCall(configs: List<AudioPlaybackConfiguration>): Boolean {
        // Ringing, call screening, VoIP, call redirection and assistant conversations
        // all take priority. Wait for normal routing before resuming the player.
        if (audio.mode != AudioManager.MODE_NORMAL) return true
        return configs.any {
            it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION ||
                it.audioAttributes.usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
        }
    }

    override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
        checkPlayback(configs)
    }

    private fun checkPlayback(configs: List<AudioPlaybackConfiguration>) {
        if (closed) return
        val active = mediaPlayers(configs)
        val hasNewPlayer = active.any { it !in previous }
        previous = active
        val call = inCall(configs)
        if (gate.tab != null && owner() != gate.tab) cancel()
        val action = gate.observe(owner(), playing(), AppBackgroundTracker.isBackgrounded, call, hasNewPlayer, active.size)
        val tab = gate.tab ?: return
        if (action != null) {
            val request = ++generation
            AndroidTabWebViewPool.mediaControl(tab, action) { accepted ->
                if (!accepted && generation == request) gate.finish(null, false)
            }
        }
        handler.removeCallbacks(settle)
        if (!call && active.isEmpty()) {
            handler.postDelayed(settle, 850)
        } else if (Build.VERSION.SDK_INT < 31 && call) {
            // Android 11 has no mode callback. Only poll during a detected call.
            handler.postDelayed(settle, 1000)
        }
    }

    private val settle = Runnable {
        val tab = gate.tab ?: return@Runnable
        val configs = audio.activePlaybackConfigurations
        val action = gate.finish(owner(), inCall(configs) || mediaPlayers(configs).isNotEmpty())
        if (action != null) AndroidTabWebViewPool.mediaControl(tab, action)
        else checkPlayback(configs)
    }

    fun cancel() {
        generation++
        handler.removeCallbacks(settle)
        val tab = gate.tab ?: return
        gate.finish(null, false)
        AndroidTabWebViewPool.mediaControl(tab, "cancel")
    }

    fun close() {
        if (closed) return
        closed = true
        cancel()
        audio.unregisterAudioPlaybackCallback(this)
        unregisterMode?.invoke()
    }
}
