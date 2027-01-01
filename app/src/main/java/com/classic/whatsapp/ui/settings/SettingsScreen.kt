package com.classic.whatsapp.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import kotlinx.coroutines.launch

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onHidden: () -> Unit, onPrivacy: () -> Unit, onStorage: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val status by app.status.collectAsState()
    val scope = rememberCoroutineScope()
    val pm = ctx.getSystemService(PowerManager::class.java)
    var unrestricted by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        unrestricted = pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }
    var confirm by remember { mutableStateOf(false) }
    val readReceipts by app.settings.sendReadReceipts.collectAsState()
    val autoImages by app.settings.autoDownloadImages.collectAsState()
    val previews by app.settings.notificationPreviews.collectAsState()
    val autoplayAnim by app.settings.autoplayAnimations.collectAsState()
    var showDiag by remember { mutableStateOf(false) }
    val notifyStatuses by app.settings.notifyStatuses.collectAsState()
    val fontScale by app.settings.fontScale.collectAsState()
    val themeMode by app.settings.themeMode.collectAsState()

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }

        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Open WhatsApp links", style = MaterialTheme.typography.titleMedium)
                Text("In the next screen, tap \"Add link\" and tick the WhatsApp addresses.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = {
                ctx.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                        android.net.Uri.parse("package:${ctx.packageName}"),
                    ),
                )
            }) { Text("Set up") }
        }

        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Hidden chats", style = MaterialTheme.typography.titleMedium)
                Text("Chats you hid; they come back on their own with a new message.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onHidden) { Text("Open") }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Privacy", style = MaterialTheme.typography.titleMedium)
                Text("Last seen, profile photo, About, who can add you to groups.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onPrivacy) { Text("Open") }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Storage", style = MaterialTheme.typography.titleMedium)
                Text("Messages and media per chat, group, channel and community group.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onStorage) { Text("Open") }
        }

        Text("Notifications", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show message text", style = MaterialTheme.typography.bodyLarge)
                Text("Off: notifications only say \"New message\" under the chat name.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = previews, onCheckedChange = { app.settings.setNotificationPreviews(it) })
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Status updates", style = MaterialTheme.typography.bodyLarge)
                Text("A quiet notification when someone posts a status.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = notifyStatuses, onCheckedChange = { app.settings.setNotifyStatuses(it) })
        }
        TextButton(
            onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
                )
            },
        ) { Text("Sound, vibration and channels (system settings)") }

        Text("Chat display", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Autoplay GIFs and animated stickers", style = MaterialTheme.typography.bodyLarge)
                Text("Off: they show as a still picture; tap to play.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = autoplayAnim, onCheckedChange = { app.settings.setAutoplayAnimations(it) })
        }
        Text("Font size", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val sizes = listOf("Small" to 0.85f, "Default" to 1f, "Large" to 1.15f, "Huge" to 1.3f)
            sizes.forEachIndexed { i, (label, value) ->
                SegmentedButton(
                    selected = kotlin.math.abs(fontScale - value) < 0.01f,
                    onClick = { app.settings.setFontScale(value) },
                    shape = SegmentedButtonDefaults.itemShape(i, sizes.size),
                ) { Text(label, maxLines = 1) }
            }
        }
        Text("Theme", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val modes = listOf("System" to 0, "Light" to 1, "Dark" to 2)
            modes.forEachIndexed { i, (label, value) ->
                SegmentedButton(
                    selected = themeMode == value,
                    onClick = { app.settings.setThemeMode(value) },
                    shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                ) { Text(label) }
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
                Text("What the app asked the engine to send, with timings and errors.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { showDiag = true }) { Text("Open") }
        }
        if (showDiag) {
            val lines = remember { com.classic.whatsapp.data.DiagLog.snapshot() }
            AlertDialog(
                onDismissRequest = { showDiag = false },
                title = { Text("Diagnostics") },
                text = {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                            if (lines.isEmpty()) Text("Nothing logged yet.", style = MaterialTheme.typography.bodySmall)
                            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showDiag = false }) { Text("Close") } },
                dismissButton = { TextButton(onClick = { com.classic.whatsapp.data.DiagLog.clear(); showDiag = false }) { Text("Clear") } },
            )
        }

        Text("Connection", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp))
        Text(status, modifier = Modifier.padding(top = 4.dp))
        Text(
            "Linked as an Electron companion (unofficial client).",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )

        Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Send read receipts", style = MaterialTheme.typography.titleMedium)
                Text("Let people see when you have read their messages.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = readReceipts, onCheckedChange = { app.settings.setSendReadReceipts(it) })
        }

        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Auto-download images", style = MaterialTheme.typography.titleMedium)
                Text("Download received photos up to 8 MB automatically.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = autoImages, onCheckedChange = { app.settings.setAutoDownloadImages(it) })
        }

        Text("Background running", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp))
        Text(
            if (unrestricted) "Battery optimization: unrestricted" else "Battery optimization: on (messages may be delayed)",
            modifier = Modifier.padding(top = 4.dp),
        )
        if (!unrestricted) {
            Button(
                onClick = {
                    launcher.launch(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
                    )
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Allow unrestricted") }
        }

        Button(onClick = { confirm = true }, modifier = Modifier.padding(top = 32.dp)) {
            Text("Disconnect and clear everything")
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Clear session and chats?") },
            text = { Text("You will need to link again. Also remove this device in WhatsApp > Linked devices.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch { app.clearEverything() }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}
