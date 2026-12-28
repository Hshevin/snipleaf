package io.github.hshevin.pinleaf

import io.github.hshevin.marki.Pt
import io.github.hshevin.marki.Rect
import kotlin.math.*

/** Half-open edges in the source bitmap. A displayed point never becomes an OS desktop coordinate. */
data class Crop(val l: Int, val t: Int, val r: Int, val b: Int) {
    init { require(l >= 0 && t >= 0 && l < r && t < b) }
    val width get() = r - l
    val height get() = b - t
    val rect get() = Rect(l.toDouble(), t.toDouble(), width.toDouble(), height.toDouble())
    fun move(dx: Int, dy: Int, size: Crop): Crop {
        val x = dx.coerceIn(-l, size.r - r)
        val y = dy.coerceIn(-t, size.b - b)
        return Crop(l + x, t + y, r + x, b + y)
    }

    fun resize(edge: Edge, dx: Int, dy: Int, size: Crop) = Crop(
        if (edge.x < 0) (l + dx).coerceIn(0, r - 1) else l,
        if (edge.y < 0) (t + dy).coerceIn(0, b - 1) else t,
        if (edge.x > 0) (r + dx).coerceIn(l + 1, size.r) else r,
        if (edge.y > 0) (b + dy).coerceIn(t + 1, size.b) else b,
    )

    companion object {
        fun between(p: Pt, q: Pt): Crop? {
            val rect = Rect.fromPoints(p, q)
            if (rect.w < 1 || rect.h < 1) return null
            return Crop(rect.x.toInt(), rect.y.toInt(), rect.right.toInt(), rect.bottom.toInt())
        }
    }
}

enum class Cursor { CROSS, ARROW, HAND, GRAB, IBEAM, EW, NS, NWSE, NESW }
enum class Edge(val x: Int, val y: Int, val cursor: Cursor) {
    NW(-1, -1, Cursor.NWSE), NE(1, -1, Cursor.NESW), SW(-1, 1, Cursor.NESW), SE(1, 1, Cursor.NWSE),
    W(-1, 0, Cursor.EW), E(1, 0, Cursor.EW), N(0, -1, Cursor.NS), S(0, 1, Cursor.NS);

    fun anchor(box: Rect) = Pt(box.centerX + box.w * x / 2, box.centerY + box.h * y / 2)
    /** On a very thin selection, keep the grips outside the pixels being inspected. */
    internal fun grip(box: Rect): Pt {
        val anchor = anchor(box)
        if (box.w >= 14 && box.h >= 14) return anchor
        return anchor + Pt(if (box.w < 14) x * 5.0 else 0.0, if (box.h < 14) y * 5.0 else 0.0)
    }
    fun visible(box: Rect) = (x != 0 || box.w >= 40) && (y != 0 || box.h >= 40)

    companion object {
        fun at(box: Rect, p: Pt): Edge? {
            // Leave the centre of a very small selection accessible for a move or double-click.
            if (box.contains(p) && (box.w < 14 || box.h < 14)) return null
            return entries.filter { it.visible(box) }.minByOrNull { it.grip(box).distanceTo(p) }
                ?.takeIf { it.grip(box).distanceTo(p) <= 7.0 }
        }
    }
}

/** Native displays fill the viewport. A portal image may have a different aspect ratio. */
class Viewport(val pixels: Crop, val bounds: Rect) {
    init { require(bounds.w > 0 && bounds.h > 0) }
    val ratio = min(bounds.w / pixels.width, bounds.h / pixels.height)
    val image = Rect(bounds.centerX - pixels.width * ratio / 2, bounds.centerY - pixels.height * ratio / 2,
        pixels.width * ratio, pixels.height * ratio)
    fun display(crop: Crop) = Rect(image.x + crop.l * ratio, image.y + crop.t * ratio, crop.width * ratio, crop.height * ratio)
    fun pixel(p: Pt) = Pt(
        round((p.x - image.x) / ratio).coerceIn(0.0, pixels.r.toDouble()),
        round((p.y - image.y) / ratio).coerceIn(0.0, pixels.b.toDouble()),
    )
    // The mouse stops on the last addressable pixel, one step short of a half-open bound.
    // Snap crop edges only. Do not offset magnifier samples, strokes or whole-crop movement.
    internal fun boundary(p: Pt, raw: Pt) = Pt(
        if (p.x >= bounds.right - 1.0) pixels.r.toDouble() else raw.x,
        if (p.y >= bounds.bottom - 1.0) pixels.b.toDouble() else raw.y,
    )
    fun point(p: Pt) = image.topLeft + p * ratio
}

internal fun Rect.inside(area: Rect): Rect {
    val width = w.coerceAtMost(area.w)
    val height = h.coerceAtMost(area.h)
    return Rect(x.coerceIn(area.x, max(area.x, area.right - width)), y.coerceIn(area.y, max(area.y, area.bottom - height)),
        width, height)
}
