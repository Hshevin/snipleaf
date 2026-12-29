@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.withWinCanvas
import kotlinx.cinterop.*

internal fun drawStandalone(context: COpaquePointer, draw: (Canvas) -> Unit) = withWinCanvas(context, draw)

internal fun pinClipboard(owner: COpaquePointer?) =
    io.github.hshevin.marki.winClipboard(checkNotNull(owner).reinterpret(), pinLimits)

internal fun bindPin(window: COpaquePointer) =
    io.github.hshevin.marki.winToolWindow(window.reinterpret())
