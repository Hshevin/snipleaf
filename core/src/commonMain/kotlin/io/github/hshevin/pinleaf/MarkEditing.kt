package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

/** Edits store only the changed object. Preview never mutates an undo record. */
internal class MarkHistory {
    private data class Change(val index: Int, val before: Mark?, val after: Mark)
    private val changes = mutableListOf<Change>()
    private val visible = mutableListOf<Mark>()
    val marks: List<Mark> get() = visible
    private var cursor = 0
    var selected: Int? = null
        private set
    val current get() = selected?.let(visible::get)
    val canUndo get() = cursor > 0
    val canRedo get() = cursor < changes.size

    fun select(index: Int? = null) { selected = index?.takeIf { it in visible.indices } }

    fun add(mark: Mark) {
        record(Change(visible.size, null, mark))
        if (mark !is Mark.Label) select()
    }

    fun replace(mark: Mark) {
        val i = selected ?: return
        if (visible[i] != mark) record(Change(i, visible[i], mark))
    }

    private fun record(change: Change) {
        changes.subList(cursor, changes.size).clear()
        changes += change
        redo()
    }

    fun undo() {
        if (!canUndo) return
        val d = changes[--cursor]
        if (d.before == null) visible.removeAt(d.index) else visible[d.index] = d.before
        select()
    }

    fun redo() {
        if (!canRedo) return
        val d = changes[cursor++]
        if (d.before == null) visible.add(d.after) else visible[d.index] = d.after
        select(d.index)
    }

    fun clear() {
        visible.clear()
        changes.clear()
        cursor = 0
        select()
    }
}

internal fun measureAdvance(words: String, size: Double): Double {
    var width = words.length * size
    offscreen(1, 1) { width = it.labelWidth(words, size, true) ?: width }.close()
    return width / size + .30
}

internal fun rotation(center: Pt, radians: Double) = Affine.translation(center.x, center.y) *
    Affine.rotation(radians) * Affine.translation(-center.x, -center.y)

internal fun Mark.restyle(color: Rgba?, weight: Double?, blockSize: Int?): Mark = when (this) {
    is Mark.Arrow -> copy(color = color ?: this.color, width = weight ?: width)
    is Mark.Box -> copy(color = color ?: this.color, width = weight ?: width)
    is Mark.Brush -> copy(color = color ?: this.color, width = weight ?: width)
    is Mark.Polyline -> copy(color = color ?: this.color, width = weight ?: width)
    is Mark.Mosaic -> copy(block = blockSize ?: block)
    is Mark.Label -> copy(color = color ?: this.color)
}

private val corners = listOf(Edge.NW, Edge.NE, Edge.SE, Edge.SW)
internal const val TURN = -2
internal const val MOVE_MARK = -1

/** Manipulators live in source pixel space. Only their hit radius is specified in logical units. */
internal class MarkFrame(val mark: Mark, private val ratio: Double, private val area: Rect) {
    private val path = when (mark) {
        is Mark.Polyline -> mark.points
        is Mark.Arrow -> listOf(mark.from, mark.to)
        else -> null
    }
    val box = when (mark) {
        is Mark.Label -> mark.box
        is Mark.Box -> mark.rect
        is Mark.Mosaic -> mark.rect
        is Mark.Brush -> Rect.bounding(mark.points)
        else -> Rect.bounding(checkNotNull(path))
    }
    val angle = (mark as? Mark.Label)?.angle ?: 0.0
    private val transform = rotation(box.center, angle)
    val grips = path ?: corners.map { transform.map(it.anchor(box)) }
    val pole = transform.map(Edge.N.anchor(box))
    val turn = if (mark is Mark.Label) {
        val above = transform.map(Edge.N.anchor(box) - Pt(0.0, 23 / ratio))
        // At a screen edge the top grip would be outside the window.
        if (area.contains(above)) above else transform.map(Edge.S.anchor(box) + Pt(0.0, 23 / ratio))
    } else null

