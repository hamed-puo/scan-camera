package com.scancamera.app.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import com.scancamera.app.rtsp.RtspTemplates

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(vm: AppViewModel, url: String, ptzProfile: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tcp by rememberSaveable { mutableStateOf(true) }
    var status by remember { mutableStateOf("Connecting…") }
    var size by remember { mutableStateOf<VideoSize?>(null) }

    val player = remember(url, tcp) {
        ExoPlayer.Builder(ctx).build().apply {
            val src = RtspMediaSource.Factory()
                .setForceUseRtpTcp(tcp)
                .setTimeoutMs(10_000)
                .setUserAgent("ScanCamera")
                .createMediaSource(MediaItem.fromUri(url))
            setMediaSource(src)
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    status = when (state) {
                        Player.STATE_BUFFERING -> "Buffering…"
                        Player.STATE_READY -> "Live"
                        Player.STATE_ENDED -> "Stream ended"
                        else -> status
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    val cause = generateSequence(error as Throwable) { it.cause }.mapNotNull { it.message }.lastOrNull()
                    status = "Error: ${error.errorCodeName}" + (cause?.let { "\n$it" } ?: "") +
                        if (error.message?.contains("401") == true || cause?.contains("401") == true) "\nWrong username/password?" else ""
                }
                override fun onVideoSizeChanged(videoSize: VideoSize) { size = videoSize }
            })
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Live view") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                AndroidView(
                    factory = { PlayerView(it).apply { useController = false } },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(status, color = if (status.startsWith("Error")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                size?.takeIf { it.width > 0 }?.let { Text("${it.width}x${it.height}", style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(tcp, { tcp = true }, label = { Text("RTP over TCP") })
                    FilterChip(!tcp, { tcp = false }, label = { Text("UDP") })
                }
                KV("URL", RtspTemplates.masked(url), mono = true)
                if (ptzProfile != null) PtzPad(
                    onMove = { x, y, z -> vm.ptzMove(ptzProfile, x, y, z) },
                    onStop = { vm.ptzStop(ptzProfile) },
                )
            }
        }
    }
}

@Composable
private fun PtzPad(onMove: (Float, Float, Float) -> Unit, onStop: () -> Unit) {
    @Composable
    fun Hold(icon: ImageVector, x: Float, y: Float, z: Float) {
        FilledTonalIconButton(
            onClick = {},
            modifier = Modifier.pointerInput(x, y, z) {
                awaitEachGesture {
                    // Initial pass: the button's own click handler would otherwise consume the events.
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    onMove(x, y, z)
                    waitForUpOrCancellation(PointerEventPass.Initial)
                    onStop()
                }
            },
        ) { Icon(icon, null) }
    }
    SectionCard("PTZ (hold to move)") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Hold(Icons.Default.KeyboardArrowUp, 0f, 0.5f, 0f)
            Row {
                Hold(Icons.Default.KeyboardArrowLeft, -0.5f, 0f, 0f)
                Hold(Icons.Default.ZoomOut, 0f, 0f, -0.5f)
                Hold(Icons.Default.ZoomIn, 0f, 0f, 0.5f)
                Hold(Icons.Default.KeyboardArrowRight, 0.5f, 0f, 0f)
            }
            Hold(Icons.Default.KeyboardArrowDown, 0f, -0.5f, 0f)
        }
    }
}
