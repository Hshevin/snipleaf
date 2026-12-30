@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.*
import io.github.hshevin.pinleaf.platform.pinleaf_test_next_cgimage
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.posix.getenv
import kotlin.test.*

/** Linked exclusively to the synthetic, never-ordered-front build of the region host. */
class InkOverlayTest {
    @Test fun confirmNativeFieldCancelNextDraftThenPin() {
        val app = NSApplication.sharedApplication
        val before = app.keyWindow
        val results = mutableListOf<CaptureResult>()
        lateinit var panel: InkPanel
        val tools = DesktopTools({ fail("Unexpected save") }, { fail("Unexpected copy") })
        tools.colorPanel = { InkPanel(it).also { created -> panel = created } }
        fun pump() {
            repeat(6) { NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01)) }
        }
        pinleaf_test_next_cgimage()
        captureForDesktop(tools) { results += it }
        pump()
        val window = app.windows.filterIsInstance<NSPanel>().single { it.title == "Pinleaf · 截图" && it.delegate != null }
        assertFalse(window.visible)
        val view = assertNotNull(window.contentView)
        fun key(chars: String, code: UShort) {
            window.sendEvent(assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                0u, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, chars, chars, false, code)))
        }
        fun mouse(at: Pt, down: Boolean) {
            val point = view.convertPoint(NSMakePoint(at.x, at.y), toView = null)
            val event = assertNotNull(NSEvent.mouseEventWithType(if (down) NSEventTypeLeftMouseDown else NSEventTypeLeftMouseUp,
                point, 0u, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 1, 1f))
            if (down) view.mouseDown(event) else view.mouseUp(event)
        }
        fun paint() {
            val image = assertNotNull(view.bitmapImageRepForCachingDisplayInRect(view.bounds))
            view.cacheDisplayInRect(view.bounds, image)
            val dir = getenv("PINLEAF_CHECKS")?.toKString() ?: return
            val bytes = assertNotNull(image.representationUsingType(NSBitmapImageFileType.NSBitmapImageFileTypePNG, emptyMap<Any?, Any>()))
            assertTrue(bytes.writeToFile("$dir/appkit-ink.png", true))
        }
        mouse(Pt(22.0, 42.0), true)
        mouse(Pt(300.0, 330.0), false)
        key("r", 15u)
        mouse(Pt(80.0, 88.0), true)
        mouse(Pt(205.0, 185.0), false)
        key("e", 14u)
        key("g", 5u)
        paint()
        key("\t", 48u)
        val field = view.subviews.filterIsInstance<NSTextField>().single()
        assertEquals("#FFFF5456", field.stringValue)
        assertTrue(field.frame.useContents { size.width } < 240)
        field.stringValue = "#802052A4"
        val confirm = Pt(panel.frame.right - 75, panel.frame.bottom - 26)
        mouse(confirm, true)
        paint()
        mouse(confirm, false)
        assertEquals(true, panel.accepted)
        assertTrue(view.subviews.filterIsInstance<NSTextField>().isEmpty())
        key("g", 5u)
        paint()
        assertEquals(Rgba(32, 82, 164, 128), panel.draft)
        assertTrue(window.makeFirstResponder(null))
        key("\u001b", 53u)
        assertFalse(panel.accepted!!)
        assertTrue(results.isEmpty())
        key("p", 35u)
        pump()
        assertFalse(window.visible)
        assertEquals(before, app.keyWindow)
        assertEquals(Rgba(32, 82, 164, 128), tools.style.tint)
        assertIs<CaptureResult.Confirmed>(results.single()).image.use { image ->
            assertEquals(556, image.width)
            assertEquals(576, image.height)
            assertEquals(Rgba(50, 100, 16), image.pixel(6, 16))
            val border = image.pixel(116, 146) // test CGImage (160,230) blended with #802052A4
            assertTrue(border.r in 94..98 && border.g in 154..158 && border.b in 101..105, border.toString())
        }
    }
}
