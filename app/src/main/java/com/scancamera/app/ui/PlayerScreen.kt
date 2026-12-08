package com.scancamera.app.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import android.view.TextureView
import com.scancamera.app.R
import com.scancamera.app.rtsp.RtspTemplates
import com.scancamera.app.rtsp.RtspProbe
import com.scancamera.app.rtsp.RtspProbeResult
import androidx.media3.container.NalUnitUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Playback state shown under a live view. */
sealed interface LiveStatus {
    data object Connecting : LiveStatus
    data object Buffering : LiveStatus
    data object Live : LiveStatus
    data object Ended : LiveStatus
    data class Error(val code: String, val detail: String?, val auth: Boolean) : LiveStatus
}

@Composable
fun liveStatusText(s: LiveStatus): String = when (s) {
    LiveStatus.Connecting -> stringResource(R.string.st_connecting)
    LiveStatus.Buffering -> stringResource(R.string.st_buffering)
    LiveStatus.Live -> stringResource(R.string.st_live)
    LiveStatus.Ended -> stringResource(R.string.st_ended)
    is LiveStatus.Error -> buildString {
        append(stringResource(R.string.st_error, s.code))
        s.detail?.let { append('\n').append(it) }
        if (s.auth) append('\n').append(stringResource(R.string.st_wrong_pass))
    }
}

/**
 * A 16:9 RTSP view (Media3). Recreates the player when [url] or [tcp] change
 * and releases it when it leaves the composition.
 */
@OptIn(UnstableApi::class)
@Composable
fun RtspLiveView(
    url: String,
    tcp: Boolean,
    modifier: Modifier = Modifier,
    onStatus: (LiveStatus) -> Unit = {},
    onVideoSize: (VideoSize) -> Unit = {},
    forceVlc: Boolean = false,
    onEngine: (vlc: Boolean) -> Unit = {},
) {
    // Media3 is strict about the SDP (it needs SPS/PPS in fmtp); cameras that omit it, or that
    // fail for any other non-auth reason, are retried once with libVLC.
    var useVlc by remember(url) { mutableStateOf(false) }
    LaunchedEffect(useVlc || forceVlc) { onEngine(useVlc || forceVlc) }
    // If Media3 still crashes on its own thread, MainActivity's guard keeps the app alive and we switch.
    val crashes by Media3Guard.crashes.collectAsState()
    val crashesAtStart = remember(url) { crashes }
    LaunchedEffect(crashes) { if (crashes != crashesAtStart) useVlc = true }
    if (useVlc || forceVlc) {
        VlcLiveView(url, tcp, modifier, onStatus)
        return
    }
    // Ask the camera for its SDP first and check it with Media3's own parser (see RtspProbe).
    var probed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        onStatus(LiveStatus.Connecting)
        when (val r = withContext(Dispatchers.IO) { RtspProbe.describe(url) }) {
            is RtspProbeResult.Unauthorized -> { onStatus(LiveStatus.Error("401", null, auth = true)); return@LaunchedEffect }
            is RtspProbeResult.Sdp -> if (RtspProbe.media3Problem(r.sdp, ::media3SpsCheck) != null) { useVlc = true; return@LaunchedEffect }
            is RtspProbeResult.Failed -> Unit
        }
        probed = true
    }
    if (!probed) {
        Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
        return
    }
    val ctx = LocalContext.current
    // Some phone hardware decoders (e.g. Exynos HEVC) reject odd camera sub-stream sizes;
    // on a decoder failure the player is rebuilt preferring the software decoders.
    var softwareDecoder by remember(url) { mutableStateOf(false) }
    val player = remember(url, tcp, softwareDecoder) {
        val renderers = DefaultRenderersFactory(ctx)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(if (softwareDecoder) SoftwareFirstSelector else MediaCodecSelector.DEFAULT)
        ExoPlayer.Builder(ctx, renderers).build().apply {
            setMediaSource(
                RtspMediaSource.Factory()
                    .setForceUseRtpTcp(tcp)
                    .setTimeoutMs(10_000)
                    .setUserAgent("ScanCamera")
                    .createMediaSource(MediaItem.fromUri(url)),
            )
            volume = 0f
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    when (state) {
                        Player.STATE_BUFFERING -> onStatus(LiveStatus.Buffering)
                        Player.STATE_READY -> onStatus(LiveStatus.Live)
                        Player.STATE_ENDED -> onStatus(LiveStatus.Ended)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (!softwareDecoder && error.errorCode in DECODER_ERRORS) {
                        softwareDecoder = true
                        return
                    }
                    val cause = generateSequence(error as Throwable) { it.cause }.mapNotNull { it.message }.lastOrNull()
                    val auth = error.message?.contains("401") == true || cause?.contains("401") == true
                    if (!auth) {
                        useVlc = true
                        return
                    }
                    onStatus(LiveStatus.Error(error.errorCodeName, cause, auth))
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) = onVideoSize(videoSize)
            })
            prepare()
        }
    }
    var aspect by remember(player) { mutableStateOf(16f / 9f) }
    DisposableEffect(player) {
        onStatus(LiveStatus.Connecting)
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.clearVideoSurface()
            player.release()
        }
    }
    // A TextureView owned by Compose: unlike PlayerView's SurfaceView it survives scrolling and
    // recomposition without handing a dead surface to the decoder. Video is never mirrored in RTL.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { TextureView(it) },
                update = { player.setVideoTextureView(it) },
                modifier = Modifier.fillMaxWidth().aspectRatio(aspect.coerceIn(0.5f, 3f)),
            )
        }
    }
}