    fun hit(p: Pt): Int? {
        val tolerance = 7 / ratio
        if (mark is Mark.Brush && max(box.w, box.h) < tolerance && box.distanceTo(p) <= tolerance)
            return MOVE_MARK
        if (turn != null && turn.distanceTo(p) <= tolerance) return TURN
        val i = grips.indices.minByOrNull { grips[it].distanceTo(p) }
        if (i != null && grips[i].distanceTo(p) <= tolerance) return i
        if (path != null) {
            for (j in 1..path.lastIndex) {
                val a = path[j - 1]
                val d = path[j] - a
                val t = ((p.x - a.x) * d.x + (p.y - a.y) * d.y) / (d.x * d.x + d.y * d.y).coerceAtLeast(.01)
                if ((a + d * t.coerceIn(0.0, 1.0)).distanceTo(p) <= tolerance) return MOVE_MARK
            }
            return null
        }
        return if (box.outset(2.0 / ratio).contains(transform.inverted().map(p))) MOVE_MARK else null
    }

    fun change(grip: Int, start: Pt, end: Pt, reset: Boolean): Mark {
        if (grip == TURN && mark is Mark.Label) {
            fun direction(p: Pt) = atan2(p.y - box.centerY, p.x - box.centerX)
            val angle = mark.angle + direction(end) - direction(start)
            return mark.copy(angle = if (reset) 0.0 else atan2(sin(angle), cos(angle)))
        }
        if (grip == MOVE_MARK) {
            val dx = (end.x - start.x).coerceIn(min(0.0, area.left - box.x), max(0.0, area.right - box.right))
            val dy = (end.y - start.y).coerceIn(min(0.0, area.top - box.y), max(0.0, area.bottom - box.bottom))
            val by = Pt(dx, dy)
            return when (mark) {
                is Mark.Arrow -> mark.copy(from = mark.from + by, to = mark.to + by)
                is Mark.Polyline -> mark.copy(points = mark.points.map { it + by })
                is Mark.Brush -> mark.copy(points = mark.points.map { it + by })
                is Mark.Label -> mark.copy(at = box.topLeft + by, bounds = area)
                is Mark.Box -> mark.copy(rect = box.translate(dx, dy))
                is Mark.Mosaic -> mark.copy(rect = box.translate(dx, dy))
            }
        }
        val p = Pt(end.x.coerceIn(area.x, area.right), end.y.coerceIn(area.y, area.bottom))
        if (mark is Mark.Arrow) {
            if (p.distanceTo(grips[1 - grip]) < 2) return mark
            return if (grip == 0) mark.copy(from = p) else mark.copy(to = p)
        }
        if (mark is Mark.Polyline) {
            if (grips.getOrNull(grip - 1) == p || grips.getOrNull(grip + 1) == p) return mark
            return mark.copy(points = grips.toMutableList().apply { set(grip, p) })
        }
        val anchor = grips[(grip + 2) % 4]
        if (mark is Mark.Label) {
            val scale = anchor.distanceTo(p) / anchor.distanceTo(grips[grip]).coerceAtLeast(1.0)
            val size = (scale * mark.size).coerceIn(5.0, min(1024.0, max(5.0, area.h / 1.55)))
            val center = if (reset) box.center else anchor + (box.center - anchor) * (size / mark.size)
            return mark.copy(at = center - Pt(size * mark.advance, size * 1.55) * .5, bounds = area,
                angle = if (reset) 0.0 else angle, size = size)
        }
        val r = Rect.fromPoints(anchor, p)
        if (r.w < 1 || r.h < 1) return mark
        return when (mark) {
            is Mark.Box -> mark.copy(rect = r)
            is Mark.Mosaic -> mark.copy(rect = r)
            is Mark.Brush -> mark.copy(points = mark.points.map {
                Pt(r.x + (it.x - box.x) * r.w / max(1.0, box.w), r.y + (it.y - box.y) * r.h / max(1.0, box.h))
            })
            else -> mark
        }
    }

    fun draw(c: Canvas, view: Viewport) = with(c) {
        val points = grips.map(view::point)
        val outline = VectorPath {
            if (path == null) {
                moveTo(points.first())
                for (i in 1..points.lastIndex) lineTo(points[i])
                close()
            }
            if (turn != null) {
                val bottom = transform.map(Edge.S.anchor(box))
                moveTo(view.point(if (pole.distanceTo(turn) < bottom.distanceTo(turn)) pole else bottom))
                lineTo(view.point(turn))
            }
        }
        stroke(outline, darkMint, 2.3)
        stroke(outline, mint, 1.0)
        for (p in points) {
            circle(p, 4.4, darkMint)
            circle(p, 3.1, white)
        }
        if (turn != null) {
            circle(view.point(turn), 6.0, darkMint)
            circle(view.point(turn), 4.4, mint)
        }
    }
}
