package com.classic.whatsapp.data

/**
 * [title] if it really is a name. Only a number or an id standing in for a missing name does not count: symbols, emoji
 * and any script are names.
 */
fun realName(title: String?): String? {
    val t = title?.trim().orEmpty()
    if (t.isEmpty() || t.endsWith("@lid") || t.endsWith("@s.whatsapp.net")) return null
    val numberOnly = t.all { it.isDigit() || it in "+ -()" } && t.count { it.isDigit() } >= 5
    return if (numberOnly) null else t
}

/** Name, else "+number", else "@username", else "Unknown". */
fun AvatarStore.personLabel(jid: String, name: String?): String {
    realName(name)?.let { return it }
    val number = phoneOf(jid)?.takeIf { it.isNotBlank() }
        ?: if (jid.endsWith("@s.whatsapp.net")) jid.substringBefore('@').substringBefore(':') else ""
    if (number.isNotBlank()) return "+$number"
    return usernameOf(jid)?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "Unknown"
}
