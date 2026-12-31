package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.min

/** Of the editor that is being painted. There is only ever one overlay. */
internal var skin = Skin.Leaf
internal val ink get() = skin.panel
internal val white get() = skin.text
internal val mint get() = skin.accent
internal val muted get() = skin.muted
internal val darkMint get() = skin.onAccent
internal val line get() = skin.line

internal fun roundRect(b: Rect, radius: Double): VectorPath {
    val r = min(radius, min(b.w, b.h) / 2).coerceAtLeast(0.0)
    val k = .55228475 * r
    return VectorPath {
        moveTo(Pt(b.x + r, b.y))
        lineTo(Pt(b.right - r, b.y))
        if (r > 0) cubicTo(Pt(b.right - r + k, b.y), Pt(b.right, b.y + r - k), Pt(b.right, b.y + r))
        lineTo(Pt(b.right, b.bottom - r))
        if (r > 0) cubicTo(Pt(b.right, b.bottom - r + k), Pt(b.right - r + k, b.bottom), Pt(b.right - r, b.bottom))
        lineTo(Pt(b.x + r, b.bottom))
        if (r > 0) cubicTo(Pt(b.x + r - k, b.bottom), Pt(b.x, b.bottom - r + k), Pt(b.x, b.bottom - r))
        lineTo(Pt(b.x, b.y + r))
        if (r > 0) cubicTo(Pt(b.x, b.y + r - k), Pt(b.x + r - k, b.y), Pt(b.x + r, b.y))
        close()
    }
}

internal fun Canvas.panel(b: Rect, radius: Double = 12.0) {
    if (skin.shadow) for (i in 4 downTo 1) fill(roundRect(b.translate(0.0, i * .72).outset(i * 1.13), radius + i), Rgba(0, 10, 18, 12))
    fill(roundRect(b, radius), ink)
    stroke(roundRect(b.outset(-.5), radius - .5), line, 1.0)
}

private fun VectorPath.Builder.m(x: Double, y: Double) = moveTo(Pt(x, y))
private fun VectorPath.Builder.l(x: Double, y: Double) = lineTo(Pt(x, y))

/** All toolbar glyphs use the same twenty-unit grid and round stroke caps. */
private val glyphs = Action.entries.associateWith { item ->
    VectorPath {
        when (item) {
            Action.MOVE -> {
                m(10.0, 2.0); l(10.0, 18.0); m(2.0, 10.0); l(18.0, 10.0)
                m(7.0, 5.0); l(10.0, 2.0); l(13.0, 5.0)
                m(7.0, 15.0); l(10.0, 18.0); l(13.0, 15.0)
                m(5.0, 7.0); l(2.0, 10.0); l(5.0, 13.0)
                m(15.0, 7.0); l(18.0, 10.0); l(15.0, 13.0)
            }
            Action.BOX -> roundRect(Rect(2.5, 4.0, 15.0, 12.0), 1.7).replay(this)
            Action.ARROW -> {
                m(3.5, 16.5); l(16.5, 3.5); m(7.4, 3.5); l(16.5, 3.5); l(16.5, 12.6)
            }
            Action.LINE -> {
                m(2.0, 15.5); l(7.5, 6.0); l(13.5, 13.0); l(18.0, 4.5)
            }
            Action.BRUSH -> {
                m(8.0, 11.0); l(14.9, 2.9)
                cubicTo(Pt(16.9, .7), Pt(19.3, 3.1), Pt(17.1, 5.1))
                l(9.0, 12.0)
                m(9.0, 12.0)
                cubicTo(Pt(10.0, 16.8), Pt(6.6, 18.1), Pt(1.9, 17.0))
                cubicTo(Pt(4.1, 15.6), Pt(2.8, 11.4), Pt(6.0, 10.8))
                quadTo(Pt(7.7, 10.5), Pt(9.0, 12.0))
            }
            Action.TEXT -> {
                m(3.2, 6.5); l(3.2, 3.6); l(16.8, 3.6); l(16.8, 6.5)
                m(10.0, 3.6); l(10.0, 16.5); m(6.8, 16.5); l(13.2, 16.5)
            }
            Action.UNDO, Action.REDO -> {
                m(7.5, 4.0); l(3.0, 8.1); l(7.5, 12.2)
                m(3.0, 8.1); l(11.0, 8.1)
                cubicTo(Pt(15.4, 8.1), Pt(17.0, 10.8), Pt(17.0, 15.7))
            }
            Action.PIN -> {
                m(10.4, 2.3); l(17.7, 9.6)
                m(11.5, 3.4); l(6.8, 7.2); l(3.0, 7.5); l(12.5, 17.0); l(12.8, 13.2); l(16.6, 8.5)
                m(7.8, 12.2); l(2.5, 17.5)
            }
            Action.SAVE -> {
                m(10.0, 2.7); l(10.0, 12.3); m(5.9, 8.4); l(10.0, 12.5); l(14.1, 8.4)
                m(3.0, 12.5); l(3.0, 16.7); l(17.0, 16.7); l(17.0, 12.5)
            }
            Action.CANCEL -> { m(4.5, 4.5); l(15.5, 15.5); m(15.5, 4.5); l(4.5, 15.5) }
            Action.COPY -> { m(3.0, 10.0); l(8.0, 15.0); l(17.3, 5.2) }
            Action.STYLE, Action.MOSAIC -> Unit
        }
    }
}

