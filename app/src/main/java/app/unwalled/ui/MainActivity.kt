package app.unwalled.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import app.unwalled.playback.EmbedPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.unwalled.UnwalledApp
import app.unwalled.data.Track

class MainActivity : ComponentActivity() {

    private var pendingLinkTrack by mutableStateOf<Track?>(null)
    private var inPip by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermission()
        pendingLinkTrack = trackFromIntent(intent)
        val library = (application as UnwalledApp).library
        setContent {
            val libState by library.state.collectAsState()
            UnwalledTheme(darkOverride = libState.darkTheme, accentName = libState.accent) {
                if (inPip) {
                    // PiP window: just the video, nothing else.
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        AndroidView(
                            factory = { ctx ->
                                EmbedPlayer.view(ctx).also { wv ->
                                    (wv.parent as? android.view.ViewGroup)
                                        ?.removeView(wv)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else UnwalledRoot(
                    library = library,
                    pendingLinkTrack = pendingLinkTrack,
                    onPendingLinkConsumed = { pendingLinkTrack = null },
                )
            }
        }
    }

    /**
     * Mini player background play: leaving the app while the embed is
     * playing drops into picture-in-picture instead of pausing the
     * WebView. Screen-off still stops it — that's the embed's nature;
     * resolver mode remains the screen-off engine.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= 26 && EmbedPlayer.active && EmbedPlayer.playing) {
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingLinkTrack = trackFromIntent(intent)
    }

    private fun trackFromIntent(intent: Intent?): Track? {
        val data = intent?.data?.toString() ?: return null
        val id = Track.videoIdFromUrl(data) ?: return null
        return Track(videoId = id, title = "youtube link", artist = "")
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }
}
