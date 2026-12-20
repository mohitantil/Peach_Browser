package com.example.peachbrowser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.service.PeachMediaService
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.ExternalLinkRouter
import com.example.peachbrowser.util.MediaDetector
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.webview.AndroidTabWebViewPool
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {

    private val browserViewModel: BrowserViewModel by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AndroidContextHolder.currentActivity = WeakReference(this)

        requestNotificationPermissionIfNeeded()

        if (savedInstanceState == null &&
            (browserViewModel.state.value.isClearSessionOnExitEnabled || browserViewModel.state.value.isPrivateMode)
        ) {
            browserViewModel.resetToCleanSession()
        }

        handleIncomingIntent(intent)
        observeMediaStateForPersistentNotification()

        setContent {
            App()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    9001
                )
            }
        }
    }

    private fun observeMediaStateForPersistentNotification() {
        var wasMediaSessionActive = false
        lifecycleScope.launch {
            browserViewModel.state
                .map { Triple(it.isBackgroundPlayEnabled, it.isAudioPlaying, it.mediaMetadata) }
                .distinctUntilChanged()
                .collect { (bgEnabled, isPlaying, meta) ->
                    if (!bgEnabled) {
                        wasMediaSessionActive = false
                        PeachMediaService.stop(this@MainActivity)
                        return@collect
                    }
                    val currentUrl = browserViewModel.state.value.currentUrl
                    val fallbackArtist = UrlSanitizer.extractHost(currentUrl)
                        .removePrefix("m.")
                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                        .ifBlank { "Peach Browser" }
                    val displayArtist = meta.artist.ifBlank { fallbackArtist }
                    if (isPlaying) {
                        wasMediaSessionActive = true
                        PeachMediaService.startOrUpdate(
                            context = this@MainActivity,
                            title = meta.title.ifBlank { browserViewModel.state.value.activePageTitle.ifBlank { "Peach Browser" } },
                            artist = displayArtist,
                            isPlaying = true
                        )
                    } else if (wasMediaSessionActive && meta.title.isNotBlank()) {
                        PeachMediaService.startOrUpdate(
                            context = this@MainActivity,
                            title = meta.title.ifBlank { browserViewModel.state.value.activePageTitle.ifBlank { "Peach Browser" } },
                            artist = displayArtist,
                            isPlaying = false
                        )
                    } else if (!isPlaying && meta.title.isBlank()) {
                        wasMediaSessionActive = false
                        PeachMediaService.stop(this@MainActivity)
                    }
                }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incomingIntent: Intent?) {
        if (incomingIntent == null) return
        val action = incomingIntent.action ?: return
        val type = incomingIntent.type

        when (action) {
            Intent.ACTION_VIEW -> {
                val dataUri = incomingIntent.data
                if (dataUri != null) {
                    ExternalLinkRouter.handleIncomingUrl(
                        rawUri = dataUri.toString(),
                        viewModel = browserViewModel
                    )
                }
            }
            Intent.ACTION_SEND -> {
                if (type?.startsWith("text/plain", ignoreCase = true) == true) {
                    val extraText = incomingIntent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!extraText.isNullOrBlank()) {
                        ExternalLinkRouter.handleSharedText(
                            sharedText = extraText,
                            viewModel = browserViewModel
                        )
                    } else {
                        val streamUri = IntentCompat.getParcelableExtra(
                            incomingIntent,
                            Intent.EXTRA_STREAM,
                            android.net.Uri::class.java
                        )
                        if (streamUri != null) {
                            ExternalLinkRouter.handleIncomingUrl(
                                rawUri = streamUri.toString(),
                                viewModel = browserViewModel
                            )
                        }
                    }
                }
            }
        }
        incomingIntent.data = null
        incomingIntent.removeExtra(Intent.EXTRA_TEXT)
        incomingIntent.removeExtra(Intent.EXTRA_STREAM)
    }

    override fun onPause() {
        com.example.peachbrowser.webview.AppBackgroundTracker.updateBackgroundState(true)
        super.onPause()
        ensureBackgroundMediaServiceState()
    }

    override fun onStop() {
        super.onStop()
        com.example.peachbrowser.webview.AppBackgroundTracker.revokeEphemeralSensors()
        ensureBackgroundMediaServiceState()
    }

    private fun ensureBackgroundMediaServiceState() {
        try {
            val state = browserViewModel.state.value
            val activeUrl = state.currentTab?.url ?: ""
            val isStreamingSite = MediaDetector.isKnownStreamingSite(activeUrl)
            if (state.isBackgroundPlayEnabled) {
                if (state.isAudioPlaying) {
                    val fallbackArtist = UrlSanitizer.extractHost(activeUrl)
                        .removePrefix("m.")
                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                        .ifBlank { "Peach Browser" }
                    val displayArtist = state.mediaMetadata.artist.ifBlank { fallbackArtist }
                    PeachMediaService.startOrUpdate(
                        context = this,
                        title = state.mediaMetadata.title.ifBlank { state.activePageTitle.ifBlank { "Peach Browser" } },
                        artist = displayArtist,
                        isPlaying = true
                    )
                }
                if (state.isAudioPlaying || isStreamingSite) {
                    state.currentTab?.id?.let { tabId ->
                        AndroidTabWebViewPool.get(tabId)?.resumeTimers()
                    }
                }
            } else {
                PeachMediaService.stop(this)
                AndroidTabWebViewPool.pauseAllMedia()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onResume() {
        super.onResume()
        AndroidContextHolder.currentActivity = WeakReference(this)
        try {
            com.example.peachbrowser.webview.AppBackgroundTracker.updateBackgroundState(false)
            val activeTabId = browserViewModel.state.value.activeTabId
            AndroidTabWebViewPool.get(activeTabId)?.let { webView ->
                webView.onResume()
                webView.resumeTimers()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onDestroy() {
        if (AndroidContextHolder.currentActivity?.get() === this) {
            AndroidContextHolder.currentActivity = null
        }
        try {
            if (isFinishing) {
                PeachMediaService.stop(this)
                com.example.peachbrowser.util.SessionPermissionManager.clearAllPermissions()
                if (browserViewModel.state.value.isClearSessionOnExitEnabled || browserViewModel.state.value.isPrivateMode) {
                    browserViewModel.resetToCleanSession()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        super.onDestroy()
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
