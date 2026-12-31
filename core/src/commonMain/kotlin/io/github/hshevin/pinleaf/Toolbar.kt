package io.github.hshevin.pinleaf

import io.github.hshevin.marki.Pt
import io.github.hshevin.marki.Rect
import io.github.hshevin.marki.Rgba
import kotlin.math.*

enum class Action(val label: String, val key: String, val shortcut: String = key.uppercase()) {
    MOVE("移动选区", "v"), BOX("矩形", "r"), ARROW("箭头 · Tab 切换直线", "a"), LINE("拖画直线 · 点画折线", "l"), BRUSH("画笔", "b"), TEXT("文字", "t"),
    MOSAIC("马赛克", "m"), STYLE("颜色与粗细", "i"), UNDO("撤销", "z", "Z"), REDO("重做", "y", "Y"),
    PIN("贴到桌面", "p"), SAVE("另存 PNG · Shift 快存", "s"), CANCEL("取消", "escape", "Esc"), COPY("复制", "enter", "Enter");

    val tool get() = this <= MOSAIC
    val group get() = when (this) {
        MOVE, BOX, ARROW, LINE, BRUSH, TEXT, MOSAIC, STYLE -> 0
        UNDO, REDO -> 1
        else -> 2
    }
}

val colors = listOf(
    Rgba(255, 84, 86), Rgba(255, 183, 48), Rgba(22, 196, 135),
    Rgba(57, 146, 255), Rgba(255, 255, 255), Rgba(22, 28, 36),
)
val colorLabels = listOf("珊瑚红", "琥珀黄", "薄荷绿", "天蓝", "白色", "墨黑")
val weights = listOf(2.0, 4.0, 7.0)

sealed interface Button {
    data class Command(val item: Action) : Button
    data class Color(val index: Int) : Button
    data object Custom : Button
    data class Weight(val index: Int) : Button
}
data class Cell(val button: Button, val box: Rect)

class Toolbar(val frame: Rect, val palette: Rect?, val cells: List<Cell>, val dividers: List<Rect>) {
    fun hit(p: Pt) = cells.firstOrNull { it.box.contains(p) }?.button
    fun covers(p: Pt) = frame.contains(p) || palette?.contains(p) == true
    fun box(item: Action) = cells.first { it.button == Button.Command(item) }.box

