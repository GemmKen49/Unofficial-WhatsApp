package com.classic.whatsapp.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import com.classic.whatsapp.R
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import com.classic.whatsapp.ClassicApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Decoded pictures, sized in bytes. `latest` is the last picture shown for a person, so a row that is composed again shows it at once. */
private object AvatarBitmaps {
    private fun bytes() = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    val latest = bytes()
    val byFile = bytes()
}

/** Decodes at most about [maxSide] px (never a full-size photo for a 40 dp circle); off the main thread. */
private fun decodeAvatar(file: File, maxSide: Int): ImageBitmap? {
    val key = "${file.path}|${file.lastModified()}|$maxSide"
    AvatarBitmaps.byFile.get(key)?.let { return it }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSide && bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
    val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() ?: return null
    AvatarBitmaps.byFile.put(key, bmp)
    return bmp
}

/**
 * Round profile picture of [jid] (cached, refreshed in the background), or the initial of [name] while there is none.
 * The caller sets the size through [modifier]. No disk access or decoding happens while composing: the picture is loaded on
 * an IO thread and the last one shown is kept in memory (this used to decode on the main thread, per avatar, per frame
 * while a status or list animation ran).
 */
@Composable
fun Avatar(
    jid: String,
    name: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium,
    full: Boolean = false,
    shape: Shape = CircleShape,
) {
    val store = (LocalContext.current.applicationContext as ClassicApp).avatars
    val rev by store.rev.collectAsState()
    LaunchedEffect(jid) { store.request(jid) }
    val cacheKey = "$jid|$full"
    val bitmap by produceState<ImageBitmap?>(AvatarBitmaps.latest.get(cacheKey), jid, rev, full) {
        val loaded = withContext(Dispatchers.IO) {
            val f = if (full) store.fullFile(jid) ?: store.file(jid) else store.file(jid)
            f?.let { decodeAvatar(it, if (full) 1600 else 192) }
        }
        if (loaded != null) AvatarBitmaps.latest.put(cacheKey, loaded) else AvatarBitmaps.latest.remove(cacheKey)
        value = loaded
    }
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) {
            Image(b, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else if (!jid.endsWith("@g.us") && !jid.endsWith("@newsletter")) {
            PersonPlaceholder()
        } else {
            Text(name.trim().take(1).uppercase().ifBlank { "?" }, style = textStyle)
        }
    }
}

/** What a person without a profile picture looks like, everywhere. Fills its parent. */
@Composable
fun PersonPlaceholder() {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_person), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxSize(0.66f))
    }
}
