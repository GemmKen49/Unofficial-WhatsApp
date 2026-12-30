package com.classic.whatsapp.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _readReceipts = MutableStateFlow(prefs.getBoolean("read_receipts", true))
    val sendReadReceipts: StateFlow<Boolean> = _readReceipts.asStateFlow()

    private val _autoImages = MutableStateFlow(prefs.getBoolean("auto_images", true))
    val autoDownloadImages: StateFlow<Boolean> = _autoImages.asStateFlow()

    /** Last display name / About text set from this app (the current server values are not read back). */
    private val _profileName = MutableStateFlow(prefs.getString("profile_name", "") ?: "")
    val profileName: StateFlow<String> = _profileName.asStateFlow()
    private val _profileAbout = MutableStateFlow(prefs.getString("profile_about", "") ?: "")
    val profileAbout: StateFlow<String> = _profileAbout.asStateFlow()

    fun setProfileName(v: String) {
        prefs.edit().putString("profile_name", v).apply()
        _profileName.value = v
    }

    fun setProfileAbout(v: String) {
        prefs.edit().putString("profile_about", v).apply()
        _profileAbout.value = v
    }

    fun clearProfile() {
        prefs.edit().remove("profile_name").remove("profile_about").apply()
        _profileName.value = ""
        _profileAbout.value = ""
    }

    fun setAutoDownloadImages(value: Boolean) {
        prefs.edit().putBoolean("auto_images", value).apply()
        _autoImages.value = value
    }

    fun setSendReadReceipts(value: Boolean) {
        prefs.edit().putBoolean("read_receipts", value).apply()
        _readReceipts.value = value
    }

    /** Show the message text in notifications (off = only "New message" under the chat name). */
    private val _notifPreviews = MutableStateFlow(prefs.getBoolean("notif_previews", true))
    val notificationPreviews: StateFlow<Boolean> = _notifPreviews.asStateFlow()

    fun setNotificationPreviews(value: Boolean) {
        prefs.edit().putBoolean("notif_previews", value).apply()
        _notifPreviews.value = value
    }

    /** Multiplier on the system font size inside the app (0.85 - 1.3). */
    private val _fontScale = MutableStateFlow(prefs.getFloat("font_scale", 1f))
    val fontScale: StateFlow<Float> = _fontScale.asStateFlow()

    fun setFontScale(value: Float) {
        prefs.edit().putFloat("font_scale", value).apply()
        _fontScale.value = value
    }

    /** 0 = follow the system, 1 = light, 2 = dark. */
    private val _themeMode = MutableStateFlow(prefs.getInt("theme_mode", 0))
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    fun setThemeMode(value: Int) {
        prefs.edit().putInt("theme_mode", value).apply()
        _themeMode.value = value
    }

    /** Chats pinned to the top of the chat list. Local only: WhatsApp is not told. */
    private val _pinnedChats = MutableStateFlow(prefs.getStringSet("pinned_chats", emptySet())?.toSet() ?: emptySet())
    val pinnedChats: StateFlow<Set<String>> = _pinnedChats.asStateFlow()

    fun setPinned(chatIds: Collection<String>, pinned: Boolean) {
        val next = if (pinned) _pinnedChats.value + chatIds else _pinnedChats.value - chatIds.toSet()
        prefs.edit().putStringSet("pinned_chats", next).apply()
        _pinnedChats.value = next
    }

    /** Play GIFs and animated stickers in chats on their own (off = a still picture, tap to play). */
    private val _autoplayAnimations = MutableStateFlow(prefs.getBoolean("autoplay_animations", true))
    val autoplayAnimations: StateFlow<Boolean> = _autoplayAnimations.asStateFlow()

    fun setAutoplayAnimations(value: Boolean) {
        prefs.edit().putBoolean("autoplay_animations", value).apply()
        _autoplayAnimations.value = value
    }

    /** A quiet notification when somebody posts a status. */
    private val _notifyStatuses = MutableStateFlow(prefs.getBoolean("notify_statuses", true))
    val notifyStatuses: StateFlow<Boolean> = _notifyStatuses.asStateFlow()

    fun setNotifyStatuses(value: Boolean) {
        prefs.edit().putBoolean("notify_statuses", value).apply()
        _notifyStatuses.value = value
    }

    /** "Keep my About": the text is set again every day, because WhatsApp now lets an About expire. */
    private val _aboutKeep = MutableStateFlow(prefs.getBoolean("about_keep", false))
    val aboutKeep: StateFlow<Boolean> = _aboutKeep.asStateFlow()
    private val _aboutKeepText = MutableStateFlow(prefs.getString("about_keep_text", "") ?: "")
    val aboutKeepText: StateFlow<String> = _aboutKeepText.asStateFlow()
    var aboutKeepLastSet: Long
        get() = prefs.getLong("about_keep_last", 0L)
        set(v) { prefs.edit().putLong("about_keep_last", v).apply() }

    fun setAboutKeep(enabled: Boolean, text: String) {
        prefs.edit().putBoolean("about_keep", enabled).putString("about_keep_text", text).putLong("about_keep_last", 0L).apply()
        _aboutKeep.value = enabled
        _aboutKeepText.value = text
    }
}
