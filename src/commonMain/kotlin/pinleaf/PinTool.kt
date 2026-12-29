package pinleaf

import io.github.hshevin.marki.*

/** Exactly one binding per native window. Reopening a pin never restores passthrough. */
internal class PinTool(
    private val pin: Pin,
    private val window: ToolWindow,
    private val redraw: () -> Unit,
) : AutoCloseable {
    private var hint: Cancellation? = null
    private var before: Pin.ViewSize? = null
    private var observed: Pt? = null
    val dragging get() = before != null
    val passthrough get() = window.mousePassthrough

    fun edge(at: Pt, density: Double): ResizeEdge? {
        if (passthrough == true || window.resizeMode == ResizeMode.UNAVAILABLE) return null
        val size = window.size ?: return null
        // Preserve a central move target on tiny or padded windows.
        return window.hit(at, minOf(6 * density.coerceIn(1.0, 4.0), size.x * .25, size.y * .25))
    }

    fun begin(at: Pt, density: Double, button: Int, time: UInt): ResizeMode {
        val handle = edge(at, density) ?: return ResizeMode.UNAVAILABLE
        val initial = window.size ?: return ResizeMode.UNAVAILABLE
        val limits = if (window.resizeMode == ResizeMode.HOST) pin.resizeLimits() else ResizeLimits()
        val mode = window.beginResize(handle, at, limits, button, time)
        if (mode != ResizeMode.UNAVAILABLE) {
            observed = initial
            if (mode == ResizeMode.HOST) before = pin.viewSize()
            pin.stopInspecting()
        }
        return mode
    }

    fun move(delta: Pt) {
        if (dragging && window.resizeBy(delta)) allocated()
    }

    // GTK reports allocations asynchronously, including after the final pointer release.
    fun allocated() {
        val last = observed ?: return
        val size = window.size ?: return
        if (size != last) {
            observed = size
            pin.resized(size)
        }
    }

    fun end(cancel: Boolean) {
        val original = before ?: return
        before = null
        if (cancel) observed = null
        val restored = window.endResize(cancel)
        if (cancel && restored) pin.revertResize(original)
        else if (cancel) window.size?.let(pin::resized)
        else allocated()
    }

    /** The next allocation belongs to an explicit rotate/zoom/reset instead of the drag. */
    fun programmatic() { observed = null }

    fun toggleInput(): Boolean {
        val current = passthrough ?: return false
        if (current) return restoreInput()
        MainLoop.start()
        if (!window.setMousePassthrough(true)) return false
        pin.stopInspecting()
        hint = MainLoop.after(1900) {
            hint = null
            redraw()
        }
        redraw()
        return true
    }

    fun restoreInput(): Boolean {
        if (!window.restoreMousePassthrough() || passthrough != false) return false
        hint?.cancel()
        hint = null
        redraw()
        return true
    }

    // Draw only during the first seconds, never into Pin.export or the stored bitmap.
    fun paintHint(canvas: Canvas, w: Double, h: Double, density: Double) {
        if (hint == null) return
        val scale = density.coerceIn(1.0, 4.0)
        val width = w / scale
        val height = h / scale
        val (title, span) = when {
            height < 35 || width < 89 -> return
            width >= 220 -> "鼠标穿透  ·  从常驻菜单恢复" to 208.0
            width >= 150 -> "鼠标穿透  ·  X 恢复" to 138.0
            else -> "已穿透" to 78.0
        }
        val bg = Rgba(29, 34, 42)
        val x = (width - span) * .5
        val y = height - 22
        canvas.transformed(Affine.scale(scale)) {
            canvas.fill(Rect(x + 13, y - 13, span - 26, 26.0), bg)
            canvas.circle(Pt(x + 13, y), 13.0, bg)
            canvas.circle(Pt(x + span - 13, y), 13.0, bg)
            canvas.circle(Pt(x + 14, y), 3.5, Rgba(98, 229, 182))
            canvas.text(title, Rect(x + 21, y - 13, span - 30, 26.0), 12.0, Rgba(246, 249, 252), true, true)
        }
    }

    override fun close() {
        hint?.cancel()
        hint = null
        window.close()
    }
}
