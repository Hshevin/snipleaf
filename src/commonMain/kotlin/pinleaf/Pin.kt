package pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*

/** The view changes size and opacity. The owned bitmap always stays at its original resolution. */
class Pin(val image: RasterImage, initial: Pt) : AutoCloseable {
    private companion object { const val MIN_TARGET = 24.0 }

    val base: Pt
    var zoom = 1.0
        private set
    var opacity = 1.0
        private set
    val size get() = Pt(max(MIN_TARGET, base.x * zoom), max(MIN_TARGET, base.y * zoom))

    init {
        require(initial.x > 0 && initial.y > 0)
        val larger = max(initial.x, initial.y)
        base = initial * (larger.coerceIn(44.0, 8192.0) / larger)
    }

    fun adjust(steps: Double, alpha: Boolean) {
        if (!steps.isFinite()) return
        if (alpha) opacity = (opacity + steps * .10).coerceIn(.15, 1.0)
        else {
            val side = max(base.x, base.y)
            zoom = (zoom * 1.125.pow(steps.coerceIn(-20.0, 20.0))).coerceIn(max(.05, 32 / side), min(16.0, 8192 / side))
            if (abs(zoom - 1.0) < .001) zoom = 1.0
        }
    }

    fun reset() { opacity = 1.0; zoom = 1.0 }

    /** A one-pixel strip still has a usable drag target. Only the view receives the extra margin. */
    internal fun content(width: Double, height: Double): Rect {
        val w = if (base.x * zoom < MIN_TARGET) min(width, max(1.0, base.x * zoom)) else width
        val h = if (base.y * zoom < MIN_TARGET) min(height, max(1.0, base.y * zoom)) else height
        return Rect(floor((width - w) / 2), floor((height - h) / 2), w, h)
    }

    fun paint(c: Canvas, width: Double, height: Double) {
        val area = content(width, height)
        if (area.w < width || area.h < height) c.fill(Rect(0.0, 0.0, width, height), Rgba(31, 39, 49))
        c.fill(area, Rgba(244, 245, 246))
        c.image(image, area, sampling = if (area.w >= image.width) ImageSampling.NEAREST else ImageSampling.LINEAR)
    }

    override fun close() { image.close() }
}
