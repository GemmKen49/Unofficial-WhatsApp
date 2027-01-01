package com.classic.whatsapp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import com.classic.whatsapp.ClassicApp

private val MENTION = Regex("@(\\d{5,}|all\\b)")

/** A one-line preview with "@number" shown as a named pill. Display only. */
@Composable
fun MentionPreview(text: String, style: TextStyle) {
    val repo = (LocalContext.current.applicationContext as ClassicApp).repo
    val shown by produceState(text to emptyList<Pair<String, String?>>(), text) {
        val pills = mutableListOf<Pair<String, String?>>()
        var out = text
        for (hit in MENTION.findAll(text).map { it.groupValues[1] }.distinct().sortedByDescending { it.length }) {
            val name = if (hit == "all") "all" else repo.mentionName(hit)
            out = out.replace("@$hit", "@$name")
            pills += "@$name" to null
        }
        value = out to pills
    }
    LinkTextPlain(shown.first, shown.second, maxLines = 1, style = style)
}
