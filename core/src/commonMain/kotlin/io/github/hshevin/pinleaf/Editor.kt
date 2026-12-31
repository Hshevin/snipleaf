package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

sealed interface Effect {
    data object None : Effect
    data object Cancel : Effect
    data object Copy : Effect
    data object Save : Effect
    data object Pin : Effect
    data object QuickSave : Effect
    data class Color(val value: String) : Effect
    data class Recall(val step: Int) : Effect
    data class Input(val at: Pt, val size: Double, val initial: String = "", val fieldWidth: Double = 0.0,
        val hint: String? = null) : Effect
}

data class Mods(val shift: Boolean = false, val primary: Boolean = false, val alt: Boolean = false)
data class Style(val color: Int = 0, val weight: Int = 0, val custom: Rgba? = null) {
    val tint get() = custom ?: colors[color]
}

/** A modal editor owned by the standalone host. No dependency on the host’s design system in Core. */
interface ColorPanel : AutoCloseable {
    val draft: Rgba
    /** Null while editing, true to commit one undoable change, false to discard. */
    val accepted: Boolean?
    fun paint(canvas: Canvas, view: Viewport, selection: Rect, density: Double)
    fun down(at: Pt)
    fun move(at: Pt)
    fun up(at: Pt): Effect
    fun key(name: String, mods: Mods): Effect
    fun text(value: String?)
    fun interrupt()
}

private sealed class Drag {
    class Select(val start: Pt, val before: Crop?) : Drag()
    class Adjust(val start: Pt, val before: Crop, val edge: Edge?) : Drag()
    class Ink(val points: MutableList<Pt>) : Drag()
    class Press(val button: Button?, val shift: Boolean) : Drag()
    data object Host : Drag()
    class Edit(val frame: MarkFrame, val grip: Int, val start: Pt, var preview: Mark = frame.mark) : Drag()
}

