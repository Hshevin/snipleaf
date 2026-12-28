package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

sealed interface Mark {
    fun draw(canvas: Canvas, cache: MosaicCache)

    class Box(val rect: Rect, val color: Rgba, val width: Double) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache) {
            canvas.stroke(roundRect(rect, 0.0), color, width)
        }
    }

    class Arrow(val from: Pt, val to: Pt, val color: Rgba, val width: Double) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache) {
            val direction = (to - from).normalized()
            val perpendicular = direction.perp()
            val length = min(from.distanceTo(to) * .64, width * 4.6 + 4)
            val ear = to - direction * length
            val side = perpendicular * (length * .44)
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

    class Brush(points: List<Pt>, val color: Rgba, val width: Double) : Mark {
        private val first = points.first()
        private val path = if (points.size <= 1) null else VectorPath {
            moveTo(first)
            for (i in 1 until points.lastIndex) quadTo(points[i], (points[i] + points[i + 1]) * .5)
            lineTo(points.last())
        }
        override fun draw(canvas: Canvas, cache: MosaicCache) {
            if (path == null) canvas.circle(first, width / 2, color) else canvas.stroke(path, color, width)
        }
    }

    class Label(val at: Pt, val words: String, val color: Rgba, val size: Double, val bounds: Rect) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache) {
            val w = (canvas.labelWidth(words, size, true) ?: (words.length * size)) + size * .25
            val box = Rect(at.x, at.y, w, size * 1.55).inside(bounds)
            val shadow = if (color.luminance() > .35) Rgba(0, 0, 0, 142) else Rgba(255, 255, 255, 164)
            canvas.text(words, box.translate(0.0, max(1.0, size * .06)), size, shadow, true, false)
            canvas.text(words, box, size, color, true, false)
        }
    }

    class Mosaic(val rect: Rect, val block: Int) : Mark {
        override fun draw(canvas: Canvas, cache: MosaicCache) = cache.draw(canvas, rect, block)
    }
}

/** Build one tiny, averaged grid per block size. Drawing a longer stroke never re-reads a clipboard. */
class MosaicCache(private val source: RasterImage) : AutoCloseable {
    private val grids = mutableMapOf<Int, RasterImage>()

    private fun grid(block: Int): RasterImage {
        val w = (source.width + block - 1) / block
        val h = (source.height + block - 1) / block
        val bytes = ByteArray(w * h * 4)
        var i = 0
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (dy in 1..5 step 2) for (dx in 1..5 step 2) {
                val c = source.pixel(min(x * block + dx * block / 6, source.width - 1),
                    min(y * block + dy * block / 6, source.height - 1))
                r += c.r
                g += c.g
                b += c.b
            }
            bytes[i++] = (r / 9).toByte()
            bytes[i++] = (g / 9).toByte()
            bytes[i++] = (b / 9).toByte()
            bytes[i++] = -1
        }
        return RasterImage.fromRgba(w, h, bytes)
    }

    fun draw(canvas: Canvas, rect: Rect, block: Int) {
        val image = grids.getOrPut(block) { grid(block) }
        canvas.image(image, rect, Rect(rect.x / block, rect.y / block, rect.w / block, rect.h / block),
            sampling = ImageSampling.NEAREST)
    }

    override fun close() {
        for (image in grids.values) image.close()
        grids.clear()
    }
}
