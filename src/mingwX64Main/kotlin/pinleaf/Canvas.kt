@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.withWinCanvas
import kotlinx.cinterop.*

internal fun drawStandalone(context: COpaquePointer, draw: (Canvas) -> Unit) = withWinCanvas(context, draw)
