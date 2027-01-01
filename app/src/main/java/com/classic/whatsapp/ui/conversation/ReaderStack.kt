package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.classic.whatsapp.ui.Avatar

/** Tiny overlapping profile pictures of the first three readers; a fourth bubble "+N" counts the rest. */
@Composable
internal fun ReaderStack(
    readers: List<String>,
    nameOf: (String) -> String,
    /** The bubble above has a reaction pill: sit on its line, at the other side, without moving it. */
    besidePill: Boolean = false,
) {
    if (readers.isEmpty()) return
    Row(
        Modifier.layout { measurable, constraints ->
            val placed = measurable.measure(constraints)
            val up = if (besidePill) 12.dp.roundToPx() else 0
            layout(placed.width, (placed.height - up).coerceAtLeast(0)) { placed.place(0, -up) }
        }.fillMaxWidth().padding(end = 14.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-5).dp), verticalAlignment = Alignment.CenterVertically) {
            readers.take(3).forEach { jid -> Avatar(jid, nameOf(jid), Modifier.size(16.dp)) }
            val extra = readers.size - 3
            if (extra > 0) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.height(16.dp).widthIn(min = 16.dp)) {
                    Box(Modifier.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) { Text("+$extra", fontSize = 9.sp, lineHeight = 9.sp, maxLines = 1) }
                }
            }
        }
    }
}
