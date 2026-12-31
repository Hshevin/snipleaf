package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*

sealed interface CaptureResult {
    /** Ownership of this independent physical-pixel image passes to the recipient. Call image.close().
     * [area] is the selection in native desktop units, y increasing downwards. */
    class Confirmed(val image: RasterImage, val area: Rect? = null) : CaptureResult
    data object Cancelled : CaptureResult
    class PermissionDenied(val message: String) : CaptureResult
    class Unavailable(val message: String) : CaptureResult
    class Failed(val message: String) : CaptureResult
}

fun interface CaptureSession {
    /** UI thread. Safe before the first frame, during editing and after terminal delivery. */
    fun cancel()
}

/**
 * Call from a user action on the host UI thread. Continue running that same application loop.
 * A non-null [frozen] is consumed immediately, even for rejection, and disables system capture.
 * One callback follows dismissal on the UI thread. There is no global hotkey, clipboard or file IO.
 */
fun captureRegion(
    confirmLabel: String = "确认",
    frozen: RasterImage? = null,
    onResult: (CaptureResult) -> Unit,
): CaptureSession = launchCapture(confirmLabel.trim().ifEmpty { "确认" }, frozen, null, onResult)

/** The same with the host's own strip. On a Mac this neither activates the host nor raises its windows. */
fun captureRegion(
    bar: HostBar,
    frozen: RasterImage? = null,
    onResult: (CaptureResult) -> Unit,
): CaptureSession = launchCapture("确认", frozen, null, onResult, bar)

/** Explicit opt-in for the standalone product. A save/copy failure keeps the live selection. */
class DesktopTools(
    val save: (RasterImage) -> Boolean,
    val copy: (RasterImage) -> Boolean,
) {
    var style = Style()
    /** Optional standalone control. Hosts built against earlier MarkI releases need no picker APIs. */
    var colorPanel: ((Rgba) -> ColorPanel)? = null
    var cancelOnBlur = true
    var quickSave: ((RasterImage) -> Boolean)? = null
    var copyColor: ((String) -> Boolean)? = null
    val replay = Replay()
    /** Only set for a pin. In native desktop units, y increasing downwards. */
    var placement: Rect? = null
        internal set
}

fun captureForDesktop(tools: DesktopTools, onResult: (CaptureResult) -> Unit): CaptureSession =
    launchCapture(null, null, tools, onResult)

private fun launchCapture(
    label: String?, frozen: RasterImage?, tools: DesktopTools?, onResult: (CaptureResult) -> Unit, bar: HostBar? = null,
): CaptureSession {
    MainLoop.start()
    return CaptureRun(label, frozen, tools, nativeOverlay(), onResult, MainLoop::post, bar).also { it.start() }
}

internal interface OverlayHost {
    fun begin(run: CaptureRun, synthetic: Boolean)
    fun end()
    fun invalidate()
    fun input(request: Effect.Input)
    fun visible(value: Boolean)
}
internal expect fun nativeOverlay(): OverlayHost

