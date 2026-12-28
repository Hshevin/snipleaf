@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.platform.*
import kotlinx.cinterop.*
import platform.posix.memcpy

// Native callbacks carry a generation number instead of a potentially freed pointer. Only UI-thread access.
private var current: NativeOverlay? = null
private var generation = 0

internal actual fun nativeOverlay(): OverlayHost = NativeOverlay()

private class NativeOverlay : OverlayHost {
    private val token = ++generation
    private var session: CaptureRun? = null

    override fun begin(run: CaptureRun, synthetic: Boolean) {
        if (current != null) {
            run.fail(CaptureResult.Unavailable("已有截图正在进行。"))
            return
        }
        session = run
        current = this
        pinleaf_region_begin(token, if (synthetic) 1 else 0, staticCFunction { event: CPointer<RegionEvent>? ->
            val host = current
            if (event == null || host == null) 0 else host.receive(event.pointed)
        })
    }

    private fun receive(event: RegionEvent): Int = with(event) {
        val run = session ?: return 0
        if (this@NativeOverlay.token != token || !run.active) return 0
        try {
            val point = Pt(x, y)
            fun has(flag: UInt) = flags.toUInt() and flag != 0u
            val mods = Mods(has(RG_SHIFT), has(RG_PRIMARY), has(RG_ALT))
            when (kind.toUInt()) {
                RG_READY -> return if (run.ready(width, height, point, scale) {
                    val file = text?.toKString()
                    if (file != null) checkNotNull(RasterImage.load(file)) // Local image granted by the desktop portal.
                    else {
                        val src = checkNotNull(data)
                        RasterImage.fromNative(a, b, RasterFormat.BGRA_PREMULTIPLIED) { dst, stride ->
                            memcpy(dst, src, (stride * b).toULong())
                        }
                    }
                }) 1 else 0
                RG_MOVE -> return run.motion(point, mods).ordinal
                RG_PAINT -> drawNative(checkNotNull(data)) { run.paint(it, width, height) }
                RG_CANCEL -> run.cancel()
                RG_BLUR -> run.blur()
                RG_DENIED -> run.fail(CaptureResult.PermissionDenied(text?.toKString() ?: "系统未允许截屏。"))
                RG_UNAVAILABLE -> run.fail(CaptureResult.Unavailable(text?.toKString() ?: "当前会话无法截屏。"))
                RG_FAIL -> run.fail(CaptureResult.Failed(text?.toKString() ?: "无法截屏，请重试。"))
                else -> return run.event { editor ->
                    when (kind.toUInt()) {
                        RG_MIDDLE -> editor.middle(point)
                        RG_DOWN -> editor.down(point, has(RG_DOUBLE), has(RG_SECONDARY), mods)
                        RG_LEAVE -> { editor.leave(); Effect.None }
                        RG_CANCEL_DRAG -> { editor.interrupt(); Effect.None }
                        RG_UP -> editor.up(point, mods)
                        RG_KEY -> editor.key(text?.toKString().orEmpty(), mods)
                        RG_TEXT -> {
                            editor.commitText(text?.toKString())
                            if (text == null && editor.confirmLabel == null) Effect.Cancel else Effect.None
                        }
                        else -> Effect.None
                    }
                }.ordinal
            }
            return 1
        } catch (_: Throwable) {
            run.fail(CaptureResult.Failed("无法处理此图像，请检查尺寸或重试。"))
            return 0
        }
    }

    override fun end() {
        if (current !== this) return
        current = null
        session = null
        pinleaf_region_end(token)
    }
    override fun invalidate() = pinleaf_region_invalidate(token)
    override fun input(at: Pt, size: Double, initial: String) =
        pinleaf_region_input(token, at.x, at.y, size, initial)
    override fun visible(value: Boolean) = pinleaf_region_visible(token, if (value) 1 else 0)
}
