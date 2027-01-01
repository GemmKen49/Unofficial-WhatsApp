package com.classic.whatsapp.navigation

import android.net.Uri
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.R
import kotlinx.coroutines.launch
import com.classic.whatsapp.ui.chats.ChatsScreen
import com.classic.whatsapp.ui.communities.ChannelScreen
import com.classic.whatsapp.ui.communities.ChannelInfoScreen
import com.classic.whatsapp.ui.contactinfo.ContactInfoScreen
import com.classic.whatsapp.ui.group.GroupInfoScreen
import com.classic.whatsapp.ui.contacts.ContactsScreen
import com.classic.whatsapp.ui.profile.ProfileScreen
import com.classic.whatsapp.ui.communities.CommunitiesScreen
import com.classic.whatsapp.ui.media.MediaViewerScreen
import com.classic.whatsapp.ui.conversation.ConversationScreen
import com.classic.whatsapp.ui.pairing.PairingScreen
import com.classic.whatsapp.ui.settings.PrivacyScreen
import com.classic.whatsapp.ui.settings.SettingsScreen
import com.classic.whatsapp.ui.settings.StorageScreen
import com.classic.whatsapp.ui.share.ShareScreen
import com.classic.whatsapp.ui.status.StatusViewerScreen

private const val CHATS = "chats"
private const val SETTINGS = "settings"
private const val CALLS = "calls"
private const val PRIVACY = "privacy"
private const val STORAGE = "storage"
private const val CHAT = "chat/{id}"
private const val SHARE = "share"
private const val COMMUNITIES = "communities"
private const val CHANNEL = "channel/{id}"
private const val CONTACTS = "contacts"
private const val PROFILE = "profile"
private const val HIDDEN = "hidden"
private const val CONTACT_INFO = "contact/{id}"
private const val GROUP_INFO = "group/{id}"
private const val COMMUNITY_INFO = "community/{id}"
private const val CHANNEL_INFO = "channelinfo/{id}"
private const val STATUS_VIEW = "status/{id}"
private const val MEDIA = "media/{chatId}/{id}"
private const val GALLERY = "gallery/{id}"

/** Fast horizontal slide (Discord style) for opening/closing a conversation. */
private const val SLIDE_MS = 170
private fun isOverlay(route: String?) = route == CHAT || route == SHARE || route == STATUS_VIEW || route == MEDIA || route == GALLERY || route == CHANNEL || route == CONTACTS || route == SETTINGS || route == PRIVACY || route == STORAGE || route == HIDDEN || route == CONTACT_INFO || route == GROUP_INFO || route == COMMUNITY_INFO || route == CHANNEL_INFO

private enum class Tab(val route: String, val label: String) {
    Calls(CALLS, "Calls"),
    Chats(CHATS, "Chats"),
    Communities(COMMUNITIES, "Communities"),
    Profile(PROFILE, "Profile"),
}

@Composable
fun AppRoot() {
    val app = LocalContext.current.applicationContext as ClassicApp
    val linked by app.session.linked.collectAsState()
    if (linked) {
        Box(Modifier.fillMaxSize()) {
            MainScaffold()
            com.classic.whatsapp.calls.CallScreen()
        }
    } else {
        PairingScreen()
    }
}

