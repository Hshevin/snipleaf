package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.ColorInput
import io.github.hshevin.marki.design.ColorPickerState
import io.github.hshevin.marki.design.colorPicker
import io.github.hshevin.pinleaf.ColorPanel
import io.github.hshevin.pinleaf.Effect
import io.github.hshevin.pinleaf.Mods
import io.github.hshevin.pinleaf.Viewport
import kotlin.math.*

private val palette = Colors(
    paper = Rgba(29, 34, 42), text = Rgba(246, 249, 252), secondary = Rgba(178, 190, 201),
    disabled = Rgba(128, 139, 150), hairline = Rgba(71, 81, 93), outline = Rgba(89, 102, 116),
    hover = Rgba(52, 64, 75), pressed = Rgba(38, 86, 77), strong = Rgba(98, 229, 182),
    onStrong = Rgba(12, 58, 49), danger = Rgba(255, 136, 132),
)

/** Borrow the capture canvas for one frame. No independent window, focus loop or clipboard. */
internal class InkPanel(initial: Rgba) : ColorPanel {
    override var accepted: Boolean? = null
        private set
    private val picker = ColorPickerState(initial, onConfirm = { accepted = true }, onCancel = { accepted = false })
    override val draft get() = picker.draft
    private val controls = Controls {}.apply { enableSemantics() }
    private var editing: ColorInput? = null
    private var lastField = -1
    private var request: Effect.Input? = null
    internal var frame = Rect(0.0, 0.0, 0.0, 0.0)
        private set
    private var scale = 1.0

    override fun paint(canvas: Canvas, view: Viewport, selection: Rect, density: Double) {
        val screen = view.bounds
        val margin = minOf(10.0, screen.w / 16, screen.h / 16)
        val safe = screen.outset(-margin)
        val w = safe.w.coerceIn(212.0, 318.0)
        val h = safe.h.coerceIn(264.0, 306.0)
        val ratio = minOf(1.0, safe.w / w, safe.h / h)
        val width = w * ratio
        val height = h * ratio
        // Image zoom changes on replay. Always snap the controls to the display's own pixel grid.
        val device = density.coerceAtLeast(1.0)
        fun snap(p: Double) = round(p * device) / device
        fun at(x: Double, y: Double) = Rect(snap(x.coerceIn(safe.x, max(safe.x, safe.right - width))),
            snap(y.coerceIn(safe.y, max(safe.y, safe.bottom - height))), width, height)
        val next = with(selection) {
            listOf(at(right - width, bottom + 10), at(right - width, top - height - 10),
                at(right + 10, bottom - height), at(left - width - 10, bottom - height))
                .minBy { it.intersection(this)?.let { overlap -> overlap.w * overlap.h } ?: 0.0 }
        }
        if (next != frame) controls.cancel()
        frame = next
        scale = ratio
        val area = Rect(0.0, 0.0, w, h)
        canvas.transformed(Affine.translation(next.x, next.y) * Affine.scale(ratio)) {
            val scene = controls.scene(canvas, palette, ratio * device)
            controls.describe(scene, area) {
                scene.colorPicker("ink", area, picker) { field, edit ->
                    editing = field
                    lastField = field.ordinal
                    request = Effect.Input(frame.topLeft + edit.topLeft * scale, 13.0,
                        picker.text(field), max(70.0, edit.w * scale + 8))
                }
            }
        }
    }

    private fun local(at: Pt) = (at - frame.topLeft) * (1 / scale)
    private fun input() = request?.also { request = null } ?: Effect.None
    override fun down(at: Pt) {
        if (editing != null) return
        if (!frame.contains(at)) picker.cancel() else controls.press(local(at))
    }

    override fun move(at: Pt) { if (editing == null) controls.move(local(at)) }
    override fun up(at: Pt): Effect {
        if (editing == null) controls.release(local(at))
        return input()
    }

    override fun key(name: String, mods: Mods): Effect {
        if (editing != null) return Effect.None
        val escape = name == "escape" || name == "secondary"
        if (controls.pressed) {
            if (escape) controls.cancel()
        } else if (escape) picker.cancel()
        else if (name == "tab" && !mods.primary && !mods.alt) {
            val fields = controls.semantics.nodes.filter { it.info.role == Role.FIELD }
            if (fields.isNotEmpty()) {
                val next = if (lastField < 0) (if (mods.shift) fields.lastIndex else 0)
                    else (lastField + fields.size + if (mods.shift) -1 else 1) % fields.size
                controls.perform(fields[next].serial, Act.FOCUS, null)
            }
        } else picker.key(Key(name, command = mods.primary, shift = mods.shift, alt = mods.alt))
        return input()
    }

    override fun text(value: String?) {
        val field = editing ?: return
        editing = null
        if (value != null) picker.edit(field, value.takeIf { it.length <= 32 }.orEmpty())
    }

    override fun interrupt() = controls.cancel()
    override fun close() {
        editing = null
        request = null
        controls.clear()
    }
}
