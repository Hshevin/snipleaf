package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

sealed interface Effect {
    data object None : Effect
    data object Cancel : Effect
    data object Copy : Effect
    data object Save : Effect
    data object Pin : Effect
    data class Input(val at: Pt, val size: Double) : Effect
}

data class Mods(val shift: Boolean = false, val primary: Boolean = false, val alt: Boolean = false)
data class Style(val color: Int = 0, val weight: Int = 0)

private sealed class Drag {
    class Select(val start: Pt, val before: Crop?) : Drag()
    class Adjust(val start: Pt, val before: Crop, val edge: Edge?) : Drag()
    class Ink(val points: MutableList<Pt>) : Drag()
    class Press(val button: Button?) : Drag()
}

/** One immutable screen, one selection. No platform calls, history files or clipboard access here. */
class Editor(val source: RasterImage, width: Double, height: Double, initial: Style = Style(),
    val confirmLabel: String? = null,
) : AutoCloseable {
    val extent = Crop(0, 0, source.width, source.height)
    var view = Viewport(extent, Rect(0.0, 0.0, width, height))
        private set
    var crop: Crop? = null
        private set
    var style = initial
        private set
    var tool = Action.MOVE
        private set
    var hideTools = false
        private set
    var palette = false
        private set
    var pointer: Pt? = null
        private set
    var keyboard: Button? = null
        private set
    private var drag: Drag? = null
    private var typing: Pt? = null
    private val history = mutableListOf<Mark>()
    private var count = 0
    val canUndo get() = count > 0
    val canRedo get() = count < history.size
    val selection get() = crop?.let(view::display)
    val adjusting get() = drag is Drag.Select || drag is Drag.Adjust
    val magnifying get() = drag is Drag.Select || (drag as? Drag.Adjust)?.edge != null || crop == null
    val pressing get() = (drag as? Drag.Press)?.button
    val drawing get() = drag is Drag.Ink
    val marks: List<Mark> get() = if (drag is Drag.Select) emptyList() else history.subList(0, count)
    val draft: Mark? get() = (drag as? Drag.Ink)?.let { mark(it.points) }
    private class Layout(val view: Viewport, val crop: Crop, val palette: Boolean, label: String?) {
        val bar = Toolbar.layout(view.bounds, view.display(crop), palette, label)
        val badge = SizeBadge(view, crop, bar)
    }

    private var lastLayout: Layout? = null
    private fun layout(): Layout? {
        val area = crop ?: return null
        if (adjusting || drawing || typing != null || hideTools) return null
        val cached = lastLayout
        if (cached != null && cached.view === view && cached.crop == area && cached.palette == palette) return cached
        return Layout(view, area, palette, confirmLabel).also { lastLayout = it }
    }

    val toolbar: Toolbar? get() = layout()?.bar
    internal val badge: SizeBadge? get() {
        val area = crop ?: return null
        if (drawing || typing != null || hideTools) return null
        return layout()?.badge ?: SizeBadge(view, area, null)
    }

    // In a settled selection, travelling across the photo only changes the native cursor.
    // Repaint for a changed hover target, badge position, active gesture or magnifier.
    internal fun motionAffectsPaint(to: Pt): Boolean {
        if (drag != null || keyboard != null) return true
        if (to == pointer) return false
        if (crop == null) return true
        val info = layout() ?: return false
        return pointer?.let(info.bar::hit) != info.bar.hit(to) || info.badge.at(pointer) != info.badge.at(to)
    }
    internal val mosaic = MosaicCache(source)

    fun resize(width: Double, height: Double) {
        if (width > 0 && height > 0 && (width != view.bounds.w || height != view.bounds.h))
            view = Viewport(extent, Rect(0.0, 0.0, width, height))
    }

    fun cursor(): Cursor {
        val p = pointer ?: return Cursor.CROSS
        val moving = drag as? Drag.Adjust
        if (moving != null) return moving.edge?.cursor ?: Cursor.GRAB
        if (drag is Drag.Ink || drag is Drag.Select) return Cursor.CROSS
        val bar = toolbar
        if (bar != null && bar.covers(p)) return if (bar.hit(p) != null) Cursor.HAND else Cursor.ARROW
        val box = selection ?: return Cursor.CROSS
        if (!hideTools || tool == Action.MOVE) Edge.at(box, p)?.let { return it.cursor }
        if (!box.contains(p)) return Cursor.CROSS
        return when (tool) {
            Action.MOVE -> Cursor.GRAB
            Action.TEXT -> Cursor.IBEAM
            else -> Cursor.CROSS
        }
    }

    fun down(p: Pt, twice: Boolean = false, secondary: Boolean = false, mods: Mods = Mods()): Effect {
        if (typing != null) return Effect.None
        if (drag != null) interrupt()
        pointer = p
        keyboard = null
        if (secondary) return key("escape")
        val bar = toolbar
        if (bar != null && bar.covers(p)) {
            drag = Drag.Press(bar.hit(p))
            return Effect.None
        }
        palette = false
        val selection = selection
        val crop = crop
        val point = view.pixel(p)
        if (selection != null && crop != null) {
            if (twice && selection.contains(p)) return Effect.Copy
            val edge = if (!hideTools || tool == Action.MOVE || mods.alt) Edge.at(selection, p) else null
            if (edge != null || selection.contains(p) && (tool == Action.MOVE || mods.alt)) {
                drag = Drag.Adjust(if (edge == null) point else view.boundary(p, point), crop, edge)
                return Effect.None
            }
            if (selection.contains(p)) {
                if (tool == Action.TEXT) {
                    typing = point
                    return Effect.Input(view.point(point), fontSize() * view.ratio)
                }
                drag = Drag.Ink(mutableListOf(point))
                return Effect.None
            }
        }
        if (view.image.contains(p)) {
            drag = Drag.Select(view.boundary(p, point), crop)
            this.crop = null
        }
        return Effect.None
    }

    fun move(p: Pt, mods: Mods = Mods()) {
        pointer = p
        keyboard = null
        val q = view.pixel(p)
        when (val d = drag) {
            is Drag.Select -> crop = Crop.between(d.start, view.boundary(p, q))
            is Drag.Adjust -> {
                val end = if (d.edge == null) q else view.boundary(p, q)
                val dx = (end.x - d.start.x).toInt()
                val dy = (end.y - d.start.y).toInt()
                crop = if (d.edge == null) d.before.move(dx, dy, extent)
                    else d.before.resize(d.edge, dx, dy, extent)
            }
            is Drag.Ink -> {
                val box = checkNotNull(crop)
                var end = Pt(q.x.coerceIn(box.l.toDouble(), box.r.toDouble()), q.y.coerceIn(box.t.toDouble(), box.b.toDouble()))
                if (tool == Action.BRUSH) {
                    if (end != d.points.last()) d.points += end
                } else {
                    if (mods.shift && tool == Action.ARROW) {
                        val a = d.points.first()
                        end = if (abs(end.x - a.x) > abs(end.y - a.y)) end.copy(y = a.y) else end.copy(x = a.x)
                    }
                    if (d.points.size == 1) d.points += end else d.points[1] = end
                }
            }
            else -> Unit
        }
    }

    fun leave() { if (drag == null) pointer = null }

    fun up(p: Pt, mods: Mods = Mods()): Effect {
        move(p, mods)
        val d = drag
        drag = null
        when (d) {
            is Drag.Select -> if (crop != null) {
                history.clear()
                count = 0
                tool = Action.MOVE
                hideTools = false
            } else crop = d.before
            is Drag.Ink -> mark(d.points)?.let(::add)
            is Drag.Press -> if (d.button != null && toolbar?.hit(p) == d.button) return activate(d.button)
            else -> Unit
        }
        return Effect.None
    }

    /** A lost mouse grab rolls back only the in-progress gesture. */
    fun interrupt() {
        when (val d = drag) {
            is Drag.Select -> crop = d.before
            is Drag.Adjust -> crop = d.before
            else -> Unit
        }
        drag = null
        keyboard = null
        pointer = null
    }

    private fun fontSize() = listOf(18.0, 25.0, 36.0)[style.weight] / view.ratio
    private fun mark(points: List<Pt>): Mark? {
        val a = points.first()
        val b = points.last()
        val color = colors[style.color]
        val width = max(1.0, weights[style.weight] / view.ratio)
        return when (tool) {
            Action.BOX -> if (a.x != b.x && a.y != b.y) Mark.Box(Rect.fromPoints(a, b), color, width) else null
            Action.ARROW -> if (a.distanceTo(b) >= 2) Mark.Arrow(a, b, color, width) else null
            Action.BRUSH -> Mark.Brush(points, color, width)
            Action.MOSAIC -> if (a.x != b.x && a.y != b.y)
                Mark.Mosaic(Rect.fromPoints(a, b), (listOf(9, 16, 26)[style.weight] / view.ratio).roundToInt().coerceAtLeast(4))
                else null
            else -> null
        }
    }

    fun commitText(text: String?) {
        val p = typing ?: return
        typing = null
        val line = text?.replace(Regex("[\\r\\n\\t]+"), " ")?.trim()?.take(200)
            ?.trimEnd { it.isHighSurrogate() }.orEmpty()
        if (line.isNotEmpty()) add(Mark.Label(p, line, colors[style.color], fontSize(), checkNotNull(crop).rect))
    }

    private fun add(mark: Mark) {
        history.subList(count, history.size).clear()
        history += mark
        count++
    }

    fun enabled(item: Action) = when (item) {
        Action.UNDO -> canUndo
        Action.REDO -> canRedo
        else -> true
    }

    private fun activate(button: Button): Effect {
        when (button) {
            is Button.Command -> return command(button.item)
            is Button.Color -> style = style.copy(color = button.index)
            is Button.Weight -> style = style.copy(weight = button.index)
        }
        return Effect.None
    }

    fun command(item: Action): Effect {
        if (item == Action.CANCEL) return Effect.Cancel
        if (confirmLabel != null && (item == Action.PIN || item == Action.SAVE)) return Effect.None
        if (crop == null || drag != null || typing != null || !enabled(item)) return Effect.None
        if (item != Action.STYLE) palette = false
        keyboard = null
        when (item) {
            Action.UNDO -> count--
            Action.REDO -> count++
            Action.STYLE -> { hideTools = false; palette = !palette }
            Action.COPY -> return Effect.Copy
            Action.SAVE -> return Effect.Save
            Action.PIN -> return Effect.Pin
            else -> if (item.tool) tool = if (item == tool) Action.MOVE else item
        }
        return Effect.None
    }

    fun key(key: String, mods: Mods = Mods()): Effect {
        if (typing != null) return Effect.None
        if (key == "escape") {
            if (palette) { palette = false; keyboard = null; return Effect.None }
            return Effect.Cancel
        }
        if (drag != null) return Effect.None
        if (mods.primary && key == "a") { crop = extent; return Effect.None }
        val current = crop ?: return Effect.None
        val step = if (mods.shift) 10 else 1
        val dx = when (key) { "left" -> -step; "right" -> step; else -> 0 }
        val dy = when (key) { "up" -> -step; "down" -> step; else -> 0 }
        if (dx != 0 || dy != 0) {
            crop = when {
                mods.alt -> current.resize(Edge.NW, dx, dy, extent)
                mods.primary -> current.resize(Edge.SE, dx, dy, extent)
                else -> current.move(dx, dy, extent)
            }
            return Effect.None
        }
        when (key) {
            "h" -> { hideTools = !hideTools; keyboard = null; palette = false }
            "tab" -> {
                hideTools = false
                val cells = toolbar?.cells?.map { it.button }?.filter { it !is Button.Command || enabled(it.item) }
                    .orEmpty()
                if (cells.isNotEmpty()) {
                    val idx = cells.indexOf(keyboard)
                    keyboard = cells[if (idx < 0) (if (mods.shift) cells.lastIndex else 0)
                        else (idx + cells.size + if (mods.shift) -1 else 1) % cells.size]
                }
            }
            "space" -> return keyboard?.let(::activate) ?: command(Action.MOVE)
            "enter" -> return keyboard?.let(::activate) ?: Effect.Copy
            "c" -> if (mods.primary) return Effect.Copy
            "z" -> return command(if (mods.shift) Action.REDO else Action.UNDO)
            "[" -> style = style.copy(weight = max(0, style.weight - 1))
            "]" -> style = style.copy(weight = min(weights.lastIndex, style.weight + 1))
            "1", "2", "3", "4", "5", "6" -> style = style.copy(color = key.toInt() - 1)
            else -> Action.entries.firstOrNull { it.key == key }?.let { return command(it) }
        }
        return Effect.None
    }

    /** The only output path. It knows nothing about the viewport mask, handles, cursor or palette. */
    fun result(): RasterImage {
        val area = checkNotNull(crop)
        check(drag == null && typing == null)
        return offscreen(area.width, area.height) { c ->
            c.image(source, Rect(0.0, 0.0, area.width.toDouble(), area.height.toDouble()), area.rect,
                sampling = ImageSampling.NEAREST)
            c.translate(-area.l.toDouble(), -area.t.toDouble())
            for (mark in marks) mark.draw(c, mosaic, area.rect)
        }
    }

    override fun close() {
        mosaic.close()
        source.close()
        history.clear()
        count = 0
    }
}
