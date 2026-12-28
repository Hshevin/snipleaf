package consumer

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.pinleaf.CaptureResult
import io.github.hshevin.pinleaf.CaptureSession
import io.github.hshevin.pinleaf.captureRegion

private fun card(): RasterImage = offscreen(1280, 800) { canvas ->
    canvas.fill(Rect(0.0, 0.0, 1280.0, 800.0), Rgba(238, 242, 248))
    for (y in 0..9) for (x in 0..15)
        canvas.fill(Rect(x * 80.0 + 1, y * 80.0 + 1, 78.0, 78.0), Rgba(x * 14, 72 + y * 14, 172))
    canvas.text("Pinleaf  /  受控测试图", Rect(120.0, 126.0, 800.0, 72.0), 36.0, Rgba(255, 255, 255), true, false)
}

fun main(args: Array<String>) {
    val theme = DesignSystem()
    val smoke = "--synthetic" in args
    val export = args.firstOrNull { it.startsWith("--output=") }?.substringAfter('=')
    var pending: CaptureSession? = null
    var closed = false
    var completed = 0
    val count = if ("--twice" in args) 2 else 1
    runWindow(theme.options("io.github.hshevin.pinleaf.consumer", "Pinleaf Consumer", width = 480, height = 320)) { window ->
        MainLoop.start() // The host establishes per-monitor DPI awareness before any dispatcher HWND.
        var status = "未截屏"
        fun capture(inject: Boolean) {
            if (pending != null || closed) return
            pending = captureRegion("做成卡片", if (inject) card() else null) { result ->
                pending = null
                completed++
                status = when (result) {
                    is CaptureResult.Confirmed -> result.image.use {
                        if (smoke && export != null) check(it.writePng(export))
                        "OK ${it.width} x ${it.height} ${Rgba.toHex(it.pixel(0, 0))}"
                    }
                    CaptureResult.Cancelled -> "Cancelled"
                    is CaptureResult.Unavailable -> "Unavailable ${result.message}"
                    is CaptureResult.PermissionDenied -> "PermissionDenied ${result.message}"
                    is CaptureResult.Failed -> "Failed ${result.message}"
                }
                println("result $completed $status")
                if (!closed) {
                    window.invalidate()
                    if (smoke && completed < count) MainLoop.after(120) { capture(true) }
                    else if (smoke) MainLoop.after(120) { window.requestClose() }
                }
            }
            if (smoke && "--cancel" in args) pending?.cancel()
        }
        val page = theme.content(window) {
            toolbar {
                title("name", "截图宿主")
                spacer()
                button("select", "测试图") { capture(true) }
                button("capture", "区域截图", ButtonStyle.PRIMARY) { capture(false) }
            }
            column("body", padding = Space.LG) { text("status", status) }
        }
        if (smoke) MainLoop.after(250) { capture(true) }
        object : WindowContent by page {
            override fun closed() {
                closed = true
                pending?.cancel()
                page.closed()
            }
        }
    }
    if (smoke) check(completed == count)
}
