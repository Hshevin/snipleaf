package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

private val shade = Rgba(6, 15, 23, 96)

internal class SizeBadge(view: Viewport, area: Crop, bar: Toolbar?, strip: Rect? = null) {
    val text = "${area.width} × ${area.height}"
    private val positions: List<Rect>
    init {
        val box = view.display(area)
        val width = text.length * 8.0 + 20
        val safe = view.bounds.outset(-6.0)
        val options = mutableListOf(
            Rect(box.x, box.y - 34, width, 25.0), Rect(box.x, box.bottom + 10, width, 25.0),
            Rect(box.x + 10, box.y + 10, width, 25.0), Rect(box.right - width - 10, box.y + 10, width, 25.0)
        )
        // A crop against a screen corner can leave all four preferred positions under the bar.
        if (bar != null) {
            val span = bar.palette?.union(bar.frame) ?: bar.frame
            options += Rect(span.x - width - 8, span.centerY - 12.5, width, 25.0)
            options += Rect(span.right + 8, span.centerY - 12.5, width, 25.0)
            options += Rect(span.right - width, span.top - 33, width, 25.0)
            options += Rect(span.right - width, span.bottom + 8, width, 25.0)
        } else {
            options += Rect(box.x - width - 16, box.y, width, 25.0)
            options += Rect(box.right + 16, box.y, width, 25.0)
        }
        positions = options.map { it.inside(safe) }.filter { candidate ->
            bar?.frame?.outset(2.0)?.intersects(candidate) != true && bar?.palette?.intersects(candidate) != true &&
                strip?.outset(2.0)?.intersects(candidate) != true
        }.sortedBy { it.intersection(box)?.let { r -> r.w * r.h } ?: 0.0 }
    }
    fun at(pointer: Pt?) = positions.firstOrNull { pointer == null || it.distanceTo(pointer) > 6.0 }
}

fun Editor.paint(canvas: Canvas) = paintOverlay(canvas, 1.0)

internal fun Editor.paintOverlay(canvas: Canvas, density: Double) = with(canvas) {
    skin = host?.skin ?: Skin.Leaf
    val bounds = view.bounds
    val image = view.image
    if (image != bounds) fill(bounds, ink)
    image(source, image, sampling = ImageSampling.NEAREST)
    val box = selection
    if (box == null) {
        fill(bounds, shade)
        val hint = Rect(bounds.centerX - 106, 36.0, 212.0, 36.0).inside(bounds)
        if (pointer?.let { !hint.outset(15.0).contains(it) } != false) {
            panel(hint, 18.0)
            circle(Pt(hint.x + 18, hint.centerY), 4.0, mint)
            text("拖动框选", Rect(hint.x + 30, hint.y, 68.0, hint.h), 14.0, white, true, false)
            fill(Rect(hint.x + 108, hint.y + 10, 1.0, 16.0), line)
            text("Esc  取消", Rect(hint.x + 122, hint.y, 78.0, hint.h), 13.0, muted, false, true)
        }
    } else {
        // Four strips avoid a full-screen transparency layer and keep the selected pixels untouched.
        fill(Rect(0.0, 0.0, bounds.w, box.y), shade)
        fill(Rect(0.0, box.bottom, bounds.w, max(0.0, bounds.h - box.bottom)), shade)
        fill(Rect(0.0, box.y, box.x, box.h), shade)
        fill(Rect(box.right, box.y, max(0.0, bounds.w - box.right), box.h), shade)
        save()
        clip(box)
        transformed(Affine.translation(image.x, image.y) * Affine.scale(view.ratio)) {
            val clip = checkNotNull(crop).rect
            for (i in marks.indices) preview(i)?.draw(this, mosaic, clip)
            draft?.draw(this, mosaic, clip)
        }
        restore()
        stroke(roundRect(box.outset(1.0), 0.0), Rgba(3, 35, 37, 180), 2.5)
        stroke(roundRect(box.outset(.55), 0.0), skin.outline, 1.4)
        if (!drawing && !adjusting && !hideTools) for (edge in Edge.entries) {
            if (!edge.visible(box)) continue
            val p = edge.grip(box)
            val dot = Rect(p.x - 3.5, p.y - 3.5, 7.0, 7.0)
            fill(roundRect(dot.outset(1.0), 2.5), skin.gripEdge)
            fill(roundRect(dot, 1.7), skin.grip)
        }
        editFrame?.draw(this, view)
        for (point in chain) {
            circle(view.point(point), 3.5, darkMint)
            circle(view.point(point), 2.1, mint)
        }
        val bar = toolbar
        val info = badge
        val label = info?.at(pointer)
        if (label != null) {
            panel(label, 7.0)
            fixed(info.text, label, 12.0, white, true)
        }
        if (bar != null) paintBar(bar, this@paintOverlay)
        if (strip != null) host?.paint(this, pointer)
    }
    picker?.let { it.paint(canvas, view, checkNotNull(selection), density); return@with }
    replay?.let {
        val r = Rect(bounds.centerX - 104, 12.0, 208.0, 28.0).inside(bounds)
        if (pointer?.let { p -> r.distanceTo(p) > 10 } != false && toolbar?.frame?.intersects(r) != true) {
            panel(r, 12.0)
            text(it, r, 12.0, white, true, true)
        }
    }
    if (magnifying) pointer?.let { p ->
        if (view.image.contains(p) && toolbar?.covers(p) != true && (strip == null || host?.cursor(p) == null)) {
            pixelLens(source, view.pixel(p), p, bounds, rgb, copied)
            if (precision) {
                val cross = VectorPath {
                    moveTo(p - Pt(11.0, 0.0)); lineTo(p + Pt(11.0, 0.0))
                    moveTo(p - Pt(0.0, 11.0)); lineTo(p + Pt(0.0, 11.0))
                }
                stroke(cross, darkMint, 3.0)
                stroke(cross, mint, 1.3)
            }
        }
    }
}

