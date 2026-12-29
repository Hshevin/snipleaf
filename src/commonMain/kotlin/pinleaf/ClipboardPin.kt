package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.marki.ClipboardFormat.*
import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success
import kotlin.math.ceil

internal val pinLimits = ClipboardLimits(maxTextBytes = 32 * 1024, maxFiles = 48)
internal data class ClipboardPin(val image: RasterImage, val original: String? = null)

internal fun preferredFormat(types: Set<ClipboardFormat>) =
    listOf(IMAGE, FILES, TEXT, HTML).firstOrNull { it in types }

/** Each activation asks for just one representation. No fallback after a failed or withdrawn read. */
internal fun readPin(board: Clipboard, requested: ClipboardFormat?, active: () -> Boolean): ClipboardResult<ClipboardPin> {
    if (!active()) return Failure.CHANGED
    val format = requested ?: when (val offered = board.formats()) {
        is Failure -> return offered
        is Success -> preferredFormat(offered.value) ?: return Failure.EMPTY
    }
    if (format == IMAGE) return when (val image = board.readImage(active)) {
        is Failure -> image
        is Success -> Success(ClipboardPin(image.value))
    }
    val (title, text) = when (format) {
        FILES -> when (val files = board.readFiles(active)) {
            is Failure -> return files
            is Success -> "文件路径  ·  ${files.value.size} 项" to files.value.joinToString("\n")
        }
        TEXT, HTML -> when (val content = if (format == HTML) board.readHtml(active) else board.readText(active)) {
            is Failure -> return content
            is Success -> (if (format == HTML) "HTML 源码" else "文本") to content.value
        }
        IMAGE -> error("Image handled above")
    }
    return if (active()) textCard(title, text) else Failure.CHANGED
}

private const val FONT = 17.0
private const val LINE = 26
private const val MAX_WIDTH = 480.0
private const val MAX_ROWS = 48

// Prefer word or path boundaries. A single URL must wrap too. Never split a surrogate pair,
// combining sequence, variation selector, emoji modifier or either side of a joiner.
private fun String.boundary(i: Int): Boolean {
    if (i == length) return true
    val c = this[i]
    if (c.isLowSurrogate() || c == '\u200D' || this[i - 1] == '\u200D') return false
    if (c == '\uD83C' && i + 1 < length && this[i + 1] in '\uDFFB'..'\uDFFF') return false
    return c.category != CharCategory.NON_SPACING_MARK && c.category != CharCategory.COMBINING_SPACING_MARK &&
        c.category != CharCategory.ENCLOSING_MARK
}

internal fun wrapCard(raw: String, measure: (String) -> Double): List<String>? {
    val rows = mutableListOf<String>()
    for (line in raw.replace("\t", "    ").lineSequence()) {
        var start = 0
        do {
            if (rows.size == MAX_ROWS) return null
            if (line.isEmpty()) { rows += ""; break }
            // Limit measurement work even on huge runs of zero-width characters.
            val ends = (start + 1..minOf(start + 200, line.length)).filter { line.boundary(it) }
            var low = 0
            var high = ends.size
            while (low < high) {
                val mid = (low + high) / 2
                if (measure(line.substring(start, ends[mid])) <= MAX_WIDTH) low = mid + 1 else high = mid
            }
            if (low == 0) return null
            var end = ends[low - 1]
            if (end < line.length) {
                for (i in low - 1 downTo low / 2) {
                    val c = line[ends[i] - 1]
                    if (c.isWhitespace() || c in "/\\-") { end = ends[i]; break }
                }
            }
            rows += line.substring(start, end)
            start = end
        } while (start < line.length)
    }
    return rows
}

/** HTML and paths are inert glyphs. No parser, resource loading, or file inspection. */
internal fun textCard(title: String, text: String): ClipboardResult<ClipboardPin> {
    if (text.length > pinLimits.maxTextBytes) return Failure.TOO_LARGE
    if (text.isBlank()) return Failure.EMPTY
    var layout: List<String>? = null
    var width = 180
    offscreen(2, 2, 2.0) { canvas ->
        fun measure(line: String) = canvas.labelWidth(line, FONT, false) ?: line.length * FONT
        layout = wrapCard(text, ::measure)?.also {
            width = maxOf(width, ceil(it.maxOf(::measure)).toInt() + 44)
        }
    }.close()
    val rows = layout ?: return Failure.TOO_LARGE
    val height = 58 + LINE * rows.size
    val image = offscreen(width * 2, height * 2, 2.0) { c ->
        val paper = Rect(0.0, 0.0, width.toDouble(), height.toDouble())
        c.fill(paper, Rgba(251, 252, 249))
        c.circle(Pt(23.0, 24.0), 4.0, Rgba(23, 164, 123))
        c.text(title, Rect(34.0, 12.0, width - 50.0, 24.0), 12.0, Rgba(45, 102, 87), true, false)
        for ((index, row) in rows.withIndex()) {
            if (row.isNotEmpty()) c.text(row, Rect(19.0, 40.0 + LINE * index, width - 34.0, LINE.toDouble()),
                FONT, Rgba(27, 39, 43), false, false)
        }
    }
    return Success(ClipboardPin(image, text))
}
