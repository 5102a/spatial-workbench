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
                val message = when (error) {
                    LocalMediaSelectionError.PERMISSION_DENIED ->
                        if (isZh) "未获得本地视频读取授权，未读取任何内容。"
                        else "Local video read permission denied; no content was read."
                    LocalMediaSelectionError.URI_UNREADABLE ->
                        if (isZh) "无法读取所选本地视频，请重试或关闭提示。"
                        else "Selected local video is unreadable; retry or dismiss."
                    LocalMediaSelectionError.UNSUPPORTED_FORMAT ->
                        if (isZh) "不支持该文件格式，请选择视频文件。"
                        else "Unsupported file format; choose a video file."
                    LocalMediaSelectionError.INVALID_URI ->
                        if (isZh) "无效的媒体地址，未读取任何内容。"
                        else "Invalid media URI; nothing was loaded."
                    LocalMediaSelectionError.PICKER_UNAVAILABLE ->
                        if (isZh) "当前界面无法打开系统选片器，请重试。"
                        else "System media picker is unavailable in this host; retry."
                }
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