@Composable
private fun MainScaffold() {
    val app = LocalContext.current.applicationContext as ClassicApp
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val request by app.openRequest.collectAsState()
    val share by app.pendingShare.collectAsState()
    val scope = rememberCoroutineScope()

    // Notification tap -> open that conversation.
    LaunchedEffect(request) {
        request?.let {
            val dest = if (it.endsWith("@newsletter")) "channel" else "chat"
            nav.navigate("$dest/${Uri.encode(it)}") { launchSingleTop = true }
            app.openRequest.value = null
        }
    }

    // Another app shared something with us -> choose a chat first.
    LaunchedEffect(share) {
        val s = share
        if (s != null && s.target == null) nav.navigate(SHARE) { launchSingleTop = true }
    }

    // The bar is part of each tab screen (not a layer of its own), so it slides together with it and a chat opening
    // covers both. This also keeps every screen the same size for the whole transition.
    val bottomBar: @Composable (Tab) -> Unit = { current ->
        NavigationBar {
            Tab.entries.forEach { t ->
                NavigationBarItem(
                    selected = current == t,
                    onClick = {
                        nav.navigate(t.route) {
                            popUpTo(nav.graph.startDestinationId) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    icon = {
                        when (t) {
                            Tab.Calls -> Icon(Icons.Default.Call, contentDescription = null)
                            Tab.Chats -> Icon(Icons.Default.MailOutline, contentDescription = null)
                            Tab.Communities -> Icon(painterResource(R.drawable.ic_communities), contentDescription = null)
                            Tab.Profile -> Icon(Icons.Default.Person, contentDescription = null)
                        }
                    },
                    label = { Text(t.label) },
                )
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        NavHost(
            nav,
            startDestination = CHATS,
            enterTransition = {
                if (isOverlay(targetState.destination.route)) slideInHorizontally(tween(SLIDE_MS)) { it }
                else EnterTransition.None
            },
            exitTransition = {
                if (isOverlay(targetState.destination.route)) slideOutHorizontally(tween(SLIDE_MS)) { -it / 4 }
                else ExitTransition.None
            },
            popEnterTransition = {
                if (isOverlay(initialState.destination.route)) slideInHorizontally(tween(SLIDE_MS)) { -it / 4 }
                else EnterTransition.None
            },
            popExitTransition = {
                if (isOverlay(initialState.destination.route)) slideOutHorizontally(tween(SLIDE_MS)) { it }
                else ExitTransition.None
            },
        ) {
            composable(CHATS) {
                // The bar handles the bottom inset itself, so only the top and the sides are applied here.
                TopInsets {
                    ChatsScreen(
                        bottomBar = { bottomBar(Tab.Chats) },
                        onOpen = { id -> nav.navigate("chat/${Uri.encode(id)}") },
                        onStatus = { id -> nav.navigate("status/${Uri.encode(id)}") },
                        onContacts = { nav.navigate(CONTACTS) },
                        onSettings = { nav.navigate(SETTINGS) },
                        onOpenInfo = { id -> nav.navigate("contact/${Uri.encode(id)}") },
                        onOpenGroup = { id -> nav.navigate("group/${Uri.encode(id)}") },
                    )
                }
            }
            composable(SETTINGS) {
                Opaque {
                    SettingsScreen(
                        onBack = { nav.popBackStack() },
                        onHidden = { nav.navigate(HIDDEN) },
                        onPrivacy = { nav.navigate(PRIVACY) },
                        onStorage = { nav.navigate(STORAGE) },
                    )
                }
            }
            composable(CALLS) { Tabbed({ bottomBar(Tab.Calls) }) { com.classic.whatsapp.ui.calls.CallsScreen() } }
            composable(PRIVACY) { Opaque { PrivacyScreen(onBack = { nav.popBackStack() }) } }
            composable(STORAGE) { Opaque { StorageScreen(onBack = { nav.popBackStack() }) } }
            composable(HIDDEN) {
                Opaque {
                    ChatsScreen(
                        onOpen = { id -> nav.navigate("chat/${Uri.encode(id)}") },
                        onStatus = {},
                        hiddenOnly = true,
                        onBack = { nav.popBackStack() },
                        onOpenInfo = { id -> nav.navigate("contact/${Uri.encode(id)}") },
                        onOpenGroup = { id -> nav.navigate("group/${Uri.encode(id)}") },
                    )
                }
            }
            composable(PROFILE) { Tabbed({ bottomBar(Tab.Profile) }) { ProfileScreen(onBack = {}, showBack = false) } }
            composable(CONTACTS) {
                Opaque {
                    ContactsScreen(
                        onBack = { nav.popBackStack() },
                        onOpenChat = { id -> nav.navigate("chat/${Uri.encode(id)}") { popUpTo(CONTACTS) { inclusive = true } } },
                        onOpenInfo = { id -> nav.navigate("contact/${Uri.encode(id)}") },
                    )
                }
            }
            composable(COMMUNITIES) {
                Tabbed({ bottomBar(Tab.Communities) }) {
                    CommunitiesScreen(
                        onOpenChat = { id -> nav.navigate("chat/${Uri.encode(id)}") },
                        onOpenChannel = { id -> nav.navigate("channel/${Uri.encode(id)}") },
                        onOpenCommunityInfo = { id -> nav.navigate("community/${Uri.encode(id)}") },
                    )
                }
            }
            composable(CHANNEL, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    val channelId = Uri.decode(entry.arguments?.getString("id").orEmpty())
                    ChannelScreen(
                        chatId = channelId,
                        onBack = { nav.popBackStack() },
                        onViewMedia = { mid -> nav.navigate("media/${Uri.encode(channelId)}/${Uri.encode(mid)}") },
                        onOpenInfo = { id -> nav.navigate("channelinfo/${Uri.encode(id)}") },
                    )
                }
            }
            composable(STATUS_VIEW, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    StatusViewerScreen(
                        senderId = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        onBack = { nav.popBackStack() },
                    )
                }
            }
            composable(SHARE) {
                Opaque { ShareScreen(
                    onChosen = { id ->
                        val s = app.pendingShare.value
                        if (s != null && s.forward.isNotEmpty()) {
                            // Forward: send every message now, each as its own forwarded message.
                            app.pendingShare.value = null
                            scope.launch { app.repo.forwardAll(id, s.forward) }
                        } else {
                            app.pendingShare.value = s?.copy(target = id)
                        }
                        nav.navigate("chat/${Uri.encode(id)}") {
                            popUpTo(SHARE) { inclusive = true }
                        }
                    },
                    onCancel = {
                        app.pendingShare.value = null
                        nav.popBackStack()
                    },
                ) }
            }
            composable(CHAT, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    ConversationScreen(
                        chatId = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        onBack = { nav.popBackStack() },
                        onViewMedia = { mid -> nav.navigate("media/${Uri.encode(entry.arguments?.getString("id").orEmpty())}/${Uri.encode(mid)}") },
                        onOpenInfo = { id -> nav.navigate("contact/${Uri.encode(id)}") },
                        onOpenGroup = { id -> nav.navigate("group/${Uri.encode(id)}") },
                        onOpenStatus = { poster -> nav.navigate("status/${Uri.encode(poster)}") },
                    )
                }
            }
            composable(GROUP_INFO, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    GroupInfoScreen(
                        groupId = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        onBack = { nav.popBackStack() },
                        onMessage = { id ->
                            // Came from that chat: go back to it rather than stacking a second copy.
                            val prev = nav.previousBackStackEntry
                            if (prev?.destination?.route == CHAT && Uri.decode(prev.arguments?.getString("id").orEmpty()) == id) nav.popBackStack()
                            else nav.navigate("chat/${Uri.encode(id)}") { popUpTo(GROUP_INFO) { inclusive = true } }
                        },
                        onOpenGallery = { id -> nav.navigate("gallery/${Uri.encode(id)}") },
                        onChatDeleted = { nav.popBackStack(CHATS, false) },
                        onOpenInfo = { id -> nav.navigate("contact/${Uri.encode(id)}") },
                        onLeft = { nav.popBackStack(CHAT, inclusive = true) },
                    )
                }
            }
            composable(COMMUNITY_INFO, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    GroupInfoScreen(
                        groupId = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        title = "Community info",
                        onChatDeleted = { nav.popBackStack(CHATS, false) },
                        onBack = { nav.popBackStack() },
                        onMessage = { id -> nav.navigate("chat/${Uri.encode(id)}") },
                        onOpenInfo = { id -> nav.navigate("contact/${Uri.encode(id)}") },
                        onLeft = { nav.popBackStack() },
                    )
                }
            }
            composable(CHANNEL_INFO, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    ChannelInfoScreen(
                        chatId = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        onBack = { nav.popBackStack() },
                    )
                }
            }
            composable(CONTACT_INFO, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                Opaque {
                    ContactInfoScreen(
                        jid = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        onBack = { nav.popBackStack() },
                        onOpenGallery = { id -> nav.navigate("gallery/${Uri.encode(id)}") },
                        onOpenChat = { id -> nav.navigate("chat/${Uri.encode(id)}") },
                        onChatDeleted = { nav.popBackStack(CHATS, false) },
                        onMessage = { id ->
                            // Came from a chat: just go back to it; otherwise open the chat.
                            val prev = nav.previousBackStackEntry?.destination?.route
                            if (prev == CHAT && Uri.decode(nav.previousBackStackEntry?.arguments?.getString("id").orEmpty()) == id) nav.popBackStack()
                            else nav.navigate("chat/${Uri.encode(id)}") { popUpTo(CONTACT_INFO) { inclusive = true } }
                        },
                    )
                }
            }
            composable(GALLERY, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                val chatId = Uri.decode(entry.arguments?.getString("id").orEmpty())
                Opaque {
                    com.classic.whatsapp.ui.contactinfo.ChatGalleryScreen(
                        chatId = chatId,
                        onBack = { nav.popBackStack() },
                        onOpenMedia = { msg -> nav.navigate("media/${Uri.encode(chatId)}/${Uri.encode(msg)}") },
                        onJump = { msg ->
                            com.classic.whatsapp.ui.conversation.ChatJump.target = chatId to msg
                            val kind = if (chatId.endsWith("@newsletter")) "channel" else "chat"
                            nav.navigate("$kind/${Uri.encode(chatId)}") { popUpTo(CHATS) }
                        },
                    )
                }
            }
            composable(
                MEDIA,
                arguments = listOf(
                    navArgument("chatId") { type = NavType.StringType },
                    navArgument("id") { type = NavType.StringType },
                ),
            ) { entry ->
                Opaque {
                    MediaViewerScreen(
                        chatId = Uri.decode(entry.arguments?.getString("chatId").orEmpty()),
                        messageId = Uri.decode(entry.arguments?.getString("id").orEmpty()),
                        onBack = { nav.popBackStack() },
                        onViewInChat = { msg ->
                            val chat = Uri.decode(entry.arguments?.getString("chatId").orEmpty())
                            com.classic.whatsapp.ui.conversation.ChatJump.target = chat to msg
                            val kind = if (chat.endsWith("@newsletter")) "channel" else "chat"
                            nav.navigate("$kind/${Uri.encode(chat)}") { popUpTo(CHATS) }
                        },
                    )
                }
            }
        }
    }

    com.classic.whatsapp.ui.WhatsAppLinkHost { id ->
        nav.navigate("${if (id.endsWith("@newsletter")) "channel" else "chat"}/${Uri.encode(id)}") { popUpTo(CHATS) }
    }

    com.classic.whatsapp.ui.PersonCardHost(
        onMessage = { id ->
            // Already in that chat (picture in its header): closing the popup is enough.
            val here = nav.currentBackStackEntry
            if (here?.destination?.route != CHAT || Uri.decode(here.arguments?.getString("id").orEmpty()) != id) {
                nav.navigate("chat/${Uri.encode(id)}")
            }
        },
        onInfo = { id -> nav.navigate((if (id.endsWith("@g.us")) "group/" else "contact/") + Uri.encode(id)) },
    )
}

/** A full screen without the navigation bar: kept clear of the system bars. */
@Composable
private fun Opaque(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) { content() }
    }
}

/** Status bar and side insets only, for a screen that draws the navigation bar at its bottom. */
@Composable
private fun TopInsets(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            content()
        }
    }
}

/** A tab screen with the navigation bar under it. */
@Composable
private fun Tabbed(bar: @Composable () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            // The bar (80 dp) and the system inset below it are already taken: the keyboard padding must not add them again.
            val below = 80.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .consumeWindowInsets(PaddingValues(bottom = below)),
            ) { content() }
            bar()
        }
    }
}
