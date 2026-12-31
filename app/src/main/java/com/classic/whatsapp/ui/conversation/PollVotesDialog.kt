package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.MessageEntity

/**
 * Who voted for what. When the poll was created with "hide voter names" only the numbers are shown, never the names
 * (the creator's choice is obeyed, also for polls created by someone else).
 */
@Composable
internal fun PollVotesDialog(m: MessageEntity, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val options = remember(m.pollOptions) { m.pollOptions.split('\n').filter { it.isNotEmpty() } }
    val mine = remember(m.pollMine) { m.pollMine.split('\n').filter { it.isNotEmpty() } }
    var rows by remember { mutableStateOf<List<List<Pair<String, String>>>?>(null) }
    var open by remember { mutableStateOf(emptySet<Int>()) } // every option starts collapsed
    LaunchedEffect(m.messageId, m.pollResults) {
        rows = try {
            app.repo.pollVoters(m).map { ids -> ids.distinct().map { it to app.repo.callPeerName(it) } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            options.map { emptyList() }
        }
    }
    InfoScreen("Poll votes", onDismiss) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (m.text.isNotBlank()) Text(m.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            if (m.pollHideNames) {
                Text("The creator of this poll hides who voted.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
            }
            options.forEachIndexed { i, option ->
                val voters = rows?.getOrNull(i).orEmpty()
                val me = option in mine
                val total = voters.size + if (me) 1 else 0
                val expandable = !m.pollHideNames && total > 0
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = expandable) { open = if (i in open) open - i else open + i }
                        .padding(16.dp),
                ) {
                    Text(
                        (if (!expandable) "" else if (i in open) "▾  " else "▸  ") + option,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text("$total vote${if (total == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium)
                }
                if (expandable && i in open) {
                    if (me) PersonLine("me", "You", null)
                    voters.forEach { (id, name) -> PersonLine(id, name, null) }
                }
            }
            if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        }
    }
}