internal class CaptureRun(
    private val label: String?,
    private var frozen: RasterImage?,
    private val tools: DesktopTools?,
    private val host: OverlayHost,
    private var callback: ((CaptureResult) -> Unit)?,
    private val post: (() -> Unit) -> Unit,
    private val bar: HostBar? = null,
) : CaptureSession {
    val quiet get() = bar != null
    private var editor: Editor? = null
    private var live: Editor? = null
    private val recalled = mutableMapOf<Int, Editor>()
    private var page = 0
    private var origin = Pt.ZERO
    private var scale = 1.0
    private var terminal: CaptureResult? = null
    private var opened = false
    private var submitting = false
    val active get() = terminal == null && callback != null

    fun start() {
        post {
            if (active) {
                try {
                    if (frozen?.isClosed == true) fail(CaptureResult.Failed("测试图像已关闭。"))
                    else {
                        opened = true
                        host.begin(this, frozen != null)
                    }
                } catch (_: Throwable) { fail(CaptureResult.Failed("无法打开截图窗口。")) }
            }
        }
    }

    fun ready(width: Double, height: Double, origin: Pt, scale: Double, source: () -> RasterImage): Boolean {
        if (!active || editor != null) return false
        require(width > 0 && height > 0 && scale > 0)
        val image = frozen ?: source()
        frozen = null
        this.origin = origin
        this.scale = scale
        try { editor = Editor(image, width, height, tools?.style ?: Style(), label, tools?.colorPanel, bar) }
        catch (error: Throwable) { image.close(); throw error }
        live = editor
        tools?.placement = null
        return true
    }

    fun paint(canvas: Canvas, width: Double, height: Double, density: Double) {
        editor?.let { it.resize(width, height); it.paintOverlay(canvas, density) }
    }

    fun motion(to: Pt, mods: Mods): Cursor {
        val e = editor ?: return Cursor.ARROW
        if (submitting || !active) return Cursor.ARROW
        val redraw = mods.alt || e.motionAffectsPaint(to)
        e.move(to, mods)
        if (redraw) host.invalidate()
        return e.cursor()
    }

    fun blur() {
        if (submitting || !active) return
        if (tools?.cancelOnBlur != false) cancel()
        else { editor?.interrupt(); host.invalidate() }
    }

    private fun recall(e: Editor, step: Int) {
        val replay = tools?.replay ?: return
        val index = (page + step).coerceIn(0, replay.size)
        if (page == index) return
        val w = e.view.bounds.w
        val h = e.view.bounds.h
        val next = if (index == 0) checkNotNull(live) else recalled.getOrPut(index) {
            Editor(replay.snapshot(index - 1), w, h, e.style, colorPanel = tools.colorPanel).apply {
                key("a", Mods(primary = true))
                this.replay = "回放  $index / ${replay.size}    , 上一张   . 返回"
            }
        }
        e.interrupt()
        next.resize(w, h)
        editor = next
        page = index
    }

    fun event(action: (Editor) -> Effect): Cursor {
        val e = editor ?: return Cursor.ARROW
        if (submitting || !active) return Cursor.ARROW
        when (val effect = action(e)) {
            Effect.None -> Unit
            Effect.Cancel -> cancel()
            is Effect.Input -> host.input(effect)
            is Effect.Color -> e.copied = tools?.copyColor?.invoke(effect.value) == true
            is Effect.Recall -> recall(e, effect.step)
            else -> submit(e, effect)
        }
        if (active) host.invalidate()
        return if (active) editor?.cursor() ?: Cursor.ARROW else Cursor.ARROW
    }

    private fun submit(e: Editor, effect: Effect) {
        if (tools == null && effect != Effect.Copy) return
        submitting = true
        val result = e.result()
        val r = checkNotNull(e.selection)
        val area = Rect(origin.x + scale * r.x, origin.y + scale * r.y, r.w * scale, r.h * scale)
        var handedOff = false
        try {
            val accepted = when {
                tools == null -> {
                    bar?.confirmed(result)
                    true
                }
                effect == Effect.Pin -> {
                    tools.placement = area
                    true
                }
                // On Wayland the selecting window still needs focus when it claims the clipboard.
                effect == Effect.Copy -> tools.copy(result)
                effect == Effect.QuickSave -> tools.quickSave?.invoke(result) == true
                else -> {
                    host.visible(false)
                    val ok = tools.save(result)
                    if (active && !ok) host.visible(true)
                    ok
                }
            }
            if (accepted && active) {
                handedOff = true
                finish(CaptureResult.Confirmed(result, area))
            }
        } finally {
            if (!handedOff) result.close()
            submitting = false
        }
    }

    fun fail(reason: CaptureResult) {
        require(reason !is CaptureResult.Confirmed)
        if (active) finish(reason)
    }

    override fun cancel() {
        if (callback == null) return
        if (active) finish(CaptureResult.Cancelled)
        else if (terminal is CaptureResult.Confirmed) {
            (terminal as CaptureResult.Confirmed).image.close()
            terminal = CaptureResult.Cancelled
        }
    }

    private fun finish(result: CaptureResult) {
        terminal = result // Reject re-entrant native close and any late producer callback.
        if (opened) host.end()
        editor?.let { tools?.style = it.style }
        live?.close()
        live = null
        recalled.values.forEach { it.close() }
        recalled.clear()
        editor = null
        frozen?.close()
        frozen = null
        post {
            val completed = callback
            val value = checkNotNull(terminal)
            callback = null
            terminal = null
            completed?.invoke(value)
        }
    }
}
