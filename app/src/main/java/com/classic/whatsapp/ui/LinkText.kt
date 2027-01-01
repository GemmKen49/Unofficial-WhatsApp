package com.classic.whatsapp.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.withTimeoutOrNull

internal val urlRegex = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)
private val HttpsBlue = Color(0xFF4FA3FF)
private val HttpRed = Color(0xFFFF5252)
private const val TRAILING = ".,;:!?)]}'\""

/**
 * Text whose web links are tappable: https:// links are blue, http:// links red. A tap never opens anything directly:
 * it first asks for confirmation and shows the exact address. Links are never previewed or fetched. Taps outside a
 * link are not consumed, so the surrounding message still reacts to them.
 */
@Composable
fun LinkText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    /** Pieces of the text drawn in a pill (mentions), with the id a tap reports; null: highlighted but not tappable. */
    pills: List<Pair<String, String?>> = emptyList(),
    onPill: (String) -> Unit = {},
) {
    val pillColor = MaterialTheme.colorScheme.primary
    val pillTap by rememberUpdatedState(onPill)
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<String?>(null) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val annotated = remember(text, pills, pillColor) {
        buildAnnotatedString {
            var last = 0
            for (m in urlRegex.findAll(text)) {
                var end = m.range.last + 1
                while (end > m.range.first && text[end - 1] in TRAILING) end--
                if (end <= m.range.first) continue
                append(text.substring(last, m.range.first))
                val url = text.substring(m.range.first, end)
                val color = if (url.startsWith("https://", ignoreCase = true)) HttpsBlue else HttpRed
                val start = length
                append(url)
                addStyle(SpanStyle(color = color, textDecoration = TextDecoration.Underline), start, length)
                addStringAnnotation("URL", url, start, length)
                last = end
            }
            append(text.substring(last))
            val taken = mutableListOf<IntRange>()
            // Longest first, so "@Ann" never claims part of "@Anna".
            for ((piece, id) in pills.distinct().sortedByDescending { it.first.length }) {
                var at = text.indexOf(piece)
                while (at >= 0 && piece.isNotEmpty()) {
                    val range = at until at + piece.length
                    if (taken.none { it.first <= range.last && range.first <= it.last }) {
                        taken += range
                        addStyle(SpanStyle(color = pillColor, fontWeight = FontWeight.Medium), range.first, range.last + 1)
                        addStringAnnotation("PILL", id.orEmpty(), range.first, range.last + 1)
                    }
                    at = text.indexOf(piece, at + piece.length)
                }
            }
        }
    }

    Text(
        annotated,
        style = style,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = { layout = it; onTextLayout(it) },
        modifier = modifier.drawBehind {
            val l = layout ?: return@drawBehind
            val pad = 3.dp.toPx()
            val shown = l.layoutInput.text.length
            for (p in annotated.getStringAnnotations("PILL", 0, annotated.length)) {
                // One rounded box for each line the piece is on.
                (p.start until minOf(p.end, shown)).groupBy { l.getLineForOffset(it) }.forEach { (line, offsets) ->
                    if (line >= l.lineCount) return@forEach
                    val boxes = offsets.map { l.getBoundingBox(it) }
                    val left = boxes.minOf { it.left } - pad
                    val top = l.getLineTop(line)
                    val height = l.getLineBottom(line) - top
                    drawRoundRect(
                        pillColor.copy(alpha = 0.2f),
                        topLeft = Offset(left, top),
                        size = Size(boxes.maxOf { it.right } + pad - left, height),
                        cornerRadius = CornerRadius(height / 2f),
                    )
                }
            }
        }.pointerInput(annotated) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val offset = layout?.getOffsetForPosition(down.position)
                val url = offset?.let { o -> annotated.getStringAnnotations("URL", o, o).firstOrNull()?.item }
                val pill = offset?.let { o ->
                    // getOffsetForPosition snaps to the nearest letter: only count a touch that is really on it.
                    if (layout?.getBoundingBox(o.coerceAtMost((annotated.length - 1).coerceAtLeast(0)))?.inflate(8f)?.contains(down.position) != true) null
                    else annotated.getStringAnnotations("PILL", o, o + 1).firstOrNull()?.item?.takeIf { it.isNotEmpty() }
                }
                if (pill != null) {
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                    if (up != null) {
                        up.consume()
                        pillTap(pill)
                    }
                } else if (url != null) {
                    // A long press belongs to the message (menu), only a short tap opens the link dialog.
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                    if (up != null) {
                        up.consume()
                        pending = url
                    }
                }
            }
        },
    )

    pending?.let { url ->
        AlertDialog(
            onDismissRequest = { pending = null },
            text = {
                val linkColor = if (url.startsWith("https://", ignoreCase = true)) HttpsBlue else HttpRed
                Text(
                    buildAnnotatedString {
                        append("You're going to open this link:\n")
                        withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) { append(url) }
                        append("\nAre you sure to proceed?")
                    },
                )
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Back") } },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        // nothing can open it
                    }
                }) { Text("Proceed") }
            },
        )
    }
}

/** A short quoted line with mention pills. It takes no touches, so the box around it gets them all. */
@Composable
fun LinkTextPlain(
    text: String,
    pills: List<Pair<String, String?>>,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
    style: TextStyle? = null,
) {
    val color = MaterialTheme.colorScheme.primary
    val annotated = buildAnnotatedString {
        append(text)
        for ((piece, _) in pills) {
            var at = text.indexOf(piece)
            while (at >= 0) {
                addStyle(SpanStyle(color = color, background = color.copy(alpha = 0.2f), fontWeight = FontWeight.Medium), at, at + piece.length)
                at = text.indexOf(piece, at + piece.length)
            }
        }
    }
    Text(annotated, style = style ?: MaterialTheme.typography.bodySmall, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}