/** One immutable screen, one selection. No platform calls, history files or clipboard access here. */
class Editor(val source: RasterImage, width: Double, height: Double, initial: Style = Style(),
    val confirmLabel: String? = null,
    private val colorPanel: ((Rgba) -> ColorPanel)? = null,
    internal val host: HostBar? = null,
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
    internal var picker: ColorPanel? = null
        private set
    var pointer: Pt? = null
        private set
    var keyboard: Button? = null
        private set
    private var drag: Drag? = null
    private var typing: Pt? = null
    private var rewriting = false
    /** The native field holds text for the host. The strip stays in view behind it. */
    private var noting = false
    private val history = MarkHistory()
    private val vertices = mutableListOf<Pt>()
    private var hoverVertex: Pt? = null
    private var alt = false
    private var physical: Pt? = null
    internal var precision = false
        private set
    internal var rgb = false
        private set
    internal var copied = false
    internal var replay: String? = null
    internal val chain: List<Pt> get() = vertices
    val canUndo get() = history.canUndo || vertices.isNotEmpty()
    val canRedo get() = history.canRedo && vertices.isEmpty()
    val selection get() = crop?.let(view::display)
    val adjusting get() = drag is Drag.Select || drag is Drag.Adjust
    val magnifying get() = alt || precision || drag is Drag.Select || (drag as? Drag.Adjust)?.edge != null || crop == null
    val pressing get() = (drag as? Drag.Press)?.button
    val drawing get() = drag is Drag.Ink || drag is Drag.Edit
    val marks: List<Mark> get() = if (drag is Drag.Select) emptyList() else history.marks
    internal val editFrame: MarkFrame? get() {
        if (adjusting || hideTools || typing != null || picker != null) return null
        val mark = (drag as? Drag.Edit)?.preview ?: history.current ?: return null
        return MarkFrame(mark, view.ratio, crop?.rect ?: return null)
    }
    internal fun preview(i: Int): Mark? {
        if (i == history.selected) {
            if (rewriting) return null
            picker?.let { return marks[i].restyle(it.draft, null, null) }
            (drag as? Drag.Edit)?.let { return it.preview }
        }
        return marks[i]
    }
    val draft: Mark? get() {
        if (vertices.isNotEmpty()) {
            val q = hoverVertex?.takeIf { it != vertices.last() }
            return mark(if (q != null) vertices + q else vertices)
        }
        return (drag as? Drag.Ink)?.let { mark(it.points) }
    }
    private class Layout(val view: Viewport, val crop: Crop, val palette: Boolean, label: String?, custom: Boolean, host: HostBar?) {
        val size = host?.size
        val tools = host?.tools != false
        private val area = view.display(crop)
        val strip = size?.let { Toolbar.place(Toolbar.safe(view.bounds), area, it.x, it.y) }?.also { host?.place(it, view.bounds) }
        val bar = if (tools) Toolbar.layout(view.bounds, area, palette, label, custom, strip) else null
        val badge = SizeBadge(view, crop, bar, strip)
    }

    private var lastLayout: Layout? = null
    private fun layout(hidden: Boolean = hideTools): Layout? {
        val area = crop ?: return null
        if (adjusting || drawing || typing != null || hidden || picker != null) return null
        val cached = lastLayout
        if (cached != null && cached.view === view && cached.crop == area && cached.palette == palette &&
            (host == null || cached.size == host.size && cached.tools == host.tools)) return cached
        return Layout(view, area, palette, confirmLabel, colorPanel != null, host).also { lastLayout = it }
    }

    val toolbar: Toolbar? get() = layout()?.bar
    internal val strip: Rect? get() = layout()?.strip
    internal val badge: SizeBadge? get() {
        val area = crop ?: return null
        if (drawing || typing != null || hideTools || picker != null) return null
        return layout()?.badge ?: SizeBadge(view, area, null)
    }

    // In a settled selection, travelling across the photo only changes the native cursor.
    // Repaint for a changed hover target, badge position, active gesture or magnifier.
    internal fun motionAffectsPaint(to: Pt): Boolean {
        if (drag != null || keyboard != null || picker != null) return true
        if (to == pointer) return false
        if (magnifying || vertices.isNotEmpty() || copied) return true
        val info = layout() ?: return false
        if (host != null && (host.cursor(to) != null || pointer?.let(host::cursor) != null)) return true
        return pointer?.let { info.bar?.hit(it) } != info.bar?.hit(to) || info.badge.at(pointer) != info.badge.at(to)
    }
    internal val mosaic = MosaicCache(source)

    fun resize(width: Double, height: Double) {
        if (width > 0 && height > 0 && (width != view.bounds.w || height != view.bounds.h))
            view = Viewport(extent, Rect(0.0, 0.0, width, height))
    }

    fun cursor(): Cursor {
        if (picker != null) return Cursor.ARROW
        val p = pointer ?: return Cursor.CROSS
        val moving = drag as? Drag.Adjust
        if (moving != null) return moving.edge?.cursor ?: Cursor.GRAB
        if (drag is Drag.Edit) return Cursor.GRAB
        if (drag is Drag.Ink || drag is Drag.Select) return Cursor.CROSS
        if (strip != null) host?.cursor(p)?.let { return it }
        val bar = toolbar
        if (bar != null && bar.covers(p)) return if (bar.hit(p) != null) Cursor.HAND else Cursor.ARROW
        val box = selection ?: return Cursor.CROSS
        if (!hideTools || tool == Action.MOVE) Edge.at(box, p)?.let { return it.cursor }
        if (editFrame?.hit(view.pixel(p)) != null) return Cursor.HAND
        if (!box.contains(p)) return Cursor.CROSS
        return when (tool) {
            Action.MOVE -> Cursor.GRAB
            Action.TEXT -> Cursor.IBEAM
            else -> Cursor.CROSS
        }
    }

    private fun aim(at: Pt): Pt {
        if (precision && (physical == at || pointer == at)) return pointer ?: at
        precision = false
        physical = at
        return at
    }

    fun down(p: Pt, twice: Boolean = false, secondary: Boolean = false, mods: Mods = Mods()): Effect {
        if (typing != null || noting) return Effect.None
        picker?.let {
            if (secondary) return key("escape")
            it.down(p)
            return panelEffect(it, Effect.None)
        }
        if (secondary) return endShape()
        if (drag != null) interrupt()
        val at = aim(p)
        pointer = at
        keyboard = null
        copied = false
        if (strip != null && host?.down(at) == true) {
            drag = Drag.Host
            return Effect.None
        }
        val bar = toolbar
        if (bar != null && bar.covers(at)) {
            drag = Drag.Press(bar.hit(at), mods.shift)
            return Effect.None
        }
        palette = false
        val selection = selection
        val crop = crop
        val point = view.pixel(at)
        if (selection != null && crop != null) {
            if (vertices.isNotEmpty() && twice) {
                finishChain()
                return Effect.None
            }
            val edge = if (!hideTools || tool == Action.MOVE || mods.alt) Edge.at(selection, at) else null
            if (edge == null && !mods.alt && vertices.isEmpty()) {
                if (mods.primary && selection.contains(at)) {
                    history.select(marks.indices.lastOrNull { MarkFrame(marks[it], view.ratio, crop.rect).hit(point) != null })
                    return Effect.None
                }
                val frame = editFrame
                val grip = frame?.hit(point)
                if (frame != null && grip != null) {
                    val label = frame.mark as? Mark.Label
                    if (twice && label != null) return editText(label)
                    drag = Drag.Edit(frame, grip, point)
                    return Effect.None
                }
            }
            if (twice && selection.contains(at)) return command(Action.COPY)
            history.select()
            if (edge != null || selection.contains(at) && (tool == Action.MOVE || mods.alt)) {
                finishChain()
                drag = Drag.Adjust(if (edge == null) point else boundary(at, point), crop, edge)
                return Effect.None
            }
            if (selection.contains(at)) {
                if (tool == Action.TEXT) {
                    typing = point
                    return Effect.Input(view.point(point), fontSize() * view.ratio)
                }
                drag = Drag.Ink(mutableListOf(point))
                return Effect.None
            }
        }
        if (view.image.contains(at)) {
            finishChain()
            drag = Drag.Select(boundary(at, point), crop)
            this.crop = null
        }
        return Effect.None
    }

    fun middle(p: Pt): Effect {
        if (picker != null || confirmLabel != null || drag != null || toolbar?.covers(p) == true || selection?.contains(p) != true)
            return Effect.None
        return command(Action.PIN)
    }

    private fun editText(label: Mark.Label): Effect {
        typing = label.box.topLeft
        rewriting = true
        return Effect.Input(view.point(label.box.topLeft), min(64.0, label.size * view.ratio), label.words)
    }

    // A keyboard step at Retina scale must not snap across the last two source pixels.
    private fun boundary(p: Pt, q: Pt) = if (precision) q else view.boundary(p, q)

    private fun constrain(q: Pt, from: Pt, mods: Mods): Pt {
        val box = checkNotNull(crop)
        val end = Pt(q.x.coerceIn(box.l.toDouble(), box.r.toDouble()), q.y.coerceIn(box.t.toDouble(), box.b.toDouble()))
        if (!mods.shift || tool != Action.ARROW && tool != Action.LINE) return end
        return if (abs(end.x - from.x) > abs(end.y - from.y)) end.copy(y = from.y) else end.copy(x = from.x)
    }

    fun move(p: Pt, mods: Mods = Mods()) {
        picker?.let { it.move(p); return }
        update(aim(p), mods)
    }

    private fun update(p: Pt, mods: Mods) {
        pointer = p
        copied = false
        keyboard = null
        alt = mods.alt
        val q = view.pixel(p)
        if (vertices.isNotEmpty()) hoverVertex = constrain(q, vertices.last(), mods)
        when (val d = drag) {
            is Drag.Select -> crop = Crop.between(d.start, boundary(p, q))
            is Drag.Adjust -> {
                val end = if (d.edge == null) q else boundary(p, q)
                val dx = (end.x - d.start.x).toInt()
                val dy = (end.y - d.start.y).toInt()
                crop = if (d.edge == null) d.before.move(dx, dy, extent)
                    else d.before.resize(d.edge, dx, dy, extent)
            }
            is Drag.Edit -> d.preview = if (q == d.start && !mods.shift) d.frame.mark
                else d.frame.change(d.grip, d.start, q, mods.shift)
            is Drag.Ink -> {
                val end = constrain(q, d.points.first(), mods)
                if (tool == Action.BRUSH) {
                    if (end != d.points.last()) d.points += end
                } else if (d.points.size == 1) d.points += end else d.points[1] = end
            }
            else -> Unit
        }
    }

    fun leave() {
        if (drag == null) {
            pointer = null
            physical = null
            hoverVertex = null
            precision = false
            alt = false
        }
    }

    fun up(p: Pt, mods: Mods = Mods()): Effect {
        picker?.let { return panelEffect(it, it.up(p)) }
        move(p, mods)
        val d = drag
        drag = null
        if (d != null) precision = false
        when (d) {
            is Drag.Select -> if (crop != null) {
                history.clear()
                tool = Action.MOVE
                hideTools = false
            } else crop = d.before
            is Drag.Edit -> history.replace(d.preview)
            is Drag.Ink -> {
                if (vertices.isNotEmpty()) {
                    val point = hoverVertex ?: d.points.last()
                    if (vertices.last() != point) vertices += point
                } else if (tool == Action.LINE && d.points.first().distanceTo(d.points.last()) < 2) {
                    vertices += d.points.first()
                    hoverVertex = null
                } else mark(d.points)?.let(history::add)
            }
            Drag.Host -> return hosted(checkNotNull(host).up(p))
            is Drag.Press -> if (d.button != null && toolbar?.hit(p) == d.button)
                return activate(d.button, d.shift || mods.shift)
            else -> Unit
        }
        return Effect.None
    }

    /** A lost mouse grab rolls back only the in-progress gesture. */
    fun interrupt() {
        picker?.interrupt()
        when (val d = drag) {
            is Drag.Select -> crop = d.before
            is Drag.Adjust -> crop = d.before
            Drag.Host -> host?.interrupt()
            else -> Unit
        }
        drag = null
        keyboard = null
        leave()
    }

    private fun endShape(): Effect {
        when {
            vertices.isNotEmpty() -> { drag = null; finishChain() }
            drag is Drag.Ink || drag is Drag.Edit -> {
                up(pointer ?: return Effect.None)
                if (vertices.isNotEmpty()) finishChain()
            }
            history.current != null -> history.select()
            palette -> palette = false
            tool != Action.MOVE -> tool = Action.MOVE
            else -> return Effect.Cancel
        }
        return Effect.None
    }

    private fun finishChain() {
        if (vertices.size > 1) mark(vertices.toList())?.let(history::add)
        vertices.clear()
        hoverVertex = null
    }

    private fun fontSize() = listOf(18.0, 25.0, 36.0)[style.weight] / view.ratio
    private fun width() = max(1.0, weights[style.weight] / view.ratio)
    private fun block() = (listOf(9, 16, 26)[style.weight] / view.ratio).roundToInt().coerceAtLeast(4)
    private fun mark(points: List<Pt>): Mark? {
        val a = points.first()
        val b = points.last()
        val color = picker?.draft ?: style.tint
        val width = width()
        return when (tool) {
            Action.BOX -> if (a.x != b.x && a.y != b.y) Mark.Box(Rect.fromPoints(a, b), color, width) else null
            Action.ARROW, Action.LINE -> when {
                points.size > 2 -> Mark.Polyline(points, color, width, tool == Action.ARROW)
                a.distanceTo(b) < 2 -> null
                tool == Action.ARROW -> Mark.Arrow(a, b, color, width)
                else -> Mark.Polyline(points, color, width)
            }
            Action.BRUSH -> Mark.Brush(points, color, width)
            Action.MOSAIC -> if (a.x != b.x && a.y != b.y) Mark.Mosaic(Rect.fromPoints(a, b), block()) else null
            else -> null
        }
    }

    private fun hosted(effect: Effect): Effect {
        if (effect is Effect.Input) {
            noting = true
            hideTools = false
        }
        if (effect == Effect.Copy) finishChain()
        return effect
    }

    internal fun finishInput(text: String?, entered: Boolean = false): Effect {
        if (noting) {
            noting = false
            return hosted(checkNotNull(host).text(text, entered))
        }
        commitText(text)
        return if (picker == null && text == null && confirmLabel == null) Effect.Cancel else Effect.None
    }

    fun commitText(text: String?) {
        picker?.let { it.text(text); return }
        val p = typing ?: return
        typing = null
        val old = if (rewriting) history.current as? Mark.Label else null
        rewriting = false
        val words = text?.replace(Regex("[\\r\\n\\t]+"), " ")?.trim()?.take(200)
            ?.trimEnd { it.isHighSurrogate() }.orEmpty()
        if (words.isEmpty()) return
        if (old == null) history.add(Mark.Label(p, words, style.tint, fontSize(), checkNotNull(crop).rect))
        else if (old.words != words) history.replace(old.copy(words = words, advance = measureAdvance(words, old.size)))
    }

    private fun showPicker() {
        val factory = colorPanel ?: return
        val current = history.current
        val initial = when (current) {
            is Mark.Box -> current.color
            is Mark.Brush -> current.color
            is Mark.Arrow -> current.color
            is Mark.Polyline -> current.color
            is Mark.Label -> current.color
            else -> style.tint
        }
        picker = factory(initial)
        palette = false
        hideTools = false
        keyboard = null
        leave()
    }

    private fun panelEffect(panel: ColorPanel, effect: Effect): Effect {
        val accepted = panel.accepted ?: return effect
        picker = null
        if (accepted) restyle(custom = panel.draft)
        panel.close()
        return Effect.None
    }

    private fun restyle(color: Int? = null, weight: Int? = null, custom: Rgba? = null) {
        style = Style(color ?: style.color, weight ?: style.weight, if (color != null) null else custom ?: style.custom)
        val current = history.current ?: return
        val next = current.restyle(custom ?: color?.let { colors[it] }, weight?.let { width() }, weight?.let { block() })
        history.replace(if (next is Mark.Label && weight != null) next.copy(size = fontSize()) else next)
    }

    fun enabled(item: Action) = when (item) {
        Action.UNDO -> canUndo
        Action.REDO -> canRedo
        else -> true
    }

    private fun activate(button: Button, shift: Boolean = false): Effect {
        when (button) {
            is Button.Command -> return command(button.item, shift)
            Button.Custom -> showPicker()
            is Button.Color -> restyle(color = button.index)
            is Button.Weight -> restyle(weight = button.index)
        }
        return Effect.None
    }

    fun command(item: Action, shift: Boolean = false): Effect {
        if (picker != null) return Effect.None
        if (item == Action.CANCEL) return Effect.Cancel
        if (confirmLabel != null && (item == Action.PIN || item == Action.SAVE)) return Effect.None
        if (crop == null || drag != null || typing != null || !enabled(item)) return Effect.None
        if (item != Action.STYLE) palette = false
        keyboard = null
        if (item != Action.UNDO && item != Action.STYLE) finishChain()
        when (item) {
            Action.UNDO -> if (vertices.isNotEmpty()) vertices.removeAt(vertices.lastIndex) else history.undo()
            Action.REDO -> history.redo()
            Action.STYLE -> { hideTools = false; host?.tools = true; palette = !palette }
            Action.COPY -> return Effect.Copy
            Action.SAVE -> return if (shift) Effect.QuickSave else Effect.Save
            Action.PIN -> return Effect.Pin
            else -> if (item.tool) {
                history.select()
                tool = if (item == tool) Action.MOVE else item
                if (tool != Action.MOVE) host?.tools = true
            }
        }
        return Effect.None
    }

    private fun nudge(key: String, mods: Mods) {
        val origin = pointer ?: view.image.center
        if (!precision) physical = origin
        precision = true
        val p = view.pixel(origin)
        val dx = if (key == "a") -1 else if (key == "d") 1 else 0
        val dy = if (key == "w") -1 else if (key == "s") 1 else 0
        val edge = if (adjusting) 0 else 1
        update(view.point(Pt((p.x + dx).coerceIn(0.0, (extent.r - edge).toDouble()),
            (p.y + dy).coerceIn(0.0, (extent.b - edge).toDouble()))), mods)
    }

    private fun switchLine() {
        val selected = history.current
        val target = when (selected) {
            is Mark.Arrow -> Mark.Polyline(listOf(selected.from, selected.to), selected.color, selected.width)
            is Mark.Polyline -> if (!selected.arrow && selected.points.size == 2)
                Mark.Arrow(selected.points.first(), selected.points.last(), selected.color, selected.width)
                else selected.copy(arrow = !selected.arrow)
            else -> null
        }
        if (target != null) history.replace(target)
        tool = when {
            target is Mark.Arrow || target is Mark.Polyline && target.arrow -> Action.ARROW
            target != null || tool == Action.ARROW -> Action.LINE
            else -> Action.ARROW
        }
    }

    fun key(key: String, mods: Mods = Mods()): Effect {
        if (typing != null || noting) return Effect.None
        picker?.let { return panelEffect(it, it.key(key, mods)) }
        // The host's keys work while its strip is hidden. The layout tells it where the strip is.
        if (host != null && drag == null && layout(hidden = false) != null) host.key(key, mods)?.let { return hosted(it) }
        if (key == "escape") {
            if (palette && confirmLabel != null) { palette = false; keyboard = null; return Effect.None }
            return Effect.Cancel
        }
        if (key == "secondary") return endShape()
        if (key == "alt" || key == "alt-up") {
            alt = key == "alt"
            if (!alt && drag == null && crop != null) precision = false
            return Effect.None
        }
        if (key == "shift" && magnifying) {
            rgb = !rgb
            copied = false
            return Effect.None
        }
        if (key == "c" && !mods.primary && magnifying && confirmLabel == null) {
            val at = pointer?.takeIf(view.image::contains) ?: return Effect.None
            return Effect.Color(sample(at).notation(rgb))
        }
        if (!mods.primary && key.length == 1 && key[0] in "wasd" &&
            (crop == null || adjusting || drag is Drag.Ink || mods.alt || precision || key == "w" || key == "d")) {
            nudge(key, mods)
            return Effect.None
        }
        if (key == "space" && precision && keyboard == null) {
            val at = pointer ?: return Effect.None
            return if (drag == null) down(physical ?: at) else up(physical ?: at)
        }
        if (key == "tab" && !mods.shift && keyboard == null && (drag == null || drag is Drag.Ink) &&
            (tool == Action.LINE || tool == Action.ARROW || history.current is Mark.Arrow || history.current is Mark.Polyline)) {
            switchLine()
            return Effect.None
        }
        if (drag != null) return Effect.None
        if (confirmLabel == null && (key == "," || key == "."))
            return Effect.Recall(if (key == ",") 1 else -1)
        if (mods.primary && key == "a") { crop = extent; return Effect.None }
        val current = crop ?: return Effect.None
        if (mods.primary && key == "t") return command(Action.PIN)
        if (key == "s") return command(Action.SAVE, mods.shift)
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
            "g" -> if (!mods.primary && !mods.alt) showPicker()
            "h" -> { hideTools = !hideTools; keyboard = null; palette = false }
            "e" -> {
                val label = history.current as? Mark.Label
                if (label != null) return editText(label)
                finishChain()
                history.select(if (history.current == null) marks.lastIndex else null)
                hideTools = false
            }
            "backspace" -> if (vertices.isNotEmpty()) vertices.removeAt(vertices.lastIndex)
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
            "space" -> return keyboard?.let { activate(it, mods.shift) } ?: command(Action.MOVE)
            "enter" -> return keyboard?.let { activate(it, mods.shift) } ?: command(Action.COPY)
            "c" -> if (mods.primary) return command(Action.COPY)
            "z" -> return command(if (mods.shift) Action.REDO else Action.UNDO)
            "[" -> restyle(weight = max(0, style.weight - 1))
            "]" -> restyle(weight = min(weights.lastIndex, style.weight + 1))
            "1", "2", "3", "4", "5", "6" -> restyle(color = key.toInt() - 1)
            else -> Action.entries.firstOrNull { it.key == key }?.let { return command(it) }
        }
        return Effect.None
    }

    internal fun sample(p: Pt): Rgba {
        val q = view.pixel(p)
        return source.pixel(min(source.width - 1, q.x.toInt()), min(source.height - 1, q.y.toInt()))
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
        picker?.close()
        picker = null
        mosaic.close()
        source.close()
        history.clear()
        vertices.clear()
    }
}