private fun Canvas.symbol(item: Action, center: Pt, color: Rgba, style: Style) {
    save()
    translate(center.x - 10.0, center.y - 10.0)
    when (item) {
        Action.MOSAIC -> for (x in 0..2) for (y in 0..2)
            fill(Rect(2.0 + 5.6 * x, 2.0 + 5.6 * y, 4.6, 4.6), if ((x + y) % 2 == 0) color else color.scaleAlpha(.36))
        Action.STYLE -> {
            circle(Pt(7.0, 10.0), 7.3, white)
            circle(Pt(7.0, 10.0), 6.0, style.tint)
            circle(Pt(7.0, 10.0), weights[style.weight] * .5, if (style.tint.luminance() > .52 || style.tint.a < 128) ink else white)
            stroke(VectorPath { m(16.5, 9.0); l(19.0, 11.5); l(21.5, 9.0) }, color, 1.4)
        }
        Action.REDO -> transformed(Affine(a = -1.0, tx = 20.0)) { stroke(glyphs.getValue(item), color, 1.75) }
        else -> stroke(glyphs.getValue(item), color, if (item == Action.COPY) 2.2 else 1.75)
    }
    restore()
}

internal fun Canvas.paintBar(bar: Toolbar, editor: Editor) {
    panel(bar.frame)
    bar.palette?.let { panel(it) }
    for (d in bar.dividers) fill(d, line)
    val hover = editor.keyboard ?: editor.pointer?.let(bar::hit)
    for ((button, cell) in bar.cells) {
        val selected = button == hover
        val box = cell.outset(-1.5)
        if (selected) fill(roundRect(box, 7.0), white.withAlpha(if (button == editor.pressing) 60 else 30))
        when (button) {
            is Button.Command -> {
                val item = button.item
                val active = item == editor.tool || item == Action.STYLE && editor.palette
                if (active) fill(roundRect(box, 7.0), mint.withAlpha(38))
                val color = when {
                    active -> mint
                    !editor.enabled(item) -> muted.withAlpha(85)
                    selected && item == Action.CANCEL -> colors[0]
                    else -> white
                }
                if (item == Action.COPY) {
                    fill(roundRect(box, 7.0), if (selected) Rgba(145, 248, 213) else mint)
                    symbol(item, Pt(cell.x + 14.0, cell.centerY), darkMint, editor.style)
                    text(editor.confirmLabel ?: "复制", Rect(cell.x + 24, cell.y, cell.w - 29, cell.h), 12.0, darkMint, true, true)
                } else symbol(item, cell.center, color, editor.style)
            }
            is Button.Color -> {
                if (editor.style.custom == null && editor.style.color == button.index) {
                    circle(cell.center, 11.2, white)
                    circle(cell.center, 9.7, ink)
                }
                if (button.index == colors.lastIndex) circle(cell.center, 8.5, muted)
                circle(cell.center, 8.0, colors[button.index])
            }
            Button.Custom -> {
                val p = cell.center
                val custom = editor.style.custom
                if (custom == null) {
                    for (i in colors.indices) {
                        val angle = i * kotlin.math.PI / 3
                        circle(p + Pt(kotlin.math.cos(angle), kotlin.math.sin(angle)) * 7.0, 3.5, colors[i])
                    }
                } else {
                    circle(p, 11.2, white)
                    circle(p, 9.7, ink)
                    circle(p, 8.0, custom)
                }
                val plus = if (custom != null && custom.luminance() > .52 && custom.a > 160) ink else white
                stroke(VectorPath {
                    moveTo(p - Pt(3.0, 0.0)); lineTo(p + Pt(3.0, 0.0))
                    moveTo(p - Pt(0.0, 3.0)); lineTo(p + Pt(0.0, 3.0))
                }, plus, 1.5)
            }
            is Button.Weight -> {
                if (editor.style.weight == button.index) circle(cell.center, 11.0, mint.withAlpha(50))
                circle(cell.center, weights[button.index] * .8, if (editor.style.weight == button.index) mint else white)
            }
        }
        if (button == editor.keyboard) stroke(roundRect(box, 7.0), mint, 1.6)
    }

    val hit = bar.cells.firstOrNull { it.button == hover } ?: return
    val (title, key) = when (val b = hit.button) {
        is Button.Command -> (if (b.item == Action.COPY) editor.confirmLabel ?: b.item.label else b.item.label) to b.item.shortcut
        is Button.Color -> colorLabels[b.index] to (b.index + 1).toString()
        Button.Custom -> "自定义颜色" to "G"
        is Button.Weight -> listOf("细", "中", "粗")[b.index] to "[ ]"
    }
    val tw = labelWidth(title, 12.0, false) ?: title.length * 12.0
    val kw = (fixedWidth(key, 11.0) ?: key.length * 7.0) + 12.0
    val width = 29.0 + tw + kw
    val safe = editor.view.bounds.outset(-5.0)
    val region = bar.palette?.union(bar.frame) ?: bar.frame
    val below = region.bottom + 7
    val above = region.y - 37
    val y = if (above < safe.y || below + 30 <= safe.bottom && region.y > (editor.selection?.bottom ?: 0.0)) below else above
    val tip = Rect(hit.box.centerX - width / 2, y, width, 30.0).inside(safe)
    if (tip.intersection(region) != null) return
    panel(tip, 8.0)
    text(title, Rect(tip.x + 10, tip.y, tw + 3, tip.h), 12.0, white, false, false)
    val shortcut = Rect(tip.right - 7 - kw, tip.y + 6, kw, 18.0)
    fill(roundRect(shortcut, 4.0), line)
    fixed(key, shortcut, 11.0, mint, true)
}

