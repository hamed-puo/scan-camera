package com.scancamera.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * libVLC-based live view, used when Media3 cannot handle a camera's stream (for example an SDP
 * without sprop-parameter-sets, as some Tiandy / generic cameras send: VLC reads SPS/PPS in-band).
 */
@Composable
fun VlcLiveView(url: String, tcp: Boolean, modifier: Modifier = Modifier, onStatus: (LiveStatus) -> Unit = {}) {
    val ctx = LocalContext.current
    val vlc = remember { LibVLC(ctx.applicationContext, arrayListOf("--network-caching=400", "--rtsp-frame-buffer-size=2000000")) }
    val player = remember(url, tcp) { MediaPlayer(vlc) }
    val layout = remember { VLCVideoLayout(ctx) }

    DisposableEffect(player) {
        onStatus(LiveStatus.Connecting)
        // VLC needs its surfaces in the window before it starts the video output.
        fun attach() {
            if (player.vlcVout.areViewsAttached()) return
            player.attachViews(layout, null, false, false)
            // VLC draws into SurfaceViews, which sit *behind* the app window; lift them above it so
            // Compose content (backgrounds) cannot cover the picture.
            fun lift(v: android.view.View) {
                if (v is android.view.SurfaceView) v.setZOrderMediaOverlay(true)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) lift(v.getChildAt(i))
            }
            lift(layout)
        }
        val attachListener = object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { attach(); if (!player.isPlaying) player.play() }
            override fun onViewDetachedFromWindow(v: android.view.View) {}
        }
        layout.addOnAttachStateChangeListener(attachListener)
        // Credentials go in as options (VLC does not decode percent-encoded userinfo reliably).
        val uri = Uri.parse(url)
        val clean = uri.buildUpon().encodedAuthority(
            uri.host + (if (uri.port > 0) ":${uri.port}" else ""),
        ).build()
        val media = Media(vlc, clean).apply {
            if (tcp) addOption(":rtsp-tcp")
            addOption(":network-caching=400")
            uri.userInfo?.let { ui ->
                addOption(":rtsp-user=" + ui.substringBefore(':'))
                if (':' in ui) addOption(":rtsp-pwd=" + ui.substringAfter(':'))
            }
        }
        player.media = media
        media.release()
        var showing = false
        player.setEventListener { e ->
            when (e.type) {
                // VLC keeps reporting buffering while it plays; only show it before the first picture.
                MediaPlayer.Event.Buffering -> if (!showing) onStatus(if (e.buffering >= 100f) LiveStatus.Live else LiveStatus.Buffering)
                MediaPlayer.Event.Vout -> if (e.voutCount > 0) { showing = true; onStatus(LiveStatus.Live) }
                MediaPlayer.Event.Playing -> if (showing) onStatus(LiveStatus.Live)
                MediaPlayer.Event.EndReached -> onStatus(LiveStatus.Ended)
                MediaPlayer.Event.EncounteredError -> onStatus(LiveStatus.Error("VLC", null, false))
            }
        }
        // Keep the audio track set up but muted: some cameras (XM) end the whole session when a
        // client tears down only the audio track, which is what "--no-audio" does.
        player.volume = 0
        if (layout.isAttachedToWindow) { attach(); player.play() }
        onDispose {
            layout.removeOnAttachStateChangeListener(attachListener)
            player.setEventListener(null)
            player.stop()
            player.detachViews()
            player.release()
        }
    }
    DisposableEffect(Unit) { onDispose { vlc.release() } }

    AndroidView(
        factory = { layout },
        modifier = modifier.fillMaxWidth().aspectRatio(16f / 9f),
    )
}
