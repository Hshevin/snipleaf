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

private class Desktop : AutoCloseable, PinWindows {
    private var capture: CaptureSession? = null
    private var export: RasterImage? = null
    private val tools = DesktopTools(save = { save(0, it) }, copy = ::copy).also {
        it.colorPanel = ::InkPanel
        it.quickSave = { image -> save(0, image, quick = true) }
        it.copyColor = ::copyText
    }
    private var files: LocalFiles? = null
    private var preferences = Preferences()
    private val board = PinBoard(this)
    private val windows = mutableMapOf<Int, PinTool>()
    private var stopped = false
    private var pasting = false

    private fun applySettings(value: Preferences) {
        preferences = value
        tools.cancelOnBlur = value.cancelOnBlur
        tools.replay.limit = value.replay
        board.recovery = value.recovery
    }

    private fun changeSettings(value: Preferences) {
        if (value == preferences) return
        if (files?.save(value) != true) {
            pl_report("无法保存选项。请检查应用数据目录的权限和空间。")
            return
        }
        applySettings(value)
    }

    private fun start(path: String) {
        if (path.isBlank()) return
        val local = LocalFiles(path)
        files = local
        applySettings(local.preferences())
        if (preferences.keepPins && !local.resumePins(board))
            pl_report("上次贴图未能完整恢复或清理。请检查本地应用数据目录及图片大小。")
    }

    private fun stop() {
        if (stopped) return
        stopped = true
        capture?.cancel()
        if (preferences.keepPins && files?.suspendPins(board) != true)
            pl_report("未能保留贴图。最多支持 64 张、合计 9600 万像素，请检查可用空间。")
        close()
    }

    private fun paste(event: LeafEvent): Int = with(event) {
        if (capture != null || pasting || stopped || width <= 0 || height <= 0) return 0
        val format = when (a.toUInt()) {
            PL_AUTO -> null
            PL_AS_TEXT -> ClipboardFormat.TEXT
            PL_AS_HTML -> ClipboardFormat.HTML
            PL_AS_FILES -> ClipboardFormat.FILES
            else -> return 0
        }
        pasting = true
        try {
            fun active() = !stopped && capture == null && pl_paste_active() != 0
            val result = readPin(pinClipboard(data), format, ::active)
            if (!active()) {
                if (result is ClipboardResult.Success) result.value.image.close()
                return 0
            }
            when (result) {
                is ClipboardResult.Success -> {
                    val pin = result.value
                    val factor = if (pin.original != null) y.coerceAtLeast(1.0) / 2 else 1 / x.coerceAtLeast(1.0)
                    if (addPin(pin, factor, width, height)) return 1
                    pl_report("无法创建贴图。请关闭部分贴图后重试。")
                }
                is ClipboardResult.Failure -> pl_report(when (result) {
                    ClipboardResult.Failure.EMPTY -> if (format != null) "剪贴板中没有所选格式的内容，请重新复制。"
                        else "请先复制图片、文本、HTML 或本地文件，再试一次。"
                    ClipboardResult.Failure.CHANGED -> "剪贴板内容已变化，请重新贴图。"
                    ClipboardResult.Failure.TOO_LARGE -> "内容过大。请缩小图片、选取更短的文字或减少文件数后重试。"
                    ClipboardResult.Failure.UNAVAILABLE -> "无法访问剪贴板。请回到 Pinleaf 再试一次。"
                    ClipboardResult.Failure.FAILED -> "无法读取这种格式。可从“按格式贴图”选择其他格式。"
                })
            }
            0
        } finally { pasting = false }
    }

    private fun capture() {
        capture = captureForDesktop(tools) { result ->
            capture = null
            if (stopped) {
                if (result is CaptureResult.Confirmed) result.image.close()
                return@captureForDesktop
            }
            pl_completed()
            when (result) {
                is CaptureResult.Confirmed -> {
                    val position = tools.placement
                    val image = result.image
                    if (position == null) image.use(tools.replay::remember)
                    else if (board.add(image, Pt(position.w, position.h), position.topLeft))
                        tools.replay.remember(image)
                    else pl_report("无法创建贴图。请关闭部分贴图后重试。")
                }
                CaptureResult.Cancelled -> Unit
                is CaptureResult.Failed -> pl_report(result.message)
                is CaptureResult.Unavailable -> pl_report(result.message)
                is CaptureResult.PermissionDenied -> pl_denied(result.message)
            }
        }
    }

