package com.classic.whatsapp.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.Drafts
import com.classic.whatsapp.data.ShareRequest
import com.classic.whatsapp.messaging.InviteTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface WaLink {
    data class Send(val phone: String, val text: String) : WaLink
    data class Invite(val code: String, val channel: Boolean) : WaLink
}

private fun parseLink(raw: String): WaLink? {
    val uri = Uri.parse(raw)
    if (!uri.isHierarchical) return null
    val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
    val path = uri.pathSegments
    fun send(phone: String?): WaLink? {
        val digits = phone.orEmpty().filter { it.isDigit() }
        val text = uri.getQueryParameter("text").orEmpty()
        return if (digits.isEmpty() && text.isEmpty()) null else WaLink.Send(digits, text)
    }
    return when {
        uri.scheme == "whatsapp" && host == "send" -> send(uri.getQueryParameter("phone"))
        uri.scheme == "whatsapp" && host == "chat" -> uri.getQueryParameter("code")?.let { WaLink.Invite(it, false) }
        host == "api.whatsapp.com" && path.firstOrNull() == "send" -> send(uri.getQueryParameter("phone"))
        host == "wa.me" && path.isEmpty() -> send(null)
        host == "wa.me" && path.size == 1 && path[0].removePrefix("+").all { it.isDigit() } -> send(path[0])
        host == "chat.whatsapp.com" && path.isNotEmpty() -> WaLink.Invite(path.last(), false)
        host == "whatsapp.com" && path.size >= 2 && path[0] == "channel" -> WaLink.Invite(path[1], true)
        else -> null
    }
}

/** Handles the link the app was opened with: a chat with a number, or joining a group / following a channel. */
@Composable
fun WhatsAppLinkHost(onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val request by app.linkRequest.collectAsState()
    val link = remember(request) { request?.let { parseLink(it) } }

    fun done() {
        app.linkRequest.value = null
    }

    fun toast(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

    LaunchedEffect(request) {
        val raw = request ?: return@LaunchedEffect
        val parsed = parseLink(raw)
        if (parsed == null) {
            toast("This kind of WhatsApp link is not supported")
            done()
        } else if (parsed is WaLink.Send) {
            if (parsed.phone.isEmpty()) {
                app.pendingShare.value = ShareRequest(emptyList(), parsed.text) // pick a chat for the text
            } else {
                val chatId = app.repo.createChat(parsed.phone)
                if (parsed.text.isNotEmpty()) {
                    // Only prepared, never sent; an existing draft is kept.
                    val old = Drafts.load(ctx, chatId)
                    val text = if (old.text.isBlank()) parsed.text else old.text + "\n" + parsed.text
                    Drafts.save(ctx, chatId, text, old.files, old.captions)
                }
                onOpen(chatId)
            }
            done()
        }
    }

    val invite = link as? WaLink.Invite ?: return
    var target by remember(invite) { mutableStateOf<InviteTarget?>(null) }
    var failure by remember(invite) { mutableStateOf<String?>(null) }
    var joining by remember(invite) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(invite) {
        // The connection may still be coming up when the app was started by the link.
        repeat(8) { attempt ->
            try {
                target = app.repo.inviteInfo(invite.code, invite.channel)
                return@LaunchedEffect
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 7) failure = e.message ?: "Could not open the link"
                else delay(2_000)
            }
        }
    }
    val found = target
    val verb = if (invite.channel) "Follow" else "Join"
    AlertDialog(
        onDismissRequest = { done() },
        title = { Text(found?.name?.ifBlank { null } ?: if (invite.channel) "Channel" else "Group") },
        text = {
            Text(
                failure ?: found?.let { "${it.members} ${if (invite.channel) "followers" else "members"}" } ?: "Looking up the link…",
            )
        },
        confirmButton = {
            if (found != null) TextButton(enabled = !joining, onClick = {
                joining = true
                scope.launch {
                    try {
                        if (app.repo.acceptInvite(invite.code, found, invite.channel)) onOpen(found.jid)
                        else toast("Request sent; an admin has to approve it")
                        done()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure = e.message ?: "That did not work"
                        joining = false
                    }
                }
            }) { Text(verb) }
        },
        dismissButton = { TextButton(onClick = { done() }) { Text("Cancel") } },
    )
}
