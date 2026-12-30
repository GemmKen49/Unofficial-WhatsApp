package com.classic.whatsapp.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Unsent text and attachments (with their captions) per chat, kept until the chat's draft is cleared or sent.
 * Attachments live in the app cache, so a draft survives leaving the chat and restarting the app.
 */
object Drafts {
    class Draft(val text: String, val files: List<PendingFile>, val captions: Map<String, String>)

    private val EMPTY = Draft("", emptyList(), emptyMap())

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("drafts", Context.MODE_PRIVATE)

    fun load(ctx: Context, chatId: String): Draft {
        val raw = prefs(ctx).getString(chatId, null) ?: return EMPTY
        return try {
            val o = JSONObject(raw)
            val files = ArrayList<PendingFile>()
            val captions = HashMap<String, String>()
            val arr = o.optJSONArray("files") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val f = arr.getJSONObject(i)
                val path = f.getString("path")
                if (!File(path).exists()) continue // cache was cleared
                files += PendingFile(path, f.optString("name", "file"), f.optString("mime", "application/octet-stream"), f.optLong("size"))
                captions[path] = f.optString("caption")
            }
            Draft(o.optString("text"), files, captions)
        } catch (e: Exception) {
            EMPTY
        }
    }

    fun save(ctx: Context, chatId: String, text: String, files: List<PendingFile>, captions: Map<String, String>) {
        val p = prefs(ctx)
        if (text.isBlank() && files.isEmpty()) {
            p.edit().remove(chatId).apply()
            return
        }
        val arr = JSONArray()
        files.forEach {
            arr.put(JSONObject().put("path", it.path).put("name", it.name).put("mime", it.mime).put("size", it.size).put("caption", captions[it.path].orEmpty()))
        }
        p.edit().putString(chatId, JSONObject().put("text", text).put("files", arr).toString()).apply()
    }

    /** chatId -> draft text, for chats that currently have a draft (text or attachments). */
    fun all(ctx: Context): Map<String, String> = prefs(ctx).all.mapNotNull { (k, v) ->
        runCatching {
            val o = JSONObject(v as String)
            k to o.optString("text").ifBlank { "Attachment" }
        }.getOrNull()
    }.toMap()
}