    fun handle(event: LeafEvent): Int = with(event) {
        val type = kind.toUInt()
        val key = text?.toKString().orEmpty()
        when (type) {
            PL_STARTUP -> { start(key); return 1 }
            PL_SHUTDOWN -> { stop(); return 1 }
            PL_QUERY -> return query(id, key)
            PL_BRAND -> {
                val n = a
                if (n !in 8..1024 || data == null) return 0
                offscreen(n, n) { it.brand(n.toDouble(), template = flags != 0) }.use { image ->
                    image.copyRgba().usePinned { memcpy(data, it.addressOf(0), (n * n * 4).toULong()) }
                }
                return 1
            }
            PL_CAPTURE -> {
                if (capture != null || pasting || stopped) return 0
                capture()
                return 1
            }
            PL_BUSY -> return if (capture != null || export != null || pasting || stopped) 1 else 0
            PL_RECOVER -> {
                if (!board.canRecover) return 0
                showResult(board.recover())
                return 1
            }
            PL_READ -> return paste(event)
            PL_PASTE, PL_PNG -> {
                if (capture != null || stopped || pasting || data == null || width <= 0 || height <= 0) return 0
                val image = if (type == PL_PNG) {
                    if (a !in 1..134217728) return 0
                    RasterImage.decode(data!!.reinterpret<ByteVar>().readBytes(a)) ?: return 0
                } else RasterImage.fromNative(a, b, RasterFormat.BGRA_PREMULTIPLIED) { pixels, stride ->
                    memcpy(pixels, data, (stride * b).toULong())
                }
                return if (addPin(ClipboardPin(image), 1 / max(1.0, x), width, height)) 1 else 0
            }
            PL_CLOSE_PINS -> { board.closeAll(); return 1 }
            PL_CLOSE -> { if (id == 0) capture?.cancel() else board.dismiss(id); return 1 }
            PL_PAINT -> {
                if (data == null || width <= 0 || height <= 0) return 0
                drawStandalone(data!!) { c ->
                    board[id]?.paint(c, width, height)
                    windows[id]?.paintHint(c, width, height, x)
                }
                return 1
            }
            PL_SAVE -> return if (export?.writePng(key) == true) 1 else 0
        }
        val mods = Mods(has(PL_SHIFT), has(PL_PRIMARY), has(PL_ALT))
        if (type == PL_KEY && control(id, key)) return 1
        val pin = board[id] ?: return 0
        val point = Pt(x, y)
        val window = windows[id]
        when (type) {
            PL_HIT -> return when (window?.edge(point, width)) {
                ResizeEdge.LEFT, ResizeEdge.RIGHT -> PL_EW
                ResizeEdge.TOP, ResizeEdge.BOTTOM -> PL_NS
                ResizeEdge.TOP_LEFT, ResizeEdge.BOTTOM_RIGHT -> PL_NWSE
                ResizeEdge.TOP_RIGHT, ResizeEdge.BOTTOM_LEFT -> PL_NESW
                null -> PL_GRAB
            }.toInt()
            PL_BEGIN_RESIZE -> {
                if (stopped || capture != null || export != null || pasting) return 0
                return when (window?.begin(point, width, a, b.toUInt())) {
                    ResizeMode.HOST -> PL_HOST_RESIZE
                    ResizeMode.SYSTEM -> PL_SYSTEM_RESIZE
                    else -> PL_NO_RESIZE
                }.toInt()
            }
            PL_RESIZE_DELTA -> { window?.move(point); return 1 }
            PL_END_RESIZE, PL_ABORT_RESIZE -> {
                window?.end(type == PL_ABORT_RESIZE)
                pl_invalidate(id)
                return 1
            }
            PL_ALLOCATE -> {
                if (data == pl_window(id)) window?.allocated()
                return 1
            }
        }
        if (window?.dragging == true) return 1
        if (type == PL_KEY && (key == "passthrough" || key == "x" && !mods.primary && !mods.alt ||
                key == "escape" && window?.passthrough == true)) {
            pl_release_pointer(id)
            if (window?.toggleInput() != true) pl_report("无法切换鼠标穿透。可从常驻菜单隐藏并重新显示贴图。")
            return 1
        }
        fun adjust(center: Pt = Pt(.5, .5)) {
            window?.programmatic()
            pl_present(id, PL_ADJUST.toInt(), center.x, center.y, pin.size.x, pin.size.y, pin.opacity)
        }
        when (type) {
            PL_CONTEXT -> pin.menuAt(point, width, height)
            PL_POINTER -> {
                val redraw = if (mods.alt) pin.inspect(point, width, height) else pin.stopInspecting()
                if (redraw) pl_invalidate(id)
            }
            PL_SCROLL -> {
                pin.adjust(a / 120.0, mods.shift || mods.primary || mods.alt)
                adjust(point)
            }
            PL_KEY -> when (key) {
                "escape", "w", "close", "destroy" -> board.dismiss(id, key == "destroy" || key == "escape" && mods.shift)
                "c", "copy" -> if (key == "c" && !mods.primary && (pin.inspecting || mods.alt)) {
                    pin.copyColor(::copyText)
                    pl_invalidate(id)
                } else pin.export(::copy)
                "original" -> pin.original?.let(::copyText)
                "pixel" -> pin.contextColor?.let(::copyText)
                "shift" -> if (pin.inspecting) { pin.switchFormat(); pl_invalidate(id) }
                "s", "save" -> pin.export { save(id, it, quick = mods.shift) }
                "0", "reset" -> { pin.reset(geometry(id)?.second ?: 1.0); adjust() }
                "1", "2" -> { pin.rotate(key == "2"); adjust() }
                "3", "4" -> { pin.flip(key == "4"); pl_invalidate(id) }
                "thumbnail" -> { pin.toggleThumbnail(); adjust() }
                "+", "=", "-", "up", "down" -> {
                    pin.adjust(if (key == "-" || key == "down") -1.0 else 1.0,
                        mods.primary || key == "up" || key == "down")
                    adjust()
                }
            }
        }
        return 1
    }

