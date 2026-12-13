package com.Lia.assistant.ui.components

import android.net.Uri
import android.os.Build
import android.widget.FrameLayout
import androidx.compose.foundation.background
import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest

private val videoExtensions = setOf(
    "3gp", "avi", "m4v", "mkv", "mov", "mp4", "mpeg", "mpg", "ts", "webm"
)

/** Shared profile/home media renderer. Preserves the full frame for stills, GIFs and videos. */
@SuppressLint("UnsafeOptInUsageError")
@Composable
fun AssistantAvatarMedia(
    uri: String?,
    fallbackRes: Int,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val selectedUri = remember(uri) { uri?.let(Uri::parse) }
    val mimeType = remember(selectedUri) {
        selectedUri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }
            .orEmpty()
            .lowercase()
    }
    // Some document providers return a null/incorrect MIME type; use the URI extension as a fallback.
    val isVideo = remember(selectedUri, mimeType) {
        mimeType.startsWith("video/") ||
            selectedUri?.lastPathSegment
                ?.substringAfterLast('.', "")
                ?.lowercase()
                .orEmpty() in videoExtensions
    }
    val imageLoader = remember(context) {
        ImageLoader.Builder(context.applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory())
                else add(GifDecoder.Factory())
            }
            .build()
    }
    DisposableEffect(imageLoader) {
        onDispose { imageLoader.shutdown() }
    }

    if (selectedUri != null && isVideo) {
        val player = remember(selectedUri) {
            ExoPlayer.Builder(context.applicationContext).build().apply {
                setMediaItem(MediaItem.fromUri(selectedUri))
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                // Composition can happen while the app is already backgrounded, before
                // the lifecycle observer below is registered. Never start avatar video
                // playback until the owning screen is at least STARTED.
                playWhenReady = lifecycleOwner.lifecycle.currentState
                    .isAtLeast(Lifecycle.State.STARTED)
                prepare()
            }
        }
        DisposableEffect(player, lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> player.playWhenReady = true
                    Lifecycle.Event.ON_STOP -> player.playWhenReady = false
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                player.release()
            }
        }
        AndroidView(
            modifier = modifier.background(Color.Transparent),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    this.player = player
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view ->
                if (view.player !== player) view.player = player
                view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        )
    } else {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(selectedUri ?: fallbackRes)
                .crossfade(true)
                .build(),
            imageLoader = imageLoader,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = ContentScale.Fit
        )
    }
}
