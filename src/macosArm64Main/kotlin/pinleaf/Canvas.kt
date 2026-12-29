@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.macCanvas
import kotlinx.cinterop.*

internal fun drawStandalone(context: COpaquePointer, draw: (Canvas) -> Unit) = draw(macCanvas(context.reinterpret()))

internal fun pinClipboard(owner: COpaquePointer?) = io.github.hshevin.marki.macClipboard(
    interpretObjCPointer<platform.AppKit.NSPasteboard>(checkNotNull(owner).rawValue), pinLimits)

internal fun bindPin(window: COpaquePointer) =
    io.github.hshevin.marki.macToolWindow(interpretObjCPointer<platform.AppKit.NSWindow>(window.rawValue))