fun Rgba.notation(rgb: Boolean) = if (rgb) "rgb($r, $g, $b)" else Rgba.toHex(this).uppercase()

/** The magnifier always reads original pixels. The optional axes map display steps to source steps. */
fun Canvas.pixelLens(source: RasterImage, point: Pt, p: Pt, bounds: Rect, rgb: Boolean, copied: Boolean,
    axes: Affine = Affine(),
) {
    val x = point.x.toInt().coerceIn(0, source.width - 1)
    val y = point.y.toInt().coerceIn(0, source.height - 1)
    val color = source.pixel(x, y)
    val w = if (rgb) 178.0 else 120.0
    val h = 108.0
    val scale = minOf(1.0, (bounds.w - 6) / w, (bounds.h - 6) / h)
    if (scale <= 0) return
    val panel = Rect(if (p.x + w * scale + 28 < bounds.right) p.x + 21 else p.x - 21 - w * scale,
        if (p.y + h * scale + 32 < bounds.bottom) p.y + 22 else p.y - h * scale - 22,
        w * scale, h * scale).inside(bounds.outset(-3.0))
    transformed(Affine.translation(panel.x, panel.y) * Affine.scale(scale)) {
        val frame = Rect(0.0, 0.0, w, h)
        panel(frame, 10.0)
        val grid = Rect(frame.centerX - 55, 5.0, 110.0, 70.0)
        fill(grid, Rgba(52, 62, 71))
        if (axes == Affine()) {
            image(source, grid, Rect(x - 5.0, y - 3.0, 11.0, 7.0), sampling = ImageSampling.NEAREST)
        } else {
            for (j in -3..3) for (i in -5..5) {
                val offset = axes.map(Pt(i.toDouble(), j.toDouble()))
                val px = x + offset.x.roundToInt()
                val py = y + offset.y.roundToInt()
                if (px in 0 until source.width && py in 0 until source.height)
                    fill(Rect(grid.centerX + i * 10 - 5, grid.centerY + j * 10 - 5, 10.0, 10.0), source.pixel(px, py))
            }
        }
        for (i in 1..10) fill(Rect(grid.x + i * 10, grid.y, .65, grid.h), Rgba(0, 0, 0, 55))
        for (i in 1..6) fill(Rect(grid.x, grid.y + i * 10, grid.w, .65), Rgba(0, 0, 0, 55))
        val pixel = Rect(grid.centerX - 5, grid.centerY - 5, 10.0, 10.0)
        stroke(roundRect(pixel, 0.0), darkMint, 3.5)
        stroke(roundRect(pixel, 0.0), mint, 1.8)
        val swatch = Rect(11.0, frame.bottom - 23, 13.0, 13.0)
        fill(roundRect(swatch, 3.0), color)
        stroke(roundRect(swatch, 3.0), muted, .8)
        val label = Rect(26.0, frame.bottom - 30, w - 31, 27.0)
        if (copied) text("已复制", label, 12.0, mint, true, true)
        else fixed(color.notation(rgb), label, if (rgb) 11.7 else 12.5, white, true)
    }
}
