package com.classic.whatsapp.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import kotlinx.coroutines.launch

private class PrivacyItem(val category: String, val title: String, val options: List<Pair<String, String>>)

private val everyoneContactsNobody = listOf("all" to "Everyone", "contacts" to "My contacts", "none" to "Nobody")

private val ITEMS = listOf(
    PrivacyItem("last", "Last seen", everyoneContactsNobody),
    PrivacyItem("profile", "Profile photo", everyoneContactsNobody),
    PrivacyItem("status", "About", everyoneContactsNobody),
    PrivacyItem("groupadd", "Groups (who can add me)", everyoneContactsNobody),
    // "Silence unknown callers" in the official app: calls from people outside your contacts do not ring.
    PrivacyItem("calladd", "Calls (who can call me)", listOf("all" to "Everyone", "known" to "Only my contacts")),
)

/** Last seen, profile photo, About and who may add me to groups: read from and written to the WhatsApp account. */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val scope = rememberCoroutineScope()
    var values by remember { mutableStateOf<Map<String, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<PrivacyItem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        error = null
        try {
            values = app.messaging.privacySettings()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load the privacy settings"
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Privacy", style = MaterialTheme.typography.titleLarge)
        }
        Text(
            "Who can see this about you. These are your WhatsApp account's settings and apply on all your devices.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        val current = values
        if (current == null) {
            if (error == null) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 24.dp))
                TextButton(onClick = { reload++ }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Retry") }
            }
        } else {
            ITEMS.forEach { item ->
                val raw = current[item.category]
                val label = item.options.firstOrNull { it.first == raw }?.second
                    ?: if (raw == "contact_blacklist") "My contacts except…" else raw ?: "Unknown"
                Column(
                    Modifier.fillMaxWidth().clickable(enabled = !busy && raw != null) { picking = item }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "\"My contacts except…\" is set in the official app; it can be replaced here but not edited.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
    }

    picking?.let { item ->
        val current = values?.get(item.category)
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(item.title) },
            text = {
                Column {
                    item.options.forEach { (value, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                picking = null
                                if (value == current) return@clickable
                                busy = true
                                scope.launch {
                                    try {
                                        app.messaging.setPrivacy(item.category, value)
                                        values = values.orEmpty() + (item.category to value)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        android.widget.Toast.makeText(ctx, e.message ?: "Could not change the setting", android.widget.Toast.LENGTH_LONG).show()
                                        reload++
                                    } finally {
                                        busy = false
                                    }
                                }
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = value == current, onClick = null)
                            Text(label, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } },
        )
    }
}
