package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.media.CinemaModeSession
import com.spatialworkbench.agentworkbench.media.CinemaModeUi
import com.spatialworkbench.agentworkbench.media.CinemaPlaybackEngine
import com.spatialworkbench.agentworkbench.media.CinemaPresentationMode
import com.spatialworkbench.agentworkbench.media.CinemaReminderOverlay
import com.spatialworkbench.agentworkbench.media.CinemaReminderPolicy
import com.spatialworkbench.agentworkbench.media.CinemaVideoSurface
import com.spatialworkbench.agentworkbench.media.LocalMediaSelectionControls
import com.spatialworkbench.agentworkbench.media.rememberLocalMediaPicker
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import kotlin.math.roundToInt

/**
 * Independent, movable and resizable Spatial Cinema entertainment window.
 * Plays hardware-decoded video (built-in H.264 sample, authorized local document, or custom
 * HTTP/HLS/NAS URL) through the process-scoped single-player engine shared with the embedded
 * Cinema Theater deck. Supports local SAF selection with retry/exit errors, aspect-ratio lock
 * (16:9 / 21:9), VR Theater Dimming linkage, audio ducking, and Cinema Mode enter/exit.
 */
@Composable
fun CinemaPlayerWindow() {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val state by SpatialWorkspaceStore.state.collectAsState()
    val engine = remember(context) { CinemaPlaybackEngine.ensureInitialized(context) }
    val mediaState by engine.mediaState.collectAsState()
    val reminders by engine.reminders.collectAsState()
    val cinemaMode by CinemaModeSession.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val cinema = state.cinemaState
    val isZh = strings.language == ResolvedLanguage.ZH_CN

    var urlDraft by remember(cinema.sourceUrl) { mutableStateOf(cinema.sourceUrl) }

    val attentionNeeded = summary.health == AppHealthState.ATTENTION_NEEDED ||
        summary.health == AppHealthState.INTERRUPTED
    val effectiveVolume = if (reminders.isNotEmpty() && cinema.audioDuckingEnabled) {
        (cinema.volume.coerceIn(0f, 1f) * CinemaReminderPolicy.DEFAULT_DUCK_FACTOR).coerceIn(0f, 1f)
    } else {
        cinema.effectiveVolume(attentionNeeded)
    }
    val playbackError = mediaState.errorMessage
    val pickLocalMedia = rememberLocalMediaPicker(engine, ownerId = "cinema_window")

    LaunchedEffect(attentionNeeded) {
        engine.setAttentionNeeded(attentionNeeded)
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
                            engine.togglePlayPause()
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
                            engine.setAspectRatio(nextAspect)
                        },
                    )
                    SpatialGlassButton(
                        text = if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff,
                        variant = if (cinema.theaterDimming) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = {
                            engine.setTheaterDimming(!cinema.theaterDimming)
                        },
                    )
                    SpatialGlassButton(
                        text = if (cinema.audioDuckingEnabled) strings.duckingOn else strings.duckingOff,
                        variant = if (cinema.audioDuckingEnabled) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = {
                            engine.setAudioDuckingEnabled(!cinema.audioDuckingEnabled)
                        },
                    )
                    val inCinema = cinemaMode.mode == CinemaPresentationMode.CINEMA
                    SpatialGlassButton(
                        text = if (inCinema) {
                            if (isZh) "返回工作布局" else "Back to Work"
                        } else {
                            if (isZh) "影院模式" else "Cinema Mode"
                        },
                        variant = if (inCinema) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                        compact = true,
                        onClick = {
                            if (inCinema) {
                                CinemaModeUi.exit(navigator, coroutineScope)
                            } else {
                                CinemaModeUi.enter(navigator, coroutineScope)
                            }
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

            LocalMediaSelectionControls(
                mediaState = mediaState,
                isZh = isZh,
                onPick = pickLocalMedia,
                onRetry = {
                    engine.retrySelection()
                    pickLocalMedia()
                },
                onDismissError = { engine.dismissSelectionError() },
            )

            CinemaReminderOverlay(
                reminders = reminders,
                isZh = isZh,
                onDismiss = { id -> engine.dismissReminder(id) },
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG.toComposeColor()),
                contentAlignment = Alignment.Center,
            ) {
                CinemaVideoSurface(
                    ownerId = "cinema_window",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(cinema.aspectRatio.ratio, matchHeightConstraintsFirst = true),
                )
                if (playbackError != null) {
                    Text(
                        text = playbackError.orEmpty(),
                        color = SpatialDesignTokensV2.dark.colors.danger.toComposeColor(),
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
                    onClick = { engine.seekBy(-2000L) },
                )
                SpatialGlassButton(
                    text = "+2s",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = { engine.seekBy(2000L) },
                )
                SpatialGlassButton(
                    text = "Vol-",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = { engine.setVolume(cinema.volume - 0.2f) },
                )
                SpatialGlassButton(
                    text = "Vol+",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = { engine.setVolume(cinema.volume + 0.2f) },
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
                        engine.loadNetworkUrl(urlDraft.trim())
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
