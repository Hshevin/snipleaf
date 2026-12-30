@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.platform.pinleaf_test_next_cgimage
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
        view.key("z", 6u)
        view.key("y", 16u)
        view.key("e", 14u)
        val reopened = view.subviews.filterIsInstance<NSTextField>().single()
        assertEquals("中文标注", reopened.stringValue)
        reopened.stringValue = "中文续编"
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
        captureRegion(frozen = source) { events += it }
        pump()
        val panel = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" && it.delegate != null }
        panel.escape()
        assertNull(panel.delegate)
        pump()
        assertTrue(source.isClosed)
        assertSame(CaptureResult.Cancelled, events.single())
        captureRegion { events += it }
        pump()
        assertIs<CaptureResult.PermissionDenied>(events[1])
        assertEquals(2, events.size)
    }

    private fun NSPanel.escape() {
        sendEvent(assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
            0u, NSProcessInfo.processInfo.systemUptime, windowNumber, null, "\u001b", "\u001b", false, 53u)))
    }

    @Test fun desktopEscapeSurvivesPanelFocusAndCancelsOnlyOnce() {
        val original = app.keyWindow
        val tools = DesktopTools(save = { fail("Unexpected save") }, copy = { fail("Unexpected copy") })
        for (stage in listOf("ready", "before first click", "dragging", "selected", "cancel command")) {
            val events = mutableListOf<CaptureResult>()
            pinleaf_test_next_cgimage()
            val session = captureForDesktop(tools) { events += it }
            pump()
            val panel = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" && it.delegate != null }
            assertFalse(panel.visible)
            val view = assertNotNull(panel.contentView)
            try {
                assertEquals(view, panel.firstResponder)
                assertFalse(panel.becomesKeyOnlyIfNeeded)
                if (stage == "dragging" || stage == "selected") {
                    view.mouse(NSEventTypeLeftMouseDown, 20.0, 40.0)
                    if (stage == "selected") view.mouse(NSEventTypeLeftMouseUp, 360.0, 240.0)
                }
                when (stage) {
                    "ready" -> panel.escape()
                    "cancel command" -> assertTrue(view.tryToPerform(NSSelectorFromString("cancelOperation:"), null))
                    else -> {
                        // During a focus transition the panel itself may be first responder.
                        assertTrue(panel.makeFirstResponder(null))
                        assertEquals(panel, panel.firstResponder)
                        panel.escape()
                    }
                }
                assertNull(panel.delegate, "Esc did not close the panel at stage $stage")
            } finally {
                if (panel.delegate != null) session.cancel() // Only clean up after a failed assertion.
            }
            assertTrue(events.isEmpty())
            pump()
            assertSame(CaptureResult.Cancelled, events.single())
            assertNull(tools.placement)
            assertEquals(original, app.keyWindow)
        }
    }

    @Test fun cgImageConversionAndDoubleClickPreserveEveryPixel() {
        pinleaf_test_next_cgimage()
        val events = mutableListOf<CaptureResult>()
        captureRegion { events += it }
        pump()
        val panel = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" && it.delegate != null }
        assertFalse(panel.visible)
        val view = assertNotNull(panel.contentView)
        view.mouse(NSEventTypeLeftMouseDown, 128.0, 51.0)
        view.mouse(NSEventTypeLeftMouseUp, 504.0, 310.0)
        view.mouse(NSEventTypeLeftMouseDown, 203.0, 206.0, 2)
        assertNull(panel.delegate)
        assertTrue(events.isEmpty())
        pump()
        assertIs<CaptureResult.Confirmed>(events.single()).image.use { image ->
            assertEquals(752, image.width)
            assertEquals(518, image.height)
            val expected = ByteArray(752 * 518 * 4)
            var offset = 0
            for (y in 102 until 620) for (x in 256 until 1008) {
                expected[offset++] = x.toByte()
                expected[offset++] = y.toByte()
                expected[offset++] = (x / 8 + y / 10).toByte()
                expected[offset++] = -1
            }
            assertContentEquals(expected, image.copyRgba())
        }
    }

    @Test fun desktopPinAfterCancelledSaveRetainsPositionAndAnnotations() {
        pinleaf_test_next_cgimage()
        val original = app.keyWindow
        var saved: ByteArray? = null
        val tools = DesktopTools(save = {
            saved = it.copyRgba()
            false
        }, copy = { fail("Pinning must not copy") })
        val events = mutableListOf<CaptureResult>()
        captureForDesktop(tools) { events += it }
        pump()
        val panel = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" && it.delegate != null }
        val view = assertNotNull(panel.contentView)
        view.mouse(NSEventTypeLeftMouseDown, 128.0, 51.0)
        view.mouse(NSEventTypeLeftMouseUp, 504.0, 310.0)
        view.key("a", 0u)
        view.mouse(NSEventTypeLeftMouseDown, 196.0, 203.0)
        view.mouse(NSEventTypeLeftMouseUp, 310.0, 104.0)
        view.key("s", 1u)
        assertNotNull(saved)
        assertFalse(panel.visible)
        assertNotNull(panel.delegate)
        assertTrue(events.isEmpty())
        view.key("p", 35u)
        assertNull(panel.delegate)
        assertTrue(events.isEmpty())
        pump()
        assertEquals(original, app.keyWindow)
        assertEquals(Rect(-512.0, -389.0, 376.0, 259.0), tools.placement)
        assertIs<CaptureResult.Confirmed>(events.single()).image.use { image ->
            assertEquals(752, image.width)
            assertEquals(518, image.height)
            assertContentEquals(saved, image.copyRgba())
            assertTrue((100..119).any { y -> (350..366).any { x -> image.pixel(x, y).r > 245 } })
        }
    }
}
