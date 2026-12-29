package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.notation
import io.github.hshevin.pinleaf.pixelLens
import kotlin.math.*

/** Exact quarter turns and reflections. No interpolation or accumulated floating-point rotation. */
internal data class Orientation(val turns: Int = 0, val mirrored: Boolean = false) {
    init { require(turns in 0..3) }
    val odd get() = turns % 2 == 1
    val axes = when (turns) {
        1 -> Affine(0.0, 1.0, -1.0, 0.0)
        2 -> Affine.scale(-1.0)
        3 -> Affine(0.0, -1.0, 1.0, 0.0)
        else -> Affine()
    } * Affine.scale(if (mirrored) -1.0 else 1.0, 1.0)
    val inverse = axes.inverted()

    fun rotate(clockwise: Boolean) = copy(turns = (turns + if (clockwise) 1 else 3) % 4)
    fun flip(vertical: Boolean) = Orientation(((if (vertical) 6 else 4) - turns) % 4, !mirrored)
    fun size(original: Pt) = if (odd) Pt(original.y, original.x) else original

    fun draw(c: Canvas, image: RasterImage, box: Rect, sampling: ImageSampling) {
        val (w, h) = size(Pt(box.w, box.h))
        c.transformed(Affine.translation(box.centerX, box.centerY) * axes) {
            c.image(image, Rect(-w / 2, -h / 2, w, h), sampling = sampling)
        }
    }
}

/** One immutable full-resolution bitmap. Zoom, opacity, thumbnail and inspection affect only the view. */
class Pin(val image: RasterImage, initial: Pt) : AutoCloseable {
    private companion object { const val MIN_TARGET = 24.0 }

    val base: Pt
    var zoom = 1.0
        private set
    var opacity = 1.0
        private set
    internal var orientation = Orientation()
        private set
    var thumbnail = false
        private set
    internal var group = 1
    // In-memory only. Restored pins contain just the rendered pixels.
    internal var original: String? = null
    internal var origin: Pt? = null
    internal var visible = false
    internal var reopening = false
    internal var inspecting = false
        private set
    private var pointer: Pt? = null
    private var sourcePoint: Pt? = null
    internal var contextColor: String? = null
        private set
    private var rgb = false
    private var copied = false

    // A compositor can choose a different outer aspect ratio. Keep this separate from zoom.
    private var allocation: Pt? = null
    private val display: Pt get() {
        val full = orientation.size(base * zoom)
        if (!thumbnail) return full
        return full * minOf(.5, 180.0 / full.x, 120.0 / full.y)
    }
    val size get() = allocation ?: display.let { Pt(max(MIN_TARGET, it.x), max(MIN_TARGET, it.y)) }
    val pixelSize get() = orientation.size(Pt(image.width.toDouble(), image.height.toDouble()))

    init {
        require(initial.x.isFinite() && initial.y.isFinite() && initial.x > 0 && initial.y > 0)
        val larger = max(initial.x, initial.y)
        base = initial * (larger.coerceIn(44.0, 8192.0) / larger)
    }

    fun adjust(steps: Double, alpha: Boolean) {
        if (!steps.isFinite()) return
        if (alpha) opacity = (opacity + steps * .10).coerceIn(.15, 1.0)
        else {
            stopInspecting()
            thumbnail = false
            allocation = null
            val side = max(base.x, base.y)
            val maxZoom = max(zoom, min(16.0, 8192 / side))
            val minZoom = min(zoom, max(.05, 32 / side))
            zoom = (zoom * 1.125.pow(steps.coerceIn(-20.0, 20.0))).coerceIn(minZoom, maxZoom)
            if (abs(zoom - 1.0) < .001) zoom = 1.0
        }
    }

    /** 100% is one image pixel per display pixel even on a new monitor. */
    fun reset(displayScale: Double = 1.0) {
        stopInspecting()
        thumbnail = false
        allocation = null
        opacity = 1.0
        zoom = image.width / (base.x * displayScale.coerceAtLeast(1.0))
    }

    fun toggleThumbnail() { stopInspecting(); allocation = null; thumbnail = !thumbnail }
    fun rotate(clockwise: Boolean) {
        stopInspecting()
        allocation = allocation?.let { Pt(it.y, it.x) }
        orientation = orientation.rotate(clockwise)
    }
    fun flip(vertical: Boolean) { stopInspecting(); orientation = orientation.flip(vertical) }

    internal fun restore(zoom: Double, opacity: Double, thumbnail: Boolean, orientation: Orientation) {
        require(zoom > 0 && zoom * max(base.x, base.y) <= 32768 && opacity in .15..1.0)
        allocation = null
        this.zoom = zoom
        this.opacity = opacity
        this.thumbnail = thumbnail
        this.orientation = orientation
    }

