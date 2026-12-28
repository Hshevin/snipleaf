@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.posix.getenv
import kotlin.test.*

/** Compiled only in the standalone, synthetic-only test build. Does not activate NSApp or order a window front. */
class HiddenOverlayTest {
    private val app = NSApplication.sharedApplication

    private fun pump() {
        repeat(6) { NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01)) }
    }

    private fun NSView.mouse(kind: NSEventType, x: Double, y: Double, clicks: Long = 1) {
        val point = convertPoint(NSMakePoint(x, y), toView = null)
        val event = assertNotNull(NSEvent.mouseEventWithType(kind, point, 0u, NSProcessInfo.processInfo.systemUptime,
            window!!.windowNumber, null, 0, clicks, 1f))
        if (kind == NSEventTypeLeftMouseDown) mouseDown(event) else mouseUp(event)
    }

    private fun NSView.key(text: String, code: UShort) {
        keyDown(assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0), 0u,
            NSProcessInfo.processInfo.systemUptime, window!!.windowNumber, null, text, text, false, code)))
    }

    private fun NSView.snapshot(name: String) {
        val image = assertNotNull(bitmapImageRepForCachingDisplayInRect(bounds))
        cacheDisplayInRect(bounds, image)
        val dir = getenv("PINLEAF_CHECKS")?.toKString() ?: return
        val bytes = assertNotNull(image.representationUsingType(NSBitmapImageFileType.NSBitmapImageFileTypePNG, emptyMap<Any?, Any>()))
        assertTrue(bytes.writeToFile("$dir/$name.png", true))
    }

    @Test fun appKitOverlayDoesNotReplaceHostOrAccessScreen() {
        val delegate = app.delegate
        val original = app.keyWindow
        val callbacks = mutableListOf<CaptureResult>()
        val source = offscreen(1280, 800) { c ->
            c.fill(Rect(0.0, 0.0, 1280.0, 800.0), Rgba(234, 242, 252))
            c.circle(Pt(559.0, 360.0), 124.0, Rgba(11, 115, 117))
        }
        val session = captureRegion("做成卡片", source) { callbacks += it }
        assertTrue(callbacks.isEmpty())
        pump()
        val window = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" }
        assertFalse(window.visible)
        val view = assertNotNull(window.contentView)
        val during = pattern(32, 20)
        val busy = mutableListOf<CaptureResult>()
        captureRegion(frozen = during) { busy += it }
        pump()
        assertIs<CaptureResult.Unavailable>(busy.single())
        assertTrue(during.isClosed)
        view.mouse(NSEventTypeLeftMouseDown, 60.0, 55.0)
        view.mouse(NSEventTypeLeftMouseUp, 538.0, 307.0)
        view.key("a", 0u)
        view.mouse(NSEventTypeLeftMouseDown, 150.0, 132.0)
        view.mouse(NSEventTypeLeftMouseUp, 237.0, 172.0)
        view.key("t", 17u)
        view.mouse(NSEventTypeLeftMouseDown, 324.0, 137.0)
        val input = view.subviews.filterIsInstance<NSTextField>().single()
        input.stringValue = "中文标注"
        view.mouse(NSEventTypeLeftMouseDown, 317.0, 89.0)
        view.snapshot("appkit-region")
        view.key("\r", 36u)
        assertTrue(source.isClosed)
        assertTrue(callbacks.isEmpty())
        pump()
        session.cancel()
        assertIs<CaptureResult.Confirmed>(callbacks.single()).image.use { result ->
            assertEquals(956, result.width)
            assertEquals(504, result.height)
            assertEquals(Rgba(234, 242, 252), result.pixel(0, 0))
            assertEquals(Rgba(11, 115, 117), result.pixel(439, 250))
            assertTrue((160..222).any { y -> (553..705).any { x -> result.pixel(x, y).g < 130 } })
            getenv("PINLEAF_CHECKS")?.toKString()?.let { assertTrue(result.writePng("$it/appkit-confirmed.png")) }
        }
        assertEquals(delegate, app.delegate)
        assertEquals(original, app.keyWindow)
    }

    @Test fun realCallbackChannelCancelsOrDeniesExactlyOnce() {
        val events = mutableListOf<CaptureResult>()
        val source = pattern(800, 500)
        val session = captureRegion(frozen = source) { events += it }
        pump()
        val panel = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" && it.delegate != null }
        panel.contentView!!.key("\u001b", 53u)
        session.cancel()
        pump()
        assertTrue(source.isClosed)
        assertSame(CaptureResult.Cancelled, events.single())
        captureRegion { events += it }
        pump()
        assertIs<CaptureResult.PermissionDenied>(events[1])
        assertEquals(2, events.size)
    }
}
