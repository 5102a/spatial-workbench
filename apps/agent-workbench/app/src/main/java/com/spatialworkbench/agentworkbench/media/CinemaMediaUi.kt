package com.spatialworkbench.agentworkbench.media

import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.design.Text
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import kotlinx.coroutines.delay

/**
 * Shared TextureView surface. Both Cinema containers attach to the process-scoped engine; the
 * session keeps exactly one active surface and reuses the same MediaPlayer across mode switches.
 */
@Composable
fun CinemaVideoSurface(
    ownerId: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val engine = remember(context) { CinemaPlaybackEngine.ensureInitialized(context) }
    val mediaState by engine.mediaState.collectAsState()
    var surface by remember { mutableStateOf<Surface?>(null) }

    LaunchedEffect(ownerId, engine, mediaState.status) {
        if (mediaState.status != PlaybackStatus.PLAYING) return@LaunchedEffect
        while (true) {
            delay(500)
            engine.samplePosition()
        }
    }

    DisposableEffect(ownerId, engine) {
        engine.ensurePrepared()
        onDispose {
            engine.detachSurface(ownerId)
            surface?.release()
            surface = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        val newSurface = Surface(st)
                        surface?.release()
                        surface = newSurface
                        engine.attachSurface(ownerId, newSurface)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        engine.detachSurface(ownerId)
                        surface?.release()
                        surface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
    )
}

@Composable
fun rememberLocalMediaPicker(
    engine: CinemaPlaybackEngine,
    ownerId: String,
): () -> Unit {
    val context = LocalContext.current
    val activity = remember(context) {
        var candidate: Context? = context
        while (candidate is ContextWrapper && candidate !is ComponentActivity) {
            candidate = candidate.baseContext
        }
        candidate as? ComponentActivity
    }
    val launcherRef = remember(activity) { mutableStateOf<ActivityResultLauncher<Array<String>>?>(null) }
    DisposableEffect(activity, engine, ownerId) {
        val registry = activity?.activityResultRegistry
        val key = "cinema_local_media_picker_$ownerId"
        val launcher = registry?.let { resultRegistry ->
            runCatching {
                resultRegistry.register(key, ActivityResultContracts.OpenDocument()) { uri ->
                    engine.selectLocalMedia(LocalMediaPickerAndroid.handleResult(context, uri))
                }
            }.getOrNull()
        }
        launcherRef.value = launcher
        onDispose {
            launcher?.unregister()
            launcherRef.value = null
        }
    }
    return remember(engine, launcherRef) {
        {
            val launcher = launcherRef.value
            if (launcher != null) {
                launcher.launch(LocalMediaPickerAndroid.pickerMimeTypes())
            } else {
                engine.selectLocalMedia(
                    LocalMediaPickResult.PickerUnavailable(
                        "Local media picker unavailable: host activity is not a ComponentActivity",
                    ),
                )
            }
        }
    }
}

@Composable
fun LocalMediaSelectionControls(
    mediaState: CinemaMediaState,
    isZh: Boolean,
    onPick: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    val v2Colors = LocalSpatialV2Tokens.current.colors
    val error = mediaState.selection.error
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGlassButton(
                text = if (isZh) "选择本地视频" else "Local Video",
                variant = GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = onPick,
            )
            val sourceLabel = when (val source = mediaState.source) {
                MediaSource.BuiltInDemo -> if (isZh) "来源：内置样片" else "Source: Built-in Demo"
                is MediaSource.NetworkUrl -> if (isZh) "来源：网络地址" else "Source: Network URL"
                is MediaSource.LocalDocument -> {
                    val unavailable = mediaState.selection.error != null ||
                        mediaState.status == PlaybackStatus.ERROR
                    val prefix = if (unavailable) {
                        if (isZh) "来源：本地文件（不可用） · " else "Source: Local (unavailable) · "
                    } else {
                        if (isZh) "来源：本地已授权 · " else "Source: Local · "
                    }
                    prefix + source.displayName
                }
            }
            Text(
                text = sourceLabel,
                color = tokens.secondaryText.toComposeColor(),
                style = SpatialTypography.meta,
            )
        }
        if (error != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val copy = MediaFailureMessages.forError(error)
                val message = "${copy.summary(isZh)} ${copy.recovery(isZh)}"
                Text(
                    text = message,
                    color = v2Colors.danger.toComposeColor(),
                    style = SpatialTypography.meta,
                    modifier = Modifier.weight(1f),
                )
                if (mediaState.selection.canRetry) {
                    SpatialGlassButton(
                        text = if (isZh) "重试" else "Retry",
                        variant = GlassButtonVariant.SECONDARY,
                        compact = true,
                        onClick = onRetry,
                    )
                }
                if (mediaState.selection.canExit) {
                    SpatialGlassButton(
                        text = if (isZh) "关闭提示" else "Dismiss",
                        variant = GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = onDismissError,
                    )
                }
            }
        }
    }
}

/**
 * Minimal viewing task reminder strip. It only renders display-only reminder metadata and a
 * local dismiss action; it has no approve/publish/send/delete/dangerous-call entry point.
 */
@Composable
fun CinemaReminderOverlay(
    reminders: List<CinemaReminderEvent>,
    isZh: Boolean,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = 3,
) {
    if (reminders.isEmpty()) return
    val tokens = LocalSpatialThemeTokens.current
    val v2Colors = LocalSpatialV2Tokens.current.colors
    val visible = reminders.take(maxVisible.coerceAtLeast(1))
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        visible.forEach { reminder ->
            val accent = when (reminder.kind) {
                CinemaReminderKind.APPROVAL_REQUIRED -> v2Colors.warn.toComposeColor()
                CinemaReminderKind.FAILURE_OR_BLOCKED -> v2Colors.danger.toComposeColor()
                CinemaReminderKind.COMPLETED_OR_RESULT -> v2Colors.success.toComposeColor()
                CinemaReminderKind.PROGRESS -> v2Colors.accentCyan.toComposeColor()
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "[${reminder.kind.marker}]",
                    color = accent,
                    style = SpatialTypography.meta,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${MediaReminderCopy.kindLabel(reminder.kind, isZh)} · ${reminder.title}",
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    if (reminder.detail.isNotBlank()) {
                        Text(
                            text = reminder.detail,
                            color = tokens.secondaryText.toComposeColor(),
                            style = SpatialTypography.meta,
                        )
                    }
                    if (reminder.kind == CinemaReminderKind.APPROVAL_REQUIRED) {
                        Text(
                            text = MediaReminderCopy.manualOnlyNotice(isZh),
                            color = v2Colors.warn.toComposeColor(),
                            style = SpatialTypography.meta,
                        )
                    }
                }
                SpatialGlassButton(
                    text = if (isZh) "收起" else "Dismiss",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = { onDismiss(reminder.id) },
                )
            }
        }
    }
}