    internal fun resizeLimits(): ResizeLimits {
        val full = orientation.size(base)
        val maximum = maxOf(8192.0, size.x, size.y)
        val ratio = full.x / full.y
        val fits = min(display.x, display.y) >= MIN_TARGET && ratio in (MIN_TARGET / maximum)..(maximum / MIN_TARGET)
        return ResizeLimits(Pt(MIN_TARGET, MIN_TARGET), Pt(maximum, maximum), if (fits) ratio else null)
    }

    internal data class ViewSize(val zoom: Double, val thumbnail: Boolean, val allocation: Pt?)
    internal fun viewSize() = ViewSize(zoom, thumbnail, allocation)
    internal fun revertResize(before: ViewSize) {
        zoom = before.zoom
        thumbnail = before.thumbnail
        allocation = before.allocation
    }

    internal fun resized(outer: Pt) {
        if (outer.x !in 1.0..32768.0 || outer.y !in 1.0..32768.0) return
        val natural = orientation.size(base)
        stopInspecting()
        thumbnail = false
        allocation = outer
        zoom = min(outer.x / natural.x, outer.y / natural.y)
    }

    /** A one-pixel strip still has a usable drag target. Only the view receives the extra margin. */
    internal fun content(width: Double, height: Double): Rect {
        val shown = display
        val fit = if (allocation == null) 1.0 else min(width / shown.x, height / shown.y)
        fun side(available: Double, length: Double): Double {
            if (allocation == null && length >= MIN_TARGET) return available
            return min(available, max(1.0, length * fit))
        }
        val w = side(width, shown.x)
        val h = side(height, shown.y)
        return Rect(floor((width - w) / 2), floor((height - h) / 2), w, h)
    }

    internal fun sample(p: Pt, width: Double, height: Double): Pt? {
        val box = content(width, height)
        if (!box.contains(p) || box.w <= 0 || box.h <= 0) return null
        // Map through the centre of the displayed pixel to avoid reflecting onto the next pixel edge.
        val (w, h) = pixelSize
        val x = floor((p.x - box.x) * w / box.w).coerceIn(0.0, w - 1)
        val y = floor((p.y - box.y) * h / box.h).coerceIn(0.0, h - 1)
        // Keep integer and half-integer coordinates exact across reflection and quarter turns.
        val local = orientation.inverse.map(Pt(x - (w - 1) / 2, y - (h - 1) / 2))
        return local + Pt((image.width - 1) * .5, (image.height - 1) * .5)
    }

    internal fun menuAt(at: Pt, width: Double, height: Double) {
        contextColor = sample(at, width, height)?.let { image.pixel(it.x.toInt(), it.y.toInt()).notation(rgb) }
    }

    internal fun inspect(at: Pt, width: Double, height: Double): Boolean {
        val pixel = sample(at, width, height)
        val changed = pointer != at || sourcePoint != pixel || !inspecting
        pointer = at
        sourcePoint = pixel
        inspecting = true
        if (changed) copied = false
        return changed
    }

    internal fun stopInspecting(): Boolean {
        val was = inspecting
        inspecting = false
        pointer = null
        sourcePoint = null
        copied = false
        return was
    }

    internal fun switchFormat() { rgb = !rgb; copied = false }
    internal fun copyColor(copy: (String) -> Boolean) {
        val p = sourcePoint ?: return
        copied = copy(image.pixel(p.x.toInt(), p.y.toInt()).notation(rgb))
    }

    fun paint(c: Canvas, width: Double, height: Double) {
        val area = content(width, height)
        val bounds = Rect(0.0, 0.0, width, height)
        if (area.w < width || area.h < height) c.fill(bounds, Rgba(31, 39, 49))
        c.fill(area, Rgba(244, 245, 246))
        orientation.draw(c, image, area, if (area.w >= pixelSize.x) ImageSampling.NEAREST else ImageSampling.LINEAR)
        if (inspecting && pointer != null && sourcePoint != null)
            c.pixelLens(image, sourcePoint!!, pointer!!, bounds, rgb, copied, orientation.inverse)
    }

    /** A borrowed export, transformed at native resolution. The receiver must finish synchronously. */
    fun <T> export(block: (RasterImage) -> T): T {
        if (orientation == Orientation()) return block(image)
        val (w, h) = pixelSize
        return offscreen(w.toInt(), h.toInt()) {
            orientation.draw(it, image, Rect(0.0, 0.0, w, h), ImageSampling.NEAREST)
        }.use(block)
    }

    override fun close() { image.close() }
}
