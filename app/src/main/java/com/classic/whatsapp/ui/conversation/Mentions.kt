package com.classic.whatsapp.ui.conversation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.messaging.GroupMemberInfo
import com.classic.whatsapp.ui.Avatar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** "12345@s.whatsapp.net" / "12345:7@lid" -> "12345" (what an @mention carries in the text). */
internal fun userOf(jid: String) = jid.substringBefore('@').substringBefore(':')

/** The message text with "@<number>" mentions replaced by "@Name" for display. */
internal fun mentionText(m: MessageEntity, names: Map<String, String>): String {
    if (m.mentions.isBlank()) return m.text
    var t = m.text
    for (jid in m.mentions.split(',').filter { it.isNotBlank() }) {
        val user = userOf(jid)
        val name = names[user] ?: continue
        t = t.replace("@$user", "@$name")
    }
    return t
}

/** The pills of a message: each "@Name" shown by [mentionText], with whom it points to. */
internal fun mentionPills(m: MessageEntity, names: Map<String, String>): List<Pair<String, String?>> =
    m.mentions.split(',').filter { it.isNotBlank() }.map { jid ->
        if (jid == "*all") "@all" to null else "@${names[userOf(jid)] ?: userOf(jid)}" to jid
    }

private val RAW_MENTION = Regex("@(\\d{5,})")

/** Quoted text carries "@<number>": shows names there too, with (untappable) pills. */
internal fun namedQuote(text: String, names: Map<String, String>): Pair<String, List<Pair<String, String?>>> {
    val pills = mutableListOf<Pair<String, String?>>()
    val shown = RAW_MENTION.replace(text) { hit ->
        val name = names[hit.groupValues[1]]
        if (name == null) hit.value else "@$name".also { pills += it to null }
    }
    return shown to pills
}

/** Highlights picked mentions in the text field. Only colours change, so cursor positions stay the same. */
internal class MentionHighlight(private val tokens: List<String>, private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val out = AnnotatedString.Builder(text)
        for (token in tokens) {
            var at = text.text.indexOf(token)
            while (token.isNotEmpty() && at >= 0) {
                out.addStyle(SpanStyle(color = color, background = color.copy(alpha = 0.2f)), at, at + token.length)
                at = text.text.indexOf(token, at + token.length)
            }
        }
        return TransformedText(out.toAnnotatedString(), OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is MentionHighlight && other.tokens == tokens && other.color == color

    override fun hashCode() = tokens.hashCode() * 31 + color.hashCode()
}

internal fun localDateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

/** A display name without a raw id tail ("123@s.whatsapp.net" -> "123"). */
internal fun cleanName(n: String): String =
    n.substringBefore("@s.whatsapp.net").substringBefore("@lid").substringBefore("@g.us").trim()

/**
 * Popover above the message bar listing the group members matching what was typed after an "@": three rows are visible,
 * the rest scrolls. Picking one writes "@Name " into the message. It does not take focus, so the keyboard stays.
 */
@Composable
internal fun MentionSuggestions(
    members: List<GroupMemberInfo>,
    nameOf: (GroupMemberInfo) -> String,
    showAll: Boolean = false,
    onPickAll: () -> Unit = {},
    onPick: (GroupMemberInfo) -> Unit,
) {
    if (members.isEmpty() && !showAll) return
    val position = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(anchorBounds.left + 24, anchorBounds.top - popupContentSize.height)
        }
    }
    Box(Modifier.fillMaxWidth().height(0.dp)) {
        Popup(popupPositionProvider = position, properties = PopupProperties(focusable = false)) {
            Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 6.dp, shadowElevation = 6.dp) {
                Column(Modifier.width(260.dp).heightIn(max = 144.dp).verticalScroll(rememberScrollState())) {
                    if (showAll) {
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clickable(onClick = onPickAll).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("@all", style = MaterialTheme.typography.titleSmall)
                            Text("  notify everyone", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    members.forEach { mem ->
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clickable { onPick(mem) }.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(mem.jid, nameOf(mem), Modifier.size(28.dp))
                            Text(nameOf(mem), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Does this message belong to the chosen media filter (photos, videos, audio, documents, links)? */
internal fun matchesMedia(m: MessageEntity, kind: String): Boolean = when (kind) {
    "link" -> m.kind == "text" && Regex("https?://|www\\.", RegexOption.IGNORE_CASE).containsMatchIn(m.text)
    else -> m.kind == kind
}

/** Search filters under the search bar: from a person, on a day, mentioning me. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchFilters(
    senders: List<Pair<String, String>>, // senderId to name
    from: String?,
    onFrom: (String?) -> Unit,
    date: LocalDate?,
    onDate: (LocalDate?) -> Unit,
    mentionsMe: Boolean,
    onMentionsMe: (Boolean) -> Unit,
    media: String?,
    onMedia: (String?) -> Unit,
    isGroup: Boolean,
) {
    var mediaMenu by remember { mutableStateOf(false) }
    var fromMenu by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            FilterChip(
                selected = from != null,
                onClick = { fromMenu = true },
                label = { Text(if (from == null) "From" else "From: " + (if (from == "me") "me" else senders.firstOrNull { it.first == from }?.second ?: "…"), maxLines = 1) },
            )
            DropdownMenu(expanded = fromMenu, onDismissRequest = { fromMenu = false }) {
                DropdownMenuItem(text = { Text("Anyone") }, onClick = { fromMenu = false; onFrom(null) })
                DropdownMenuItem(text = { Text("Me") }, onClick = { fromMenu = false; onFrom("me") })
                senders.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { fromMenu = false; onFrom(id) }) }
            }
        }
        FilterChip(
            selected = date != null,
            onClick = { if (date != null) onDate(null) else pickDate = true },
            label = { Text(if (date == null) "Date" else date.toString()) },
        )
        Box {
            FilterChip(
                selected = media != null,
                onClick = { mediaMenu = true },
                label = { Text(when (media) { "image" -> "Photos"; "video" -> "Videos"; "audio" -> "Audio"; "document" -> "Documents"; "link" -> "Links"; else -> "Media" }) },
            )
            DropdownMenu(expanded = mediaMenu, onDismissRequest = { mediaMenu = false }) {
                DropdownMenuItem(text = { Text("Any") }, onClick = { mediaMenu = false; onMedia(null) })
                listOf("image" to "Photos", "video" to "Videos", "audio" to "Audio and voice", "document" to "Documents", "link" to "Links").forEach { (k, l) ->
                    DropdownMenuItem(text = { Text(l) }, onClick = { mediaMenu = false; onMedia(k) })
                }
            }
        }
        if (isGroup) FilterChip(selected = mentionsMe, onClick = { onMentionsMe(!mentionsMe) }, label = { Text("Mentions me") })
    }
    if (pickDate) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickDate = false
                    state.selectedDateMillis?.let { onDate(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate()) }
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }
}
