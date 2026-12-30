package com.classic.whatsapp.ui.conversation

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.classic.whatsapp.ClassicApp
import java.io.File

/** File name the engine gives to videos WhatsApp flags as GIFs (looping, silent clips). */
internal const val GIF_FILE_NAME = "GIF.mp4"

/**
 * A GIF in a chat: plays by itself in a loop (muted) when "Autoplay GIFs" is on, otherwise a still picture with a GIF
 * label; tapping the bubble opens it in the viewer like any video.
 */
@Composable
internal fun GifContent(path: String, thumbPath: String) {
    val ctx = LocalContext.current
    val autoplay by (ctx.applicationContext as ClassicApp).settings.autoplayAnimations.collectAsState()
    Box(
        Modifier.width(220.dp).height(160.dp).background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        if (autoplay && path.isNotBlank()) {
            val player = remember(path) {
                ExoPlayer.Builder(ctx).build().apply {
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    prepare()
                    playWhenReady = true
                }
            }
            DisposableEffect(player) { onDispose { player.release() } }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    PlayerView(c).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        this.player = player
                    }
                },
            )
        } else {
            val bmp = rememberBitmap(thumbPath.ifBlank { path }, 600)
            if (bmp != null) Image(bmp, contentDescription = "GIF", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
        ) {
            Text("GIF", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}
