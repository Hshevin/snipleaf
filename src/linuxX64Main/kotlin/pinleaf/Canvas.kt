@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.systemCanvas
import kotlinx.cinterop.*

internal fun drawStandalone(context: COpaquePointer, draw: (Canvas) -> Unit) = draw(systemCanvas(context))

internal fun pinClipboard(@Suppress("UNUSED_PARAMETER") owner: COpaquePointer?) =
    io.github.hshevin.marki.Clipboard.system(pinLimits)

internal fun bindPin(window: COpaquePointer) =
    io.github.hshevin.marki.gtkToolWindow(window, normalInputRegion = null)
