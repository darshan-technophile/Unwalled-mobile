package app.unwalled.playback

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Mini-player mode: the actual YouTube embed in a WebView, like the
 * original Unwalled web app. No resolver, so no 403 / LOGIN_REQUIRED
 * wall — but also no downloads and no EQ (the audio never passes
 * through us), and background/screen-off playback depends on the
 * WebView staying alive, so it is a fallback, not the main engine.
 *
 * One WebView instance is shared between the full-player sheet and the
 * floating mini player; Compose reparents it via AndroidView.
 */
object EmbedPlayer {

    interface Listener {
        fun onEmbedState(state: Int) // YT.PlayerState: 0 ended, 1 playing, 2 paused, 3 buffering
        fun onEmbedTime(positionMs: Long, durationMs: Long)
        fun onEmbedError(code: Int)
    }

    var listener: Listener? = null

    /** True while embed mode is driving playback (for PiP on leave). */
    @Volatile var active: Boolean = false
    @Volatile var playing: Boolean = false

    private var webView: WebView? = null
    private var loadedVideoId: String? = null
    private var pageReady = false
    private var pendingVideoId: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun view(context: Context): WebView {
        webView?.let { return it }
        val wv = WebView(context.applicationContext)
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mediaPlaybackRequiresUserGesture = false
        wv.settings.loadWithOverviewMode = true
        wv.settings.useWideViewPort = true
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageReady = true
                pendingVideoId?.let { load(it) }
                pendingVideoId = null
            }
        }
        wv.addJavascriptInterface(Bridge(), "UnwalledBridge")
        webView = wv
        pendingVideoId?.let { load(it) }
        return wv
    }

    fun load(videoId: String) {
        if (videoId == loadedVideoId) {
            play()
            return
        }
        loadedVideoId = videoId
        val wv = webView ?: run {
            pendingVideoId = videoId
            return
        }
        pageReady = false
        wv.loadDataWithBaseURL(
            "https://unwalled.vercel.app",
            html(videoId),
            "text/html",
            "utf-8",
            null,
        )
    }

    fun play() = webView?.evaluateJavascript("playVideo()", null)
    fun pause() = webView?.evaluateJavascript("pauseVideo()", null)
    fun seekTo(positionMs: Long) =
        webView?.evaluateJavascript("seekVideo(${positionMs / 1000.0})", null)

    fun stop() {
        active = false
        playing = false
        loadedVideoId = null
        webView?.evaluateJavascript("stopVideo()", null)
    }

    private class Bridge {
        @JavascriptInterface
        fun state(s: Int) = listener?.onEmbedState(s)

        @JavascriptInterface
        fun time(positionSec: Double, durationSec: Double) =
            listener?.onEmbedTime(
                (positionSec * 1000).toLong(),
                (durationSec * 1000).toLong(),
            )

        @JavascriptInterface
        fun error(code: Int) = listener?.onEmbedError(code)
    }

    private fun html(videoId: String) = """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{margin:0;padding:0;background:#000;height:100%}iframe{position:absolute;inset:0;width:100%;height:100%;border:0}</style>
</head><body>
<iframe id="p" allow="autoplay; encrypted-media" allowfullscreen
 src="https://www.youtube.com/embed/$videoId?autoplay=1&playsinline=1&rel=0&enablejsapi=1&origin=https://unwalled.vercel.app"></iframe>
<script>
var frame=document.getElementById('p');
function cmd(func,args){ frame.contentWindow.postMessage(JSON.stringify(
  {event:'command',func:func,args:args||[]}),'*'); }
function playVideo(){cmd('playVideo');}
function pauseVideo(){cmd('pauseVideo');}
function stopVideo(){cmd('stopVideo');}
function seekVideo(s){cmd('seekTo',[s,true]);}
window.addEventListener('message',function(e){
  try{ var d=JSON.parse(e.data);
    if(d.event==='onStateChange') UnwalledBridge.state(d.info);
    if(d.event==='onError') UnwalledBridge.error(d.info);
    if(d.event==='infoDelivery'&&d.info){
      if(d.info.currentTime!==undefined)
        UnwalledBridge.time(d.info.currentTime||0,d.info.duration||0);
    }
  }catch(err){}
});
frame.addEventListener('load',function(){
  frame.contentWindow.postMessage(JSON.stringify(
    {event:'listening',id:'p',channel:'widget'}),'*');
});
</script></body></html>
"""
}
