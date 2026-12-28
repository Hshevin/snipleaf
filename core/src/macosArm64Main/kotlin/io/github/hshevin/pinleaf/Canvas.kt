@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.pinleaf

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.macCanvas
import kotlinx.cinterop.*

internal fun drawNative(context: COpaquePointer, draw: (Canvas) -> Unit) = draw(macCanvas(context.reinterpret()))