/** Pinleaf's broken viewfinder and two-tone leaf share a single diagonal. */
fun Canvas.brand(size: Double, mac: Boolean = false, template: Boolean = false) {
    val s = if (mac) size * .81 else size
    val b = (size - s) / 2
    transformed(Affine.translation(b, b) * Affine.scale(s / 100)) {
        if (!template) {
            val shape = roundRect(Rect(0.0, 0.0, 100.0, 100.0), 23.0)
            if (mac) for (i in 1..6) fill(roundRect(Rect(0.0, 2.0, 100.0, 100.0).outset(i * .8), 23.0 + i),
                Rgba(13, 26, 43, 10))
            fill(shape, Rgba(21, 47, 59))
            clipped(shape) {
                for (j in 0..99) fill(Rect(0.0, j.toDouble(), 100.0, 1.05), Rgba(15, 104, 102, 190 - j * 17 / 10))
            }
            stroke(roundRect(Rect(1.0, 1.0, 98.0, 98.0), 22.0), Skin.Leaf.text.withAlpha(50), 1.3)
        }
        val c = if (template) Rgba(0, 0, 0) else Skin.Leaf.text
        stroke(VectorPath {
            m(19.0, 44.0); l(19.0, 27.0); quadTo(Pt(19.0, 19.0), Pt(27.0, 19.0)); l(44.0, 19.0)
            m(56.0, 81.0); l(73.0, 81.0); quadTo(Pt(81.0, 81.0), Pt(81.0, 73.0)); l(81.0, 56.0)
        }, c, if (template) 9.0 else 7.0)
        fill(VectorPath {
            m(34.0, 61.0)
            cubicTo(Pt(28.0, 27.0), Pt(58.0, 32.0), Pt(77.0, 23.0))
            cubicTo(Pt(72.0, 52.0), Pt(67.0, 73.0), Pt(39.0, 66.0))
            l(58.0, 42.0); close()
        }, if (template) c else Skin.Leaf.accent)
        if (!template) fill(VectorPath {
            m(34.0, 61.0)
            cubicTo(Pt(28.0, 27.0), Pt(58.0, 32.0), Pt(77.0, 23.0))
            l(58.0, 42.0); close()
        }, Rgba(188, 254, 211))
        stroke(VectorPath { m(22.0, 78.0); l(32.0, 68.0) }, c, if (template) 9.0 else 7.0)
    }
}
