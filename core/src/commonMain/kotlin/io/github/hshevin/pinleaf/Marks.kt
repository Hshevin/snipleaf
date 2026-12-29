package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

sealed interface Mark {
    fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect = cache.bounds)

    data class Box(val rect: Rect, val color: Rgba, val width: Double) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect) {
            if (color.a == 255) return canvas.stroke(roundRect(rect, 0.0), color, width)
            // Some renderers blend both incident strokes at a join. One ring applies alpha once.
            canvas.fill(VectorPath {
                roundRect(rect.outset(width / 2), 0.0).replay(this)
                if (rect.w > width && rect.h > width) {
                    val hole = rect.outset(-width / 2)
                    moveTo(hole.topLeft)
                    lineTo(Pt(hole.left, hole.bottom))
                    lineTo(Pt(hole.right, hole.bottom))
                    lineTo(Pt(hole.right, hole.top))
                    close()
                }
            }, color)
        }
    }

    data class Arrow(val from: Pt, val to: Pt, val color: Rgba, val width: Double) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect) {
            val direction = (to - from).normalized()
            val perpendicular = direction.perp()
            val length = min(from.distanceTo(to) * .64, width * 4.6 + 4)
            val ear = to - direction * length
            val side = perpendicular * (length * .44)
            if (color.a < 255) {
                if (length <= 0) return
                // Join the shaft and head before compositing, including the round tail cap.
                val radius = min(width * .5, length * .44)
                val edge = perpendicular * radius
                val join = ear + direction * ((length - radius / .44) * .20)
                val tail = from - direction * radius
                val curve = direction * (radius * .55228475)
                canvas.fill(VectorPath {
                    moveTo(to)
                    lineTo(ear + side)
                    lineTo(join + edge)
                    lineTo(from + edge)
                    cubicTo(from + edge - curve, tail + edge * .55228475, tail)
                    cubicTo(tail - edge * .55228475, from - edge - curve, from - edge)
                    lineTo(join - edge)
                    lineTo(ear - side)
                    close()
                }, color)
                return
            }
            canvas.stroke(VectorPath {
                moveTo(from)
                lineTo(ear + direction * (length * .28))
            }, color, width)
            canvas.fill(VectorPath {
                moveTo(to)
                lineTo(ear + side)
                lineTo(ear + direction * (length * .20))
                lineTo(ear - side)
                close()
            }, color)
        }
    }

    data class Brush(val points: List<Pt>, val color: Rgba, val width: Double) : Mark {
        private val first = points.first()
        private val path = if (points.size <= 1) null else VectorPath {
            moveTo(first)
            for (i in 1 until points.lastIndex) quadTo(points[i], (points[i] + points[i + 1]) * .5)
            lineTo(points.last())
        }
        override fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect) {
            if (path == null) canvas.circle(first, width / 2, color) else canvas.stroke(path, color, width)
        }
    }

    data class Polyline(val points: List<Pt>, val color: Rgba, val width: Double, val arrow: Boolean = false) : Mark {
        init { require(points.size >= 2) }
        private val path = VectorPath {
            moveTo(points.first())
            for (i in 1..(points.lastIndex - if (arrow) 1 else 0)) lineTo(points[i])
        }
        override fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect) {
            if (!arrow || points.size > 2) canvas.stroke(path, color, width)
            if (arrow) Arrow(points[points.lastIndex - 1], points.last(), color, width).draw(canvas, cache, clip)
        }
    }

    data class Label(
        val at: Pt, val words: String, val color: Rgba, val size: Double, val bounds: Rect,
        val angle: Double = 0.0, val advance: Double = measureAdvance(words, size),
    ) : Mark {
        // Use the same physical-pixel frame for hit tests, preview and export, even before first paint.
        val box = Rect(at.x, at.y, advance * size, size * 1.55).inside(bounds)
        override fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect) {
            val shadow = if (color.luminance() > .35) Rgba(0, 0, 0, 105) else Rgba(255, 255, 255, 164)
            canvas.transformed(rotation(box.center, angle)) {
                canvas.text(words, box.translate(0.0, max(1.0, size * .045)), size, shadow.scaleAlpha(color.a / 255.0), true, false)
                canvas.text(words, box, size, color, true, false)
            }
        }
    }

    data class Mosaic(val rect: Rect, val block: Int) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache, clip: Rect) = cache.draw(canvas, rect, block, clip)
    }
}

/**
 * Cache the colour of complete cells, never the colour of partial ones. A partially selected
 * cell must only sample the visible part of this annotation, including after a crop adjustment.
 * The preview and the exported bitmap use the same grid and nearest-neighbour filter.
 */
class MosaicCache(private val source: RasterImage) : AutoCloseable {
    internal val bounds get() = source.bounds
    private data class Key(val rect: Rect, val block: Int)
    private val thumbnails = linkedMapOf<Key, RasterImage>()
    private var step = 0
    private var completeCells = IntArray(0)

    private fun average(left: Int, top: Int, right: Int, bottom: Int): Int {
        var r = 0
        var g = 0
        var b = 0
        for (dy in 1..5 step 2) for (dx in 1..5 step 2) {
            val c = source.pixel(left + dx * (right - left) / 6, top + dy * (bottom - top) / 6)
            r += c.r
            g += c.g
            b += c.b
        }
        return (255 shl 24) or ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
    }

    private fun grid(box: Rect, block: Int, x0: Int, y0: Int): RasterImage {
        val stride = (source.width + block - 1) / block
        if (step != block) {
            step = block
            completeCells = IntArray(stride * ((source.height + block - 1) / block))
        }
        val w = (box.right.toInt() + block - 1) / block - x0
        val h = (box.bottom.toInt() + block - 1) / block - y0
        val bytes = ByteArray(w * h * 4)
        var i = 0
        for (y in y0 until y0 + h) for (x in x0 until x0 + w) {
            val l = max(x * block, box.x.toInt())
            val t = max(y * block, box.y.toInt())
            val r = min((x + 1) * block, box.right.toInt())
            val b = min((y + 1) * block, box.bottom.toInt())
            val full = r - l == block && b - t == block
            val idx = y * stride + x
            val cached = if (full) completeCells[idx] else 0
            val color = if (cached != 0) cached else average(l, t, r, b).also { if (full) completeCells[idx] = it }
            bytes[i++] = (color ushr 16).toByte()
            bytes[i++] = (color ushr 8).toByte()
            bytes[i++] = color.toByte()
            bytes[i++] = -1
        }
        return RasterImage.fromRgba(w, h, bytes)
    }

    fun draw(canvas: Canvas, rect: Rect, block: Int, clip: Rect = source.bounds) {
        require(block in 1..32767)
        val box = rect.intersection(clip)?.intersection(source.bounds) ?: return
        val x0 = box.x.toInt() / block
        val y0 = box.y.toInt() / block
        val key = Key(box, block)
        val image = thumbnails[key] ?: grid(box, block, x0, y0).also {
            if (thumbnails.size == 4) thumbnails.remove(thumbnails.keys.first())?.close()
            thumbnails[key] = it
        }
        canvas.image(image, box, Rect(box.x / block - x0, box.y / block - y0, box.w / block, box.h / block),
            sampling = ImageSampling.NEAREST)
    }

    override fun close() {
        for (image in thumbnails.values) image.close()
        thumbnails.clear()
        completeCells = IntArray(0)
        step = 0
    }
}
