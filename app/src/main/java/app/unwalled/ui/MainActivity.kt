package app.unwalled.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.unwalled.UnwalledApp
import app.unwalled.data.Track

class MainActivity : ComponentActivity() {

    private var pendingLinkTrack by mutableStateOf<Track?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermission()
        pendingLinkTrack = trackFromIntent(intent)
        val library = (application as UnwalledApp).library
        setContent {
            val libState by library.state.collectAsState()
            UnwalledTheme(darkOverride = libState.darkTheme) {
                UnwalledRoot(
                    library = library,
                    pendingLinkTrack = pendingLinkTrack,
                    onPendingLinkConsumed = { pendingLinkTrack = null },
                )
            }
        }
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
