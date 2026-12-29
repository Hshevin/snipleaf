package pinleaf

import io.github.hshevin.marki.*
import kotlin.test.*

class PinResizeTest {
    @Test fun eightEdgesKeepAspectAndExportPixels() {
        Pin(pattern(400, 240), Pt(200.0, 120.0)).use { pin ->
            val original = pin.image.copyRgba()
            val start = Rect(-510.0, -205.0, 200.0, 120.0)
            for (edge in ResizeEdge.entries) {
                val limits = pin.resizeLimits()
                val frame = edge.resize(start, Pt(32.0, -24.0), limits)
                pin.resized(Pt(frame.w, frame.h))
                assertEquals(400.0 / 240, pin.size.x / pin.size.y, 1e-9)
                assertContentEquals(original, pin.export { it.copyRgba() })
            }
            pin.resized(Pt(320.0, 192.0))
            pin.adjust(1.0, false)
            assertEquals(Pt(360.0, 216.0), pin.size)
            pin.reset(2.0)
            assertEquals(Pt(200.0, 120.0), pin.size)
        }
    }

    @Test fun systemSizeLetterboxesAndKeepsPickingAccurate() {
        Pin(pattern(400, 240), Pt(400.0, 240.0)).use { pin ->
            pin.resized(Pt(500.0, 500.0))
            assertEquals(Rect(0.0, 100.0, 500.0, 300.0), pin.content(500.0, 500.0))
            assertNull(pin.sample(Pt(12.0, 94.0), 500.0, 500.0))
            assertEquals(Pt.ZERO, pin.sample(Pt(0.0, 100.0), 500.0, 500.0))
            assertEquals(Pt(399.0, 239.0), pin.sample(Pt(499.9, 399.9), 500.0, 500.0))
            pin.rotate(true)
            assertEquals(Rect(100.0, 0.0, 300.0, 500.0), pin.content(500.0, 500.0))
            pin.resized(Pt(300.0, 500.0))
            assertEquals(240.0 / 400, pin.resizeLimits().aspectRatio)
            assertEquals(Pt(0.0, 239.0), pin.sample(Pt.ZERO, 300.0, 500.0))
            pin.export { assertEquals(240, it.width); assertEquals(400, it.height) }
        }
    }

    @Test fun cancelRestoresThinAndThumbnailView() {
        Pin(pattern(3, 420), Pt(3.0, 420.0)).use { pin ->
            assertNull(pin.resizeLimits().aspectRatio)
            val old = pin.viewSize()
            pin.resized(Pt(80.0, 840.0))
            assertEquals(Rect(37.0, 0.0, 6.0, 840.0), pin.content(80.0, 840.0))
            val enlarged = pin.viewSize()
            pin.toggleThumbnail()
            val preview = pin.viewSize()
            assertTrue(pin.thumbnail)
            pin.resized(Pt(50.0, 210.0))
            assertFalse(pin.thumbnail)
            pin.revertResize(preview)
            assertTrue(pin.thumbnail)
            pin.revertResize(enlarged)
            assertEquals(Pt(80.0, 840.0), pin.size)
            pin.revertResize(old)
            assertEquals(Pt(24.0, 420.0), pin.size)
            pin.resized(Pt(Double.NaN, 50.0))
            assertEquals(old, pin.viewSize())
        }
    }
}
