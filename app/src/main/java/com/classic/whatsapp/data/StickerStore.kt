package com.classic.whatsapp.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import java.io.File
import java.util.UUID

/**
 * "My stickers": WebP stickers kept only on this device (files/stickers/). New ones are made from any picture
 * (fitted into a transparent 512x512 canvas, the size WhatsApp stickers use) or saved from stickers others sent.
 */
class StickerStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "stickers").apply { mkdirs() }

    fun list(): List<File> =
        (dir.listFiles { f -> f.extension == "webp" } ?: emptyArray()).sortedByDescending { it.lastModified() }

    /** Makes a sticker from a picked picture; null when it cannot be read. */
    fun createFromImage(uri: Uri): File? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 1536 || bounds.outHeight / sample > 1536) sample *= 2
        val src = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val scale = minOf(SIZE.toFloat() / src.width, SIZE.toFloat() / src.height)
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        Canvas(out).drawBitmap(scaled, ((SIZE - w) / 2).toFloat(), ((SIZE - h) / 2).toFloat(), null)
        val file = File(dir, UUID.randomUUID().toString() + ".webp")
        file.outputStream().use { o ->
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP
            out.compress(format, 90, o)
        }
        // WhatsApp refuses stickers above 100 KB: fall back to lossy WebP when the lossless one is too big.
        if (file.length() > MAX_BYTES) {
            file.outputStream().use { o ->
                @Suppress("DEPRECATION")
                val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                out.compress(format, 80, o)
            }
        }
        file
    } catch (e: Exception) {
        null
    }

    /** Keeps a copy of a sticker file (e.g. one somebody sent). */
    fun add(src: File): File? = try {
        val dest = File(dir, UUID.randomUUID().toString() + ".webp")
        src.copyTo(dest, overwrite = true)
        dest
    } catch (e: Exception) {
        null
    }

    fun delete(f: File) {
        f.delete()
    }

    private companion object {
        const val SIZE = 512
        const val MAX_BYTES = 100 * 1024
    }
}
