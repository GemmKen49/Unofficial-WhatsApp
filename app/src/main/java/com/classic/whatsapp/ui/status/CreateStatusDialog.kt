package com.classic.whatsapp.ui.status

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.MediaFiles
import com.classic.whatsapp.data.PendingFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val COLORS = listOf(0xFF1E6E4F, 0xFF0B3D91, 0xFF7B1FA2, 0xFFC62828, 0xFFEF6C00, 0xFF37474F)

/** Create a status: a text on a colour, or a photo / video with an optional caption. Goes to all your contacts. */
@Composable
fun CreateStatusDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var caption by remember { mutableStateOf("") }
    var colorIdx by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<PendingFile?>(null) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { picked = withContext(Dispatchers.IO) { MediaFiles.importUri(ctx, uri) } }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("New status") },
        text = {
            Column {
                val file = picked
                if (file == null) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(700) },
                        placeholder = { Text("Type a status") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        COLORS.forEachIndexed { i, c ->
                            Box(
                                Modifier.size(28.dp).clip(CircleShape).background(Color(c))
                                    .border(if (i == colorIdx) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    .clickable { colorIdx = i },
                            )
                        }
                    }
                    TextButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) {
                        Text("Photo or video instead")
                    }
                } else {
                    Text(file.name, style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = caption,
                        onValueChange = { caption = it.take(700) },
                        placeholder = { Text("Caption (optional)") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    TextButton(onClick = { picked = null }) { Text("Remove") }
                }
                Text("Shared with your contacts for 24 hours.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && (picked != null || text.isNotBlank()),
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            app.repo.postStatus(text.trim(), picked, caption.trim(), COLORS[colorIdx])
                            onDismiss()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(ctx, e.message ?: "Could not post the status", Toast.LENGTH_LONG).show()
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) "Posting…" else "Post") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