    companion object {
        private const val PAD = 6.0
        private const val STEP = 34.0
        private const val GAP = 10.0
        private const val SEPARATOR = 10.0

        internal fun place(safe: Rect, crop: Rect, width: Double, height: Double): Rect {
            val x = crop.right - width
            fun at(left: Double, top: Double) = Rect(left, top, width, height).inside(safe)
            if (crop.bottom + GAP + height <= safe.bottom) return at(x, crop.bottom + GAP)
            if (crop.top - GAP - height >= safe.top) return at(x, crop.top - GAP - height)
            if (crop.right + GAP + width <= safe.right) return at(crop.right + GAP, crop.top)
            if (crop.left - GAP - width >= safe.left) return at(crop.left - GAP - width, crop.top)

            // There is no free strip. Keep corners reachable even if a compact toolbar wraps.
            val choices = listOf(safe.bottom - height, safe.top, crop.bottom - GAP - height, crop.top + GAP)
                .map { at(x, it) }
            val handles = Edge.entries.filter { it.visible(crop) }
            return choices.minWith(compareBy<Rect> { frame ->
                val covered = frame.outset(7.0)
                handles.sumOf { edge ->
                    when {
                        !covered.contains(edge.anchor(crop)) -> 0
                        edge.x != 0 && edge.y != 0 -> 4
                        else -> 1
                    }
                }
            }.thenBy { it.intersection(crop)?.let { overlap -> overlap.w * overlap.h } ?: 0.0 })
        }

        internal fun safe(view: Rect) = view.outset(-min(8.0, min(view.w, view.h) * .025))

        /** Beside a host's strip there are only the drawing tools. The strip has what ends the capture. */
        fun layout(view: Rect, crop: Rect, open: Boolean, confirmLabel: String? = null, custom: Boolean = false,
            strip: Rect? = null,
        ): Toolbar {
            val items = when {
                strip != null -> Action.entries.filter { it.group < 2 }
                confirmLabel == null -> Action.entries
                else -> Action.entries.filter { it != Action.PIN && it != Action.SAVE }
            }
            val extra = if (confirmLabel == null) 26.0 else (confirmLabel.length * 13.0 + 3).coerceIn(26.0, 116.0)
            val safe = safe(view)
            val rows = mutableListOf<MutableList<Action>>()
            var row = mutableListOf<Action>()
            fun width(row: List<Action>, step: Double = STEP) =
                row.size * step + row.zipWithNext().count { (a, b) -> a.group != b.group } * SEPARATOR +
                    if (Action.COPY in row) extra else 0.0
            // At a narrow edge keep the output group together whenever space permits.
            for ((index, item) in items.withIndex()) {
                val rest = items.drop(index)
                val keepTogether = (item == Action.PIN || item == Action.UNDO) && width(rest) <= safe.w - 2 * PAD
                val addition = if (keepTogether) rest else listOf(item)
                if (row.isNotEmpty() && width(row + addition) > safe.w - 2 * PAD) {
                    rows += row
                    row = mutableListOf()
                }
                row += item
            }
            rows += row
            val step = min(STEP, max(1.0, (safe.h - PAD * 2) / rows.size))
            val content = min(safe.w, rows.maxOf { width(it, step) } + PAD * 2)
            val height = rows.size * step + 2 * PAD
            val frame = if (strip == null) place(safe, crop, content, height) else {
                val x = strip.right - content
                val under = Rect(x, strip.bottom + 6, content, height)
                val over = Rect(x, strip.top - 6 - height, content, height)
                val first = if (strip.top >= crop.bottom) under else over
                val second = if (first === under) over else under
                fun fits(r: Rect) = r.top >= safe.top && r.bottom <= safe.bottom
                (if (fits(first) || !fits(second)) first else second).inside(safe)
            }
            val cells = mutableListOf<Cell>()
            val dividers = mutableListOf<Rect>()
            for ((i, items) in rows.withIndex()) {
                var cursor = frame.right - PAD - width(items, step)
                val top = frame.y + PAD + i * step
                for ((j, item) in items.withIndex()) {
                    if (j > 0 && items[j - 1].group != item.group) {
                        dividers += Rect(cursor + 4.5, top + 8, 1.0, step - 16)
                        cursor += SEPARATOR
                    }
                    val w = step + if (item == Action.COPY) extra else 0.0
                    cells += Cell(Button.Command(item), Rect(cursor, top, w, step))
                    cursor += w
                }
            }
            val palette = if (!open) null else {
                val swatches = colors.size + if (custom) 1 else 0
                val count = swatches + weights.size
                val slot = min(30.0, (safe.w - 2 * PAD - SEPARATOR) / count)
                val pw = slot * count + 2 * PAD + SEPARATOR
                val ph = 42.0
                val anchor = cells.first { it.button == Button.Command(Action.STYLE) }.box.centerX
                val above = frame.top - ph - 6
                val below = frame.bottom + 6
                val usual = if (below + ph > safe.bottom || frame.bottom < crop.top && above >= safe.top) above else below
                val py = if (strip == null) usual else listOf(usual, below, above, strip.top - ph - 6, strip.bottom + 6)
                    .firstOrNull { y -> y >= safe.top && y + ph <= safe.bottom &&
                        (y + ph <= strip.top || y >= strip.bottom) && (y + ph <= frame.top || y >= frame.bottom) } ?: usual
                val box = Rect(anchor - pw / 2, py, pw, ph).inside(safe)
                for (i in colors.indices) cells += Cell(Button.Color(i), Rect(box.x + PAD + slot * i, box.y + 4, slot, ph - 8))
                if (custom) cells += Cell(Button.Custom, Rect(box.x + PAD + colors.size * slot, box.y + 4, slot, ph - 8))
                val end = box.x + PAD + swatches * slot
                dividers += Rect(end + 4.5, box.y + 11, 1.0, 20.0)
                for (i in weights.indices) cells += Cell(Button.Weight(i), Rect(end + SEPARATOR + slot * i, box.y + 4, slot, ph - 8))
                box
            }
            return Toolbar(frame, palette, cells, dividers)
        }
    }
}
