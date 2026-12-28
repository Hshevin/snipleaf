@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.*
import kotlinx.cinterop.*
import pinleaf.host.*
import platform.posix.memcpy
import kotlin.math.*
import kotlin.system.exitProcess

private var desktop: Desktop? = null

/** Nothing captures or touches a clipboard on startup. Only explicit menu, hotkey and CLI actions do. */
fun main(args: Array<String>) {
    val start = when (args.firstOrNull()) {
        "--capture" -> PL_START_CAPTURE
        "--paste" -> PL_START_PASTE
        null -> PL_NORMAL
        else -> {
            if (args.first().startsWith("-psn_")) PL_NORMAL
            else { println("Pinleaf [--capture | --paste]"); return }
        }
    }
    val status = runDesktop(start.toInt())
    if (status != 0) exitProcess(status)
}

internal fun runDesktop(start: Int): Int {
    check(desktop == null)
    val app = Desktop()
    desktop = app
    try {
        return pl_run(start, staticCFunction { e: CPointer<LeafEvent>? ->
            try {
                if (e != null) desktop?.handle(e.pointed) ?: 0 else 0
            } catch (failure: Throwable) {
                // A Kotlin exception cannot cross a native window callback. Do not log image data or paths.
                println("Pinleaf event ${e?.pointed?.kind} failed (${failure::class.simpleName})")
                if (e != null && e.pointed.kind.toUInt() !in listOf(PL_PAINT, PL_BRAND, PL_SAVE, PL_CAPTURE, PL_PNG, PL_PASTE))
                    pl_report("无法完成操作。请缩小选区或重新截图。")
                0
            }
        })
    } finally {
        desktop = null
        app.close()
    }
}

private fun LeafEvent.has(bit: UInt) = flags.toUInt() and bit != 0u

private class Desktop : AutoCloseable {
    private var capture: CaptureSession? = null
    private var export: RasterImage? = null
    private val tools = DesktopTools(save = { save(0, it) }, copy = ::copy)
    private var next = 1
    private val pins = mutableMapOf<Int, Pin>()

    fun handle(event: LeafEvent): Int = with(event) {
        val type = kind.toUInt()
        when (type) {
            PL_BRAND -> {
                val n = a
                if (n !in 8..1024 || data == null) return 0
                offscreen(n, n) { it.brand(n.toDouble(), template = flags != 0) }.use { image ->
                    image.copyRgba().usePinned { memcpy(data, it.addressOf(0), (n * n * 4).toULong()) }
                }
                return 1
            }
            PL_CAPTURE -> {
                if (capture != null) return 0
                capture = captureForDesktop(tools) { result ->
                    capture = null
                    pl_completed()
                    when (result) {
                        is CaptureResult.Confirmed -> {
                            val position = tools.placement
                            if (position == null) result.image.close()
                            else if (!present(result.image, Pt(position.w, position.h), position.topLeft))
                                pl_report("无法创建贴图。请关闭部分贴图后重试。")
                        }
                        CaptureResult.Cancelled -> Unit
                        is CaptureResult.Failed -> pl_report(result.message)
                        is CaptureResult.Unavailable -> pl_report(result.message)
                        is CaptureResult.PermissionDenied -> pl_denied(result.message)
                    }
                }
                return 1
            }
            PL_BUSY -> return if (capture != null) 1 else 0
            PL_PASTE, PL_PNG -> {
                if (capture != null || data == null || width <= 0 || height <= 0) return 0
                val image = if (type == PL_PNG) {
                    if (a !in 1..134217728) return 0
                    RasterImage.decode(data!!.reinterpret<ByteVar>().readBytes(a)) ?: return 0
                } else RasterImage.fromNative(a, b, RasterFormat.BGRA_PREMULTIPLIED) { pixels, stride ->
                    memcpy(pixels, data, (stride * b).toULong())
                }
                val scale = minOf(1 / max(1.0, x), width * .82 / image.width, height * .82 / image.height)
                return if (present(image, Pt(image.width * scale, image.height * scale), null)) 1 else 0
            }
            PL_CLOSE_PINS -> {
                for (pin in pins.keys.toList()) dismiss(pin)
                return 1
            }
            PL_CLOSE -> { if (id == 0) capture?.cancel() else dismiss(id); return 1 }
            PL_PAINT -> {
                if (data == null || width <= 0 || height <= 0) return 0
                drawStandalone(data!!) { c -> pins[id]?.paint(c, width, height) }
                return 1
            }
            PL_SAVE -> {
                val path = text?.toKString() ?: return 0
                return if (export?.writePng(path) == true) 1 else 0
            }
        }

        val mods = Mods(has(PL_SHIFT), has(PL_PRIMARY), has(PL_ALT))
        val key = text?.toKString().orEmpty()
        val point = Pt(x, y)
        if (id > 0) {
            val pin = pins[id] ?: return 0
            fun adjust(center: Pt) {
                pl_present(id, PL_ADJUST.toInt(), center.x, center.y, pin.size.x, pin.size.y, pin.opacity)
            }
            if (type == PL_SCROLL) {
                pin.adjust(a / 120.0, mods.shift || mods.primary || mods.alt)
                adjust(point)
            } else if (type == PL_KEY) when (key) {
                "escape", "w", "close" -> dismiss(id)
                "c", "copy" -> copy(pin.image)
                "s", "save" -> save(id, pin.image)
                "0", "reset" -> { pin.reset(); adjust(Pt(.5, .5)) }
                "+", "=", "-", "up", "down" -> {
                    pin.adjust(if (key == "-" || key == "down") -1.0 else 1.0, key == "up" || key == "down")
                    adjust(Pt(.5, .5))
                }
            }
            return 1
        }

        return 0
    }

    private fun present(image: RasterImage, size: Pt, origin: Pt?): Boolean {
        val pin = Pin(image, size)
        val id = next++
        pins[id] = pin
        val mode = if (origin == null) PL_FROM_CLIPBOARD else PL_FROM_SCREEN
        if (pl_present(id, mode.toInt(), origin?.x ?: 0.0, origin?.y ?: 0.0, pin.size.x, pin.size.y, 1.0) != 0) return true
        pins.remove(id)?.close()
        return false
    }

    private fun copy(image: RasterImage): Boolean {
        val ok = image.copyRgba().usePinned { pl_copy(it.addressOf(0), image.width, image.height) != 0 }
        if (!ok) pl_report("无法写入剪贴板。图像仍在，请重试或另存为 PNG。")
        return ok
    }

    private fun save(id: Int, image: RasterImage): Boolean {
        if (export != null) return false
        export = image
        val result = try { pl_choose(id) } finally { export = null }
        if (result < 0) pl_report("图片未保存。请检查文件夹权限和剩余空间，换一个位置重试。")
        return result > 0
    }

    private fun dismiss(id: Int) {
        pins.remove(id)?.close() ?: return
        pl_close(id)
    }

    override fun close() {
        capture?.cancel()
        capture = null
        for (pin in pins.values) pin.close()
        pins.clear()
    }
}
