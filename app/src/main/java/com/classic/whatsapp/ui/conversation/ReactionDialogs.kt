package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.Reactions
import com.classic.whatsapp.ui.Avatar

/** Emojis offered by the reaction picker (WhatsApp accepts any emoji as a reaction). */
private val EMOJIS: List<String> = (
    "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧 🥵 🥶 🥴 😵 🤯 🤠 🥳 😎 🤓 🧐 😕 😟 🙁 ☹️ 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 👿 💀 ☠️ 💩 🤡 👹 👺 👻 👽 👾 🤖 " +
    "🥀 🗿 👀 🫂 🫰 🫵 🤷 🤦 💅 🧠 🫀 🧿 🪬 🌚 🌙 🕊 💸 🤯 🥹 😮‍💨 😶‍🌫️ 🫨 🙂‍↔️ 🙂‍↕️ " +
    "👍 👎 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐 🖖 👋 🤝 🙏 ✍️ 💪 🙌 👏 🤲 👐 🫶 🫡 🫠 🫢 🫣 🫥 " +
    "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❤️‍🔥 ❣️ 💕 💞 💓 💗 💖 💘 💝 💯 💢 💥 💫 💦 💨 🔥 ✨ 🌟 ⭐ 🎉 🎊 🎈 🎁 🏆 🥇 🥈 🥉 " +
    "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 🐦 🦄 🐝 🦋 🐢 🐍 🐙 🐳 🐬 " +
    "🍎 🍌 🍉 🍓 🍒 🍑 🥭 🍍 🥥 🥑 🍆 🥕 🌽 🍕 🍔 🍟 🌭 🍿 🍣 🍜 🍩 🍪 🎂 🍰 🍫 🍬 ☕ 🍺 🍷 🥂 🍾 " +
    "⚽ 🏀 🏈 ⚾ 🎾 🏐 🎱 🏓 🎯 🎮 🎲 🎵 🎶 🎤 🎧 🎬 📷 📱 💻 💡 💰 💎 🔔 📌 📎 ✅ ❌ ⭕ ❗ ❓ ‼️ ⚠️ 🚫 💤 " +
    "🌞 🌝 🌈 ☀️ ⛅ 🌧 ⚡ ❄️ 🌊 🌸 🌹 🌻 🌴 🍀 🚀 ✈️ 🚗 🏠 🌍"
    ).split(' ').filter { it.isNotBlank() }

/** Search words for the emojis people look for by name (matched by substring; every emoji can still be found by scrolling). */
private val KEYWORDS: Map<String, String> = mapOf(
    "🥀" to "wilted rose flower dead sad", "🗿" to "moai moyai stone statue face", "👀" to "eyes look watching see",
    "😀" to "grin smile happy", "😂" to "laugh tears joy lol funny", "🤣" to "rofl laughing floor", "😊" to "blush smile happy",
    "😍" to "heart eyes love", "🥰" to "love hearts smile", "😘" to "kiss", "😭" to "cry sob sad tears", "😢" to "cry sad tear",
    "😡" to "angry mad rage", "😮" to "wow surprised open mouth", "😱" to "scream shocked fear", "🤔" to "think thinking hmm",
    "🙄" to "eye roll", "😴" to "sleep tired zzz", "🤯" to "mind blown explode", "🥺" to "pleading puppy eyes please",
    "😎" to "cool sunglasses", "🤝" to "handshake deal", "🙏" to "pray thanks please folded hands", "👍" to "thumbs up like yes ok",
    "👎" to "thumbs down dislike no", "👏" to "clap applause", "🙌" to "raised hands celebrate hooray", "💪" to "strong muscle flex",
    "👌" to "ok perfect", "✌️" to "peace victory", "🤞" to "fingers crossed luck", "👋" to "wave hello bye", "🫡" to "salute",
    "❤️" to "heart love red", "💔" to "broken heart", "🔥" to "fire hot lit", "✨" to "sparkles stars", "🎉" to "party tada celebrate",
    "💯" to "hundred perfect", "💀" to "skull dead dying", "☠️" to "skull crossbones", "🤡" to "clown", "👻" to "ghost",
    "🤖" to "robot", "💩" to "poop", "🫂" to "hug hugging comfort", "🫶" to "heart hands love", "🤷" to "shrug dunno",
    "🤦" to "facepalm", "💅" to "nails sassy", "🧠" to "brain smart", "🫀" to "heart organ anatomical", "🌹" to "rose flower love",
    "🌚" to "new moon face", "🌙" to "moon night", "🕊" to "dove peace", "💸" to "money wings flying cash", "💰" to "money bag",
    "✅" to "check done yes tick", "❌" to "cross no wrong", "⚠️" to "warning", "❓" to "question", "❗" to "exclamation",
    "🐶" to "dog puppy", "🐱" to "cat kitten", "🦄" to "unicorn", "🐢" to "turtle", "🍕" to "pizza", "🍔" to "burger",
    "☕" to "coffee tea", "🍺" to "beer", "🎂" to "cake birthday", "🏆" to "trophy winner", "⚽" to "football soccer",
    "🎮" to "game controller", "🎵" to "music note", "📷" to "camera photo", "🚀" to "rocket launch", "🌈" to "rainbow",
    "☀️" to "sun sunny", "🌊" to "wave sea", "🍀" to "clover luck", "🧿" to "evil eye nazar amulet", "🥶" to "cold freezing",
    "🥵" to "hot sweating", "🤮" to "vomit sick", "😈" to "devil imp", "👿" to "angry devil", "😴" to "sleeping",
)

