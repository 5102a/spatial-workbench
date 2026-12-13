package com.spatialworkbench.agentworkbench.content

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.R
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Independent, movable and resizable Spatial Cinema entertainment window.
 * Plays hardware-decoded video (built-in H.264 sample or custom HTTP/HLS/NAS URL) with
 * aspect-ratio lock (16:9 / 21:9), VR Theater Dimming linkage, and AI-alert audio ducking.
 */
@Composable
fun CinemaPlayerWindow() {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val cinema = state.cinemaState

    var urlDraft by remember(cinema.sourceUrl) { mutableStateOf(cinema.sourceUrl) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember { mutableStateOf(false) }
    var surfaceReady by remember { mutableStateOf<Surface?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }

    val attentionNeeded = summary.health == AppHealthState.ATTENTION_NEEDED ||
        summary.health == AppHealthState.INTERRUPTED
    val effectiveVolume = cinema.effectiveVolume(attentionNeeded)

    // Sync play/pause & ducked volume with live MediaPlayer instance once prepared.
    LaunchedEffect(mediaPlayer, isPrepared, cinema.isPlaying, effectiveVolume) {
        val player = mediaPlayer ?: return@LaunchedEffect
        if (!isPrepared) return@LaunchedEffect
        runCatching {
            player.setVolume(effectiveVolume, effectiveVolume)
            if (cinema.isPlaying && !player.isPlaying) {
                player.start()
            } else if (!cinema.isPlaying && player.isPlaying) {
                player.pause()
            }
        }
    }

    // Periodically sample playback position for timeline readout.
    LaunchedEffect(mediaPlayer, isPrepared, cinema.isPlaying) {
        while (true) {
            delay(500)
            val player = mediaPlayer
            if (player != null && isPrepared) {
                runCatching {
                    val pos = player.currentPosition.toLong()
                    val dur = player.duration.toLong().coerceAtLeast(1000L)
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(positionMs = pos, durationMs = dur) },
                    )
                }
            }
        }
    }

    // Rebuild MediaPlayer whenever surface or sourceUrl changes.
    DisposableEffect(surfaceReady, cinema.sourceUrl) {
        val surf = surfaceReady
        var created: MediaPlayer? = null
        isPrepared = false
        if (surf != null) {
            playbackError = null
            created = MediaPlayer().apply {
                setSurface(surf)
                isLooping = true
                setOnPreparedListener { mp ->
                    isPrepared = true
                    playbackError = null
                    mp.setVolume(effectiveVolume, effectiveVolume)
                    if (cinema.isPlaying) mp.start()
                }
                setOnErrorListener { _, what, extra ->
                    if (what != -38) {
                        playbackError = "MediaPlayer error ($what/$extra)"
                    }
                    true
                }
                runCatching {
                    if (cinema.sourceUrl.isBlank()) {
                        val rawUri = Uri.parse("android.resource://${context.packageName}/${R.raw.demo_cinema}")
                        setDataSource(context, rawUri)
                    } else {
                        setDataSource(cinema.sourceUrl)
                    }
                    prepareAsync()
                }.onFailure { exc ->
                    playbackError = exc.message ?: "Failed to load video"
                }
            }
            mediaPlayer = created
        }
        onDispose {
            runCatching {
                created?.stop()
                created?.release()
            }
            if (mediaPlayer === created) {
                mediaPlayer = null
            }
        }
    }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        val tokens = LocalSpatialThemeTokens.current
        SpatialPanelScaffold(paddingDp = 18.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${strings.cinemaTitle} · ${cinema.activeTitle}",
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                val volPct = (effectiveVolume * 100f).roundToInt()
                Text(
                    text = "${cinema.aspectRatio.label} · ${formatSeconds(cinema.positionMs)} / ${formatSeconds(cinema.durationMs)} · Vol $volPct% · ${strings.healthLabel(summary.health)}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpatialGlassButton(
                    text = if (cinema.isPlaying) strings.pauseButton else strings.playButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = {
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.SetInputFocusEndpoint(InputTargetEndpoint.CINEMA_PLAYER),
                        )
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.UpdateCinemaState { it.copy(isPlaying = !it.isPlaying) },
                        )
                    },
                )
                SpatialGlassButton(
                    text = cinema.aspectRatio.label,
                    variant = GlassButtonVariant.SECONDARY,
                    compact = true,
                    onClick = {
                        val nextAspect = if (cinema.aspectRatio == CinemaAspectRatio.WIDESCREEN_16_9) {
                            CinemaAspectRatio.CINEMASCOPE_21_9
                        } else {
                            CinemaAspectRatio.WIDESCREEN_16_9
                        }
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.UpdateCinemaState { it.copy(aspectRatio = nextAspect) },
                        )
                    },
                )
                SpatialGlassButton(
                    text = if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff,
                    variant = if (cinema.theaterDimming) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.UpdateCinemaState { it.copy(theaterDimming = !it.theaterDimming) },
                        )
                    },
                )
                SpatialGlassButton(
                    text = if (cinema.audioDuckingEnabled) strings.duckingOn else strings.duckingOff,
                    variant = if (cinema.audioDuckingEnabled) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.UpdateCinemaState { it.copy(audioDuckingEnabled = !it.audioDuckingEnabled) },
                        )
                    },
                )
                SpatialGlassButton(
                    text = strings.closeButton,
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR),
                        )
                        navigator.closeWindowContainer()
                    },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF07090F)),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(cinema.aspectRatio.ratio, matchHeightConstraintsFirst = true),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                surfaceReady = Surface(st)
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                surfaceReady?.release()
                                surfaceReady = null
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
            )
            if (playbackError != null) {
                Text(
                    text = playbackError.orEmpty(),
                    color = Color(0xFFFCA5A5),
                    style = PicoTheme.typography.labelMedium,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGlassButton(
                text = "-2s",
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    runCatching {
                        val mp = mediaPlayer ?: return@runCatching
                        mp.seekTo((mp.currentPosition - 2000).coerceAtLeast(0))
                    }
                },
            )
            SpatialGlassButton(
                text = "+2s",
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    runCatching {
                        val mp = mediaPlayer ?: return@runCatching
                        mp.seekTo((mp.currentPosition + 2000).coerceAtMost(mp.duration))
                    }
                },
            )
            SpatialGlassButton(
                text = "Vol-",
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(volume = (it.volume - 0.2f).coerceAtLeast(0f)) },
                    )
                },
            )
            SpatialGlassButton(
                text = "Vol+",
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(volume = (it.volume + 0.2f).coerceAtMost(1f)) },
                    )
                },
            )
            TextField(
                value = urlDraft,
                onValueChange = { urlDraft = it },
                placeholder = { Text(strings.cinemaUrlPlaceholder, color = tokens.secondaryText.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            SpatialGlassButton(
                text = strings.loadUrlButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                onClick = {
                    val trimmed = urlDraft.trim()
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState {
                            it.copy(
                                sourceUrl = trimmed,
                                activeTitle = if (trimmed.isEmpty()) "Spatial Cinema Demo (H.264)" else trimmed.takeLast(28),
                                isPlaying = true,
                            )
                        },
                    )
                },
            )
        }
        }
    }
}

private fun formatSeconds(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
}
