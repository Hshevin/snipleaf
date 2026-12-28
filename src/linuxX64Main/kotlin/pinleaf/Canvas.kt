@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.systemCanvas
import kotlinx.cinterop.*

internal fun drawStandalone(context: COpaquePointer, draw: (Canvas) -> Unit) = draw(systemCanvas(context))
