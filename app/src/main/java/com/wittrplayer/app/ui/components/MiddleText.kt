package com.wittrplayer.app.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

/**
 * A name or title. One that is too long is shortened in the middle, so that its ending stays visible: the names of books, parts and
 * episodes of a series often differ only there. A screen reader gets the whole text.
 *
 * @param wholeWords on more than one line: a line ends only between two words, see [WholeWords]
 * @param shrinkTo with [wholeWords]: how small the text may get, as a part of its size, before a word that is too long for the line
 *                 is shortened. A title of one word such as "Downloads" then stays whole beside the buttons of a narrow phone
 */
@Composable
fun MiddleText(
    text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified, maxLines: Int = 1,
    wholeWords: Boolean = false, shrinkTo: Float = 1f
) {
    if (maxLines == 1) {
        Text(text, modifier, color = color, style = style, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        return
    }
    MeasuredText(text, modifier, style, color) { width, measure ->
        val sizes = WholeWords.sizes(shrinkTo)
        val longest = WholeWords.longestWord(text)
        val size = if (!wholeWords) 1f else sizes.firstOrNull { measure(longest, it, 1, false).size.width <= width } ?: sizes.last()
        MiddleCut.fit(text, maxLines) { candidate ->
            if (!wholeWords) measure(candidate, size, maxLines, false)
            else WholeWords.fit(candidate, { measure(it, size, maxLines, false) }) { measure(it, size, 1, false).size.width <= width }
        }
    }
}

/**
 * A title that goes on at the next line only between two words, on at most [maxLines] lines. What is left over ends with an ellipsis,
 * and a single word that is too long for the line is shortened with one. A screen reader gets the whole text.
 */
@Composable
fun WholeWordText(
    text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified, maxLines: Int = 1
) = MeasuredText(text, modifier, style, color) { width, measure ->
    WholeWords.fit(text, { measure(it, 1f, maxLines, true) }) { measure(it, 1f, 1, false).size.width <= width }
}

/**
 * Draws what [fit] makes of [text] for the width it gets. `measure` lays out a text at a part of its size, on so many lines, with an
 * ellipsis at the end or without.
 */
@Composable
private fun MeasuredText(
    text: String, modifier: Modifier, style: TextStyle, color: Color,
    fit: (width: Int, measure: (String, Float, Int, Boolean) -> TextLayoutResult) -> TextLayoutResult
) {
    val measurer = rememberTextMeasurer()
    val merged = style.merge(color = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } })
    var shown by remember { mutableStateOf<TextLayoutResult?>(null) }
    Layout(
        content = {},
        modifier = modifier
            // As a Text does: the layout that is drawn, for a screen reader and for tests
            .semantics { this.text = AnnotatedString(text); getTextLayoutResult { results -> shown?.let { results.add(it) } != null } }
            .drawBehind { shown?.let { drawText(it) } },
        measurePolicy = object : MeasurePolicy {
            // The least a row has to leave it: its longest word. Otherwise the whole text on one line would count
            override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
                measurer.measure(WholeWords.longestWord(text), merged, maxLines = 1, softWrap = false).size.width

            override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
                // A centred text takes the whole width, or it would stand at the start
                val minWidth = if (merged.textAlign == TextAlign.Center && constraints.hasBoundedWidth) constraints.maxWidth else 0
                val result = fit(constraints.maxWidth) { candidate, size, lines, endsWithEllipsis ->
                    val sized = if (size == 1f) merged else merged.copy(fontSize = merged.fontSize * size, lineHeight = merged.lineHeight * size)
                    measurer.measure(
                        candidate, sized, maxLines = lines, softWrap = lines > 1 || endsWithEllipsis,
                        overflow = if (endsWithEllipsis) TextOverflow.Ellipsis else TextOverflow.Clip,
                        constraints = if (lines == 1 && !endsWithEllipsis) Constraints() else Constraints(minWidth = minWidth, maxWidth = constraints.maxWidth)
                    )
                }
                shown = result
                return layout(result.size.width.coerceIn(constraints.minWidth, constraints.maxWidth), result.size.height.coerceAtLeast(constraints.minHeight)) {}
            }
        }
    )
}

/** Lines that end only between two words. */
internal object WholeWords {
    private const val PASSES = 8   // one word is put right in each

    /** From the full size down to [smallest], in steps of a tenth. */
    fun sizes(smallest: Float): List<Float> = generateSequence(1f) { it - 0.1f }.takeWhile { it > smallest + 0.01f }.toList() + smallest.coerceAtMost(1f)

    fun longestWord(text: String): String = text.split(Regex("\\s+")).maxByOrNull { it.length }.orEmpty()

    /** Where a line of [lineEnds] stops inside a word of [text]: between two letters or digits. -1 when none does. */
    fun breakInWord(text: String, lineEnds: List<Int>): Int =
        lineEnds.dropLast(1).firstOrNull { it in 1 until text.length && text[it - 1].isLetterOrDigit() && text[it].isLetterOrDigit() } ?: -1

    /** [text] with the word at [at] cut to its longest beginning that [fits] on a line together with an ellipsis. */
    fun shorten(text: String, at: Int, fits: (String) -> Boolean): String {
        val start = text.take(at).indexOfLast { it.isWhitespace() } + 1
        val end = (at until text.length).firstOrNull { text[it].isWhitespace() } ?: text.length
        val word = text.substring(start, end)
        var kept = 1
        var low = 1
        var high = word.length - 1
        while (low <= high) {
            val middle = (low + high) / 2
            if (fits(word.take(middle) + "…")) { kept = middle; low = middle + 1 } else high = middle - 1
        }
        return text.substring(0, start) + word.take(kept) + "…" + text.substring(end)
    }

    /** [text] as [measure] lays it out once every word that a line would break has been shortened until it [fitsLine]. */
    fun fit(text: String, measure: (String) -> TextLayoutResult, fitsLine: (String) -> Boolean): TextLayoutResult {
        var shown = text
        var result = measure(shown)
        repeat(PASSES) {
            val at = breakInWord(shown, (0 until result.lineCount).map { result.getLineEnd(it) })
            if (at < 0) return result
            shown = shorten(shown, at, fitsLine)
            result = measure(shown)
        }
        return result
    }
}

internal object MiddleCut {
    private const val LONGEST = 600   // nothing longer fits on a few lines, and measuring costs time

    /** [text] with [kept] of its characters, half from each end. */
    fun cut(text: String, kept: Int): String {
        if (kept >= text.length) return text
        val end = kept / 2
        return text.take(kept - end).trimEnd() + "…" + text.takeLast(end).trimStart()
    }

    /** The longest form of [text] that [measure] finds to fit. */
    fun fit(text: String, maxLines: Int, measure: (String) -> TextLayoutResult): TextLayoutResult {
        val whole = measure(text.take(LONGEST).let { if (it.length < text.length) cut(text, LONGEST) else it })
        if (!whole.overflows(maxLines)) return whole
        var low = 2
        var high = minOf(text.length, LONGEST) - 1
        var best = measure(cut(text, low))
        while (low <= high) {
            val middle = (low + high) / 2
            val result = measure(cut(text, middle))
            if (result.overflows(maxLines)) high = middle - 1 else { best = result; low = middle + 1 }
        }
        return best
    }

    private fun TextLayoutResult.overflows(maxLines: Int) = hasVisualOverflow || lineCount > maxLines
}
