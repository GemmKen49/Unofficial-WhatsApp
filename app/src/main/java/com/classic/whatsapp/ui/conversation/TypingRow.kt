package com.classic.whatsapp.ui.conversation

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.personLabel
import com.classic.whatsapp.data.realName
import com.classic.whatsapp.ui.Avatar

/** One person who is typing: picture, name / number / username, and a bubble of three pulsing dots. */
@Composable
internal fun TypingRow(sender: String, state: String, seenName: String?, known: Map<String, String>) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val label by produceState(app.avatars.personLabel(sender, seenName), sender, seenName) {
        val (name, _) = app.repo.reactor(sender, known) // saved contact first
        value = app.avatars.personLabel(sender, realName(name) ?: seenName)
    }
    val recording = state == "recording"
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)
            .semantics { contentDescription = "$label is ${if (recording) "recording audio" else "typing"}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(sender, label, Modifier.size(24.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp).widthIn(max = 180.dp),
        )
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (recording) Text("🎤", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(end = 4.dp))
                val pulse = rememberInfiniteTransition(label = "typing")
                repeat(3) { i ->
                    val alpha by pulse.animateFloat(
                        initialValue = 0.25f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse, StartOffset(i * 150)),
                        label = "dot",
                    )
                    Box(
                        Modifier.padding(horizontal = 2.dp).size(6.dp).graphicsLayer { this.alpha = alpha }
                            .clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                }
            }
        }
    }
}