    private fun addPin(pin: ClipboardPin, factor: Double, width: Double, height: Double): Boolean {
        val image = pin.image
        val scale = minOf(factor, width * .82 / image.width, height * .82 / image.height)
        return board.add(image, Pt(image.width * scale, image.height * scale), null, pin.original)
    }

    private fun query(id: Int, key: String): Int {
        val value = key.substringAfter('-').toIntOrNull()
        return when (key) {
            "count" -> board.count
            "hidden" -> if (board.hidden) 1 else 0
            "restore", "forget" -> disabled(!board.canRecover)
            "toggle" -> disabled(board.count == 0)
            "original" -> disabled(board[id]?.original == null)
            "pixel" -> disabled(board[id]?.contextColor == null)
            "passthrough" -> disabled(windows[id]?.passthrough == null) or checked(windows[id]?.passthrough == true)
            "restore-input" -> disabled(windows.values.none { it.passthrough == true })
            "thumbnail" -> checked(board[id]?.thumbnail == true)
            "clear-replay" -> disabled(tools.replay.size == 0)
            "blur" -> checked(preferences.cancelOnBlur)
            "persist" -> checked(preferences.keepPins)
            else -> when (key.substringBefore('-')) {
                "move" -> checked(board[id]?.group == value)
                "group" -> checked(board.group == value)
                "destroy" -> disabled(value != null && !board.hasGroup(value))
                "recover" -> checked(preferences.recovery == value)
                "replay" -> checked(preferences.replay == value)
                else -> 0
            }
        }
    }

    private fun disabled(value: Boolean) = if (value) PL_DISABLED.toInt() else 0
    private fun checked(value: Boolean) = if (value) PL_CHECKED.toInt() else 0

