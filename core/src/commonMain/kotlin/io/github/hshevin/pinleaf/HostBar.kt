package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*

/** Colours of everything Pinleaf draws over the frozen screen. */
class Skin(
    val panel: Rgba, val text: Rgba, val muted: Rgba, val line: Rgba,
    val accent: Rgba, val onAccent: Rgba,
    /** The outline of the selection lies on the dimmed screen and not on a panel. */
    val outline: Rgba = accent,
    val grip: Rgba = text, val gripEdge: Rgba = onAccent,
    val shadow: Boolean = true,
) {
    companion object {
        val Leaf = Skin(Rgba(29, 34, 42), Rgba(246, 249, 252), Rgba(178, 190, 201), Rgba(255, 255, 255, 38),
            Rgba(98, 229, 182), Rgba(12, 58, 49))
    }
}

/**
 * A strip that an embedding host draws and handles itself. Pinleaf docks it to the selection in place of
 * its own confirm group. The host keeps its choices and reads them back when the capture is confirmed.
 * UI thread only. Coordinates are those of the overlay.
 */
interface HostBar {
    val skin: Skin
    /** Width and height. Laid out again whenever it differs. */
    val size: Pt
    /** Pinleaf's annotation tools stand beside the strip while this is true. A tool key sets it. */
    var tools: Boolean
    fun place(frame: Rect, bounds: Rect)
    fun paint(canvas: Canvas, pointer: Pt?)
    /** Null where the host has nothing. An open menu may reach beyond the strip. */
    fun cursor(at: Pt): Cursor?
    /** True when the host takes this press. A press beside an open menu only closes it. */
    fun down(at: Pt): Boolean
    /** [Effect.Copy] confirms the capture, [Effect.Input] opens a native field for the host. */
    fun up(at: Pt): Effect
    /** Null leaves the key to Pinleaf. */
    fun key(name: String, mods: Mods): Effect?
    /** Null when the field was given up. [entered] tells Return from a click elsewhere. */
    fun text(value: String?, entered: Boolean): Effect
    fun interrupt()
    /**
     * The confirmed picture, lent for the length of this call, while the overlay still has the keyboard.
     * On Wayland the clipboard can only be claimed now. The capture ends in any case.
     */
    fun confirmed(image: RasterImage) {}
}