/** Grid with all emojis; picking one reacts with it. */
@Composable
internal fun EmojiPickerDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) EMOJIS else EMOJIS.filter { it.contains(q) || KEYWORDS[it]?.contains(q, ignoreCase = true) == true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("React with…") },
        text = {
          Column {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search emoji (e.g. eyes, rose)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            if (shown.isEmpty()) Text("No emoji found", style = MaterialTheme.typography.bodyMedium)
            LazyVerticalGrid(columns = GridCells.Adaptive(44.dp), modifier = Modifier.heightIn(max = 320.dp)) {
                items(shown) { e ->
                    Text(
                        e,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier
                            .background(if (e == current) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable { onPick(e) }
                            .padding(6.dp),
                    )
                }
            }
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Who reacted with what. Tabs per emoji show how many reacted with it. Channel posts only report counts, so there
 * the list shows amounts instead of names.
 */
@Composable
internal fun ReactionsDialog(reactions: String, onDismiss: () -> Unit, names: Map<String, String> = emptyMap()) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val repo = app.repo
    val ownJid by produceState("") { value = app.avatars.normalize(runCatching { app.messaging.ownJid() }.getOrDefault("")) }
    val entries = Reactions.parse(reactions)
    val summary = Reactions.summary(reactions)
    var selected by remember { mutableStateOf<String?>(null) }
    val total = summary.sumOf { it.second }
    val named = entries.filter { !it.first.startsWith("*") && (selected == null || it.second == selected) }
    val counted = entries.filter { it.first.startsWith("*") && (selected == null || it.second == selected) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reactions") },
        text = {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selected == null, onClick = { selected = null }, label = { Text("All $total") })
                    summary.forEach { (emoji, n) ->
                        FilterChip(selected = selected == emoji, onClick = { selected = emoji }, label = { Text("$emoji $n") })
                    }
                }
                LazyColumn(Modifier.padding(top = 8.dp).heightIn(max = 320.dp)) {
                    items(named.size) { i ->
                        val (who, emoji) = named[i]
                        val person by produceState((if (who == Reactions.ME) "You" else "…") to "", who, names) {
                            value = if (who == Reactions.ME) "You" to "" else repo.reactor(who, names)
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(if (who == Reactions.ME) ownJid.ifBlank { "me" } else who, person.first, Modifier.padding(end = 12.dp).size(40.dp))
                            Column(Modifier.weight(1f)) {
                                Text(person.first, style = MaterialTheme.typography.bodyLarge)
                                if (person.second.isNotBlank()) Text(person.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(emoji, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    items(counted.size) { i ->
                        val (who, emoji) = counted[i]
                        val n = who.drop(1).toIntOrNull() ?: 1
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (n == 1) "1 person" else "$n people", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Text(emoji, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