    private fun showResult(ok: Boolean) {
        if (!ok) pl_report("未能重新显示贴图。请检查显示器连接后，从贴图分组菜单重试。")
    }

    private fun control(id: Int, key: String): Boolean {
        when (key) {
            "restore-input" -> {
                // Never short-circuit: all other pins must remain recoverable after a failure.
                val failures = windows.values.toList().count { it.passthrough == true && !it.restoreInput() }
                if (failures > 0) pl_report("部分贴图未能恢复鼠标操作，请隐藏全部贴图后重新显示。")
            }
            "paste-text" -> pl_request_paste(PL_AS_TEXT.toInt())
            "paste-files" -> pl_request_paste(PL_AS_FILES.toInt())
            "paste-html" -> pl_request_paste(PL_AS_HTML.toInt())
            "restore" -> if (board.canRecover) showResult(board.recover())
            "toggle" -> showResult(board.toggle())
            "clear-replay" -> tools.replay.clear()
            "forget" -> board.forgetClosed()
            "blur" -> changeSettings(preferences.copy(cancelOnBlur = !preferences.cancelOnBlur))
            "persist" -> if (preferences.keepPins || pl_confirm("开启后，正常退出时会在本机保存打开或隐藏的贴图，" +
                    "下次启动时恢复并清除恢复文件。已关闭的贴图不会保存。要开启吗？") != 0)
                changeSettings(preferences.copy(keepPins = !preferences.keepPins))
            else -> {
                val n = key.substringAfter('-').toIntOrNull() ?: return false
                when (key.substringBefore('-')) {
                    "group" -> showResult(board.select(n))
                    "move" -> board.move(id, n)
                    "destroy" -> if (pl_confirm("永久移除分组 $n 中的所有贴图？已关闭的贴图也将无法找回。") != 0)
                        board.destroyGroup(n)
                    "replay" -> changeSettings(preferences.copy(replay = n))
                    "recover" -> changeSettings(preferences.copy(recovery = n))
                    else -> return false
                }
            }
        }
        return true
    }

    private fun geometry(id: Int): Pair<Pt, Double>? = memScoped {
        val frame = alloc<LeafGeometry>()
        if (pl_geometry(id, frame.ptr) != 0) Pt(frame.x, frame.y) to frame.scale else null
    }

    override fun locate(id: Int) = geometry(id)?.first
    override fun open(id: Int, pin: Pin): Boolean {
        val origin = pin.origin
        val mode = if (origin == null) PL_FROM_CLIPBOARD else if (pin.reopening) PL_REOPEN else PL_FROM_SCREEN
        if (pl_present(id, mode.toInt(), origin?.x ?: 0.0, origin?.y ?: 0.0, pin.size.x, pin.size.y, pin.opacity) == 0)
            return false
        pl_window(id)?.let(::bindPin)?.let { windows[id] = PinTool(pin, it) { pl_invalidate(id) } }
        return true
    }
    override fun close(id: Int) {
        val tool = windows.remove(id)
        pl_release_pointer(id)
        tool?.close()
        pl_close(id)
    }

    private fun copyText(value: String): Boolean {
        val ok = pl_copy_text(value) != 0
        if (!ok) pl_report("无法复制文字，请重试。")
        return ok
    }

    private fun copy(image: RasterImage): Boolean {
        val ok = image.copyRgba().usePinned { pl_copy(it.addressOf(0), image.width, image.height) != 0 }
        if (!ok) pl_report("无法写入剪贴板。图像仍在，请重试或另存为 PNG。")
        return ok
    }

    private fun save(id: Int, image: RasterImage, quick: Boolean = false): Boolean {
        if (export != null) return false
        export = image
        val result = try { if (quick) pl_quick() else pl_choose(id) } finally { export = null }
        if (result < 0) pl_report(if (quick) "无法快捷保存到图片文件夹的 Pinleaf 目录。请按 S 另存为 PNG。"
            else "图片未保存。请检查文件夹权限和剩余空间，换一个位置重试。")
        return result > 0
    }

    override fun close() {
        capture?.cancel()
        capture = null
        tools.replay.close()
        board.close()
    }
}
