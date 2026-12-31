package com.classic.whatsapp.ui.contactinfo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import android.widget.Toast
import com.classic.whatsapp.messaging.BusinessProfileInfo
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.ui.Avatar
import com.classic.whatsapp.ui.PhotoViewerDialog
import com.classic.whatsapp.ui.contacts.ContactDialog
import com.classic.whatsapp.R
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch

/**
 * "Contact info" for another person: large photo, name, number, About, a Message action and Edit.
 * Edit only changes the local address book entry (name + number); it cannot change the person's real profile.
 */
@Composable
fun ContactInfoScreen(
    jid: String,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onOpenGallery: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onChatDeleted: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val repo = app.repo
    val avatars = app.avatars
    val scope = rememberCoroutineScope()

    val isPn = jid.substringAfter('@', "") == "s.whatsapp.net"
    // Contacts addressed by an anonymous id (@lid) have no number in their id: it is only known from group member lists.
    val number = if (isPn) jid.substringBefore('@').substringBefore(':') else avatars.phoneOf(jid).orEmpty()
    val username = avatars.usernameOf(jid)
    val pnJid = if (number.isNotBlank()) "$number@s.whatsapp.net" else jid

    val chat by androidx.compose.runtime.remember(jid) { repo.chat(jid) }.collectAsState(initial = null)
    val saved by repo.savedContacts.collectAsState(initial = emptyList())
    val savedEntry = saved.firstOrNull { it.jid == pnJid }
    val name = savedEntry?.name
        ?: chat?.displayTitle?.takeIf { it.isNotBlank() }
        ?: if (number.isNotBlank()) "+$number" else "Unknown"

    var about by remember(jid) { mutableStateOf(avatars.cachedAbout(jid)) }
    var aboutLoaded by remember(jid) { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf(false) }

    var business by remember(jid) { mutableStateOf<BusinessProfileInfo?>(null) }
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copy: (String, String) -> Unit = { label, text ->
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(ctx, "$label copied", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(jid) {
        avatars.loadFull(jid)
        about = avatars.loadAbout(jid)
        aboutLoaded = true
    }
    // Business accounts publish a profile (description, hours, links...); personal accounts have none.
    LaunchedEffect(pnJid) {
        business = try {
            app.messaging.businessProfile(pnJid)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    val chatId = repo.resolveChat(jid)
    val startCall = com.classic.whatsapp.calls.rememberCallStarter()
    val messages by androidx.compose.runtime.remember(chatId) { repo.messages(chatId) }.collectAsState(initial = emptyList())
    val shared = remember(messages) { messages.count { galleryKind(it) != null } }
    var sharing by remember { mutableStateOf(false) }
    var muting by remember { mutableStateOf(false) }
    val muted = (chat?.mutedUntil ?: 0L) > System.currentTimeMillis()

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(jid, name, Modifier.size(160.dp).clickable { photo = true }, MaterialTheme.typography.displayLarge, full = true)
            Text(name, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp))
            Text(
                if (number.isNotBlank()) "+$number" else "Number hidden by WhatsApp",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable(enabled = number.isNotBlank()) { copy("Phone number", "+$number") }.padding(4.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp)) {
            ProfileAction(R.drawable.ic_call, "Voice") { startCall(pnJid, name, false, false) }
            ProfileAction(R.drawable.ic_videocam, "Video") { startCall(pnJid, name, true, false) }
            ProfileAction(R.drawable.ic_chat, "Message") { onMessage(chatId) }
            ProfileAction(R.drawable.ic_share, "Share", enabled = number.isNotBlank()) { sharing = true }
            ProfileAction(if (muted) R.drawable.ic_notifications_off else R.drawable.ic_notifications, if (muted) "Muted" else "Notify") {
                when {
                    chat == null -> Toast.makeText(ctx, "No chat with this person yet", Toast.LENGTH_SHORT).show()
                    muted -> scope.launch { repo.setMuted(chatId, 0L) }
                    else -> muting = true
                }
            }
            ProfileAction(
                if (savedEntry == null) R.drawable.ic_person_add else R.drawable.ic_edit,
                if (savedEntry == null) "Add" else "Edit",
                enabled = number.isNotBlank(),
            ) { editing = true }
        }
        HorizontalDivider()
        InfoRow(
            icon = { Icon(Icons.Default.Info, contentDescription = null) },
            label = "About",
            value = about?.takeIf { it.isNotBlank() } ?: if (aboutLoaded) "Not available" else "…",
        )
        if (!username.isNullOrBlank()) {
            InfoRow(
                icon = { Icon(Icons.Default.Person, contentDescription = null) },
                label = "Username",
                value = "@$username",
                onClick = { copy("Username", "@$username") },
            )
        }
        business?.let { b -> BusinessSection(b, copy) }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().clickable { onOpenGallery(chatId) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Media, links and docs", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("$shared  ›", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
        CommonGroups(listOf(jid, pnJid).distinct(), onOpenChat)
        HorizontalDivider()
        DangerRows(chatId, pnJid, if (number.isNotBlank()) "+$number" else name, name, onChatDeleted)
    }

    if (sharing) ShareContactDialog(name, number) { sharing = false }
    if (muting) com.classic.whatsapp.ui.MuteDialog(listOf(chatId), onDismiss = { muting = false })

    if (photo) PhotoViewerDialog(jid, name, onDismiss = { photo = false })

    if (editing) {
        ContactDialog(
            initial = savedEntry,
            prefillName = name.takeIf { !it.startsWith("+") }.orEmpty(),
            prefillDigits = number,
            onDismiss = { editing = false },
            onSave = { newName, digits ->
                editing = false
                scope.launch { repo.saveContact(newName, digits, oldJid = savedEntry?.jid, fromChat = jid.takeIf { it.endsWith("@lid") }) }
            },
            onDelete = savedEntry?.let { c ->
                val delete: () -> Unit = {
                    editing = false
                    scope.launch { repo.deleteContact(c.jid) }
                }
                delete
            },
        )
    }
}

@Composable
private fun InfoRow(icon: @Composable () -> Unit, label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(40.dp).padding(top = 2.dp)) { icon() }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge)
            if (onClick != null) Text("Tap to copy", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
