package app.unwalled.playback

import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.unwalled.UnwalledApp
import app.unwalled.net.Innertube
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Background playback owner. ExoPlayer + MediaSession live here, inside a
 * mediaPlayback foreground service, so music survives lock screen, other
 * apps, and the activity being destroyed. Notification and lock-screen
 * controls come from Media3's session integration.
 *
 * Stream URLs are resolved lazily per track: queue items carry an
 * `unwalled://track/<videoId>` uri and [ResolvingDataSource] swaps in a
 * freshly resolved googlevideo url on the loader thread. Downloaded tracks
 * carry their MediaStore content uri and pass straight through — local
 * file always preferred, same as the Linux app.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private val retriedTracks = mutableSetOf<String>()

    override fun onCreate() {
        super.onCreate()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        val upstream = DefaultDataSource.Factory(this, httpFactory)
        val resolvingFactory = ResolvingDataSource.Factory(
            upstream,
            object : ResolvingDataSource.Resolver {
                override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                    val uri = dataSpec.uri
                    if (uri.scheme != "unwalled") return dataSpec
                    val videoId = uri.lastPathSegment
                        ?: throw Innertube.ResolveException("missing video id in $uri")
                    // Blocking resolve on ExoPlayer's loader thread, cached 1h.
                    val stream = Innertube.resolveStream(videoId)
                    return dataSpec.withUri(Uri.parse(stream.url))
                }
            },
        )

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolvingFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player = exoPlayer

        exoPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Stream URL rejected mid-play (403/expired): drop the
                // cached resolve and retry this track once at the same
                // position through the full client rotation.
                val item = exoPlayer.currentMediaItem
                val uri = item?.localConfiguration?.uri
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                    uri?.scheme == "unwalled" && item.mediaId !in retriedTracks
                ) {
                    retriedTracks += item.mediaId
                    Innertube.invalidate(item.mediaId)
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0)
                    exoPlayer.seekTo(exoPlayer.currentMediaItemIndex, pos)
                    exoPlayer.prepare()
                    exoPlayer.play()
                    return
                }
                val cause = generateSequence(error as Throwable?) { it.cause }
                    .mapNotNull { it.message }
                    .distinct()
                    .joinToString(" — ")
                _lastError.value = cause.ifBlank { error.errorCodeName }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) attachEqualizer()
            }
        })

        mediaSession = MediaSession.Builder(this, exoPlayer).build()
        activeService = this
        // Apply persisted EQ as soon as the session exists.
        runCatching {
            val lib = UnwalledApp.instance.library.state.value
            applyEq(lib.eqGainsDb, lib.eqEnabled)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (activeService === this) activeService = null
        equalizer?.release()
        equalizer = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }

    // --------------------------------------------------------------------- EQ

    /**
     * Real 5-band EQ via the Android Equalizer audio effect attached to
     * ExoPlayer's audio session. UI bands (60/230/910/3600/14000 Hz) map to
     * the nearest device bands; gains are clamped to the device range.
     * This processes the actual output — it is not a visual fake. Devices
     * whose effect stack refuses the attachment report via [eqStatus].
     */
    fun applyEq(gainsDb: List<Float>, enabled: Boolean) {
        pendingGains = gainsDb
        pendingEnabled = enabled
        attachEqualizer()
    }

    @Synchronized
    private fun attachEqualizer() {
        val p = player ?: return
        val sessionId = p.audioSessionId
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        try {
            if (equalizer == null) {
                equalizer = Equalizer(0, sessionId)
            }
            val eq = equalizer ?: return
            eq.enabled = pendingEnabled
            if (!pendingEnabled) {
                _eqStatus.value = "eq off"
                return
            }
            val range = eq.bandLevelRange // millibels [min, max]
            val deviceBands = (0 until eq.numberOfBands.toInt()).map { band ->
                band.toShort() to eq.getCenterFreq(band.toShort()) / 1000 // Hz
            }
            var applied = 0
            for ((index, targetHz) in EQ_BANDS_HZ.withIndex()) {
                val gainDb = pendingGains.getOrElse(index) { 0f }
                val nearest = deviceBands.minByOrNull { (_, hz) ->
                    kotlin.math.abs(kotlin.math.ln(hz.toDouble()) - kotlin.math.ln(targetHz.toDouble()))
                } ?: continue
                val milliBel = (gainDb * 100).toInt()
                    .coerceIn(range[0].toInt(), range[1].toInt())
                eq.setBandLevel(nearest.first, milliBel.toShort())
                applied++
            }
            _eqStatus.value =
                "eq active on ${deviceBands.size} device bands (${applied} mapped)"
        } catch (e: Exception) {
            _eqStatus.value = "eq unavailable on this device: ${e.message}"
        }
    }

    companion object {
        val EQ_BANDS_HZ = listOf(60, 230, 910, 3600, 14000)

        private var activeService: PlaybackService? = null
        private var pendingGains: List<Float> = List(5) { 0f }
        private var pendingEnabled: Boolean = true

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        private val _eqStatus = MutableStateFlow("eq not attached yet")
        val eqStatus: StateFlow<String> = _eqStatus.asStateFlow()

        fun clearError() {
            _lastError.value = null
        }

        /** Called from UI; no-op until the service exists, values are kept. */
        fun requestEq(gainsDb: List<Float>, enabled: Boolean) {
            pendingGains = gainsDb
            pendingEnabled = enabled
            activeService?.applyEq(gainsDb, enabled)
        }
    }
}