private val DECODER_ERRORS = setOf(
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
)

/** Same decoders as the default selector, software ones first. */
@OptIn(UnstableApi::class)
private val SoftwareFirstSelector = MediaCodecSelector { mime, secure, tunneling ->
    MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).sortedBy { !it.softwareOnly }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(vm: AppViewModel, url: String, ptzProfile: String?, onBack: () -> Unit) {
    var tcp by rememberSaveable { mutableStateOf(true) }
    var vlc by rememberSaveable { mutableStateOf(false) }
    var engineVlc by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<LiveStatus>(LiveStatus.Connecting) }
    var size by remember { mutableStateOf<VideoSize?>(null) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.live_view)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            RtspLiveView(url, tcp, onStatus = { status = it; if (it == LiveStatus.Live) vm.rememberRtspLogin(url) }, onVideoSize = { size = it }, forceVlc = vlc, onEngine = { engineVlc = it })
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    liveStatusText(status),
                    color = if (status is LiveStatus.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                size?.takeIf { it.width > 0 }?.let { Text("${it.width}x${it.height}", style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(tcp, { tcp = true }, label = { Text(stringResource(R.string.rtp_tcp)) })
                    FilterChip(!tcp, { tcp = false }, label = { Text(stringResource(R.string.udp)) })
                }
                // Player engine: Media3 by default (falls back to VLC by itself), or VLC forced.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!engineVlc, { vlc = false }, label = { Text("Media3") })
                    FilterChip(engineVlc, { vlc = true }, label = { Text("VLC") })
                }
                KV(stringResource(R.string.k_url), RtspTemplates.masked(url), mono = true)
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
    SectionCard(stringResource(R.string.ptz_title)) {
        // Physical directions: keep left = left even in RTL.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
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
}


/** Runs the same SPS parser Media3's RTSP client uses; throws where Media3 would crash. */
@OptIn(UnstableApi::class)
private fun media3SpsCheck(codec: String, nal: ByteArray) {
    val start = NalUnitUtil.NAL_START_CODE.size
    if (codec == "h265") NalUnitUtil.parseH265SpsNalUnit(nal, start, nal.size, null)
    else NalUnitUtil.parseSpsNalUnit(nal, start, nal.size)
}
