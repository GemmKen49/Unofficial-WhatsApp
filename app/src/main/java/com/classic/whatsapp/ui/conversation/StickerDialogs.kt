package com.classic.whatsapp.ui.conversation

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import java.io.File

/** Picker of "My stickers": tap to send, long-press to delete, "+" makes a new one from a picture. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPickerDialog(onDismiss: () -> Unit, onSend: (File) -> Unit) {
    val ctx = LocalContext.current
    val store = (ctx.applicationContext as ClassicApp).stickers
    var stickers by remember { mutableStateOf(store.list()) }
    var deleting by remember { mutableStateOf<File?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            store.createFromImage(uri)
            stickers = store.list()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My stickers") },
        text = {
            Column {
                Text(
                    "Stickers are kept only on this device. Tap one to send it, hold to delete it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(84.dp),
                    modifier = Modifier.padding(top = 8.dp).heightIn(max = 360.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item {
                        Box(
                            Modifier.size(84.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                .clickable { picker.launch("image/*") },
                            contentAlignment = Alignment.Center,
                        ) { Text("+", style = MaterialTheme.typography.headlineMedium) }
                    }
                    items(stickers, key = { it.path }) { f ->
                        val bmp = remember(f.path, f.lastModified()) { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }
                        Box(
                            Modifier.size(84.dp).combinedClickable(onClick = { onSend(f) }, onLongClick = { deleting = f }),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null) Image(bmp, contentDescription = null, modifier = Modifier.fillMaxSize().padding(4.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
    deleting?.let { f ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete sticker?") },
            confirmButton = { TextButton(onClick = { store.delete(f); stickers = store.list(); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** A sticker in a chat: just the picture, no bubble. */
@Composable
internal fun StickerContent(path: String, thumbPath: String, downloading: Boolean) {
    val file = path.ifBlank { thumbPath }
    val bmp = rememberBitmap(file, 512)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val autoplay by (ctx.applicationContext as com.classic.whatsapp.ClassicApp).settings.autoplayAnimations.collectAsState()
    // Animated WebP stickers decode to an AnimatedImageDrawable; plain stickers stay on the bitmap path.
    val animated by produceState<android.graphics.drawable.AnimatedImageDrawable?>(null, file) {
        value = if (file.isBlank()) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(java.io.File(file)))
                    as? android.graphics.drawable.AnimatedImageDrawable
            }.getOrNull()
        }
    }
    Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
        val anim = animated
        if (anim != null) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c -> android.widget.ImageView(c).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER } },
                update = { iv ->
                    iv.setImageDrawable(anim)
                    anim.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                    if (autoplay) anim.start() else anim.stop()
                },
            )
        } else if (bmp != null) Image(bmp, contentDescription = "Sticker", modifier = Modifier.fillMaxSize())
        else if (downloading) CircularProgressIndicator()
        else Text("Sticker", style = MaterialTheme.typography.labelMedium)
    }
}
