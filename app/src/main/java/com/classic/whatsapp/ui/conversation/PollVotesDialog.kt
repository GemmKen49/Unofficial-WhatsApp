package com.classic.whatsapp.ui.conversation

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
    var rows by remember { mutableStateOf<List<List<String>>?>(null) }
    LaunchedEffect(m.messageId, m.pollResults) {
        rows = try {
            app.repo.pollVoters(m).map { ids -> ids.distinct().map { app.repo.callPeerName(it) } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            options.map { emptyList() }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Votes") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (m.pollHideNames) {
                    Text("The creator of this poll hides who voted.", style = MaterialTheme.typography.bodySmall)
                }
                options.forEachIndexed { i, option ->
                    val names = rows?.getOrNull(i).orEmpty()
                    val me = option in mine
                    val total = names.size + if (me) 1 else 0
                    Text(option, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    Text("$total vote${if (total == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall)
                    if (!m.pollHideNames) {
                        (listOfNotNull(if (me) "You" else null) + names).forEach { n ->
                            Text(n, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp, top = 2.dp))
                        }
                    }
                }
                if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
