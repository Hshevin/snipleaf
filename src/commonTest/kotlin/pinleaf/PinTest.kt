package pinleaf

import io.github.hshevin.marki.*
import kotlin.test.*

class PinTest {
    private fun pattern(w: Int, h: Int) = offscreen(w, h) { it.fill(Rect(0.0, 0.0, w.toDouble(), h.toDouble()), Rgba(17, 31, 49)) }
    @Test fun pinsAreIndependent() {
        val p1 = Pin(pattern(360, 240), Pt(180.0, 120.0))
        val p2 = Pin(pattern(600, 400), Pt(600.0, 400.0))
        val before = p1.image.copyRgba()
        repeat(30) { p1.adjust(-1.0, true); p1.adjust(1.0, false) }
        assertEquals(.15, p1.opacity)
        assertEquals(16.0, p1.zoom)
        assertContentEquals(before, p1.image.copyRgba())
        p1.reset(2.0)
        assertEquals(Pt(180.0, 120.0), p1.size)
        p1.close()
        assertTrue(p1.image.isClosed)
        assertFalse(p2.image.isClosed)
        assertEquals(1.0, p2.zoom)
        assertEquals(1.0, p2.opacity)
        p2.close()
    }

    @Test fun thinImagesHaveADragTargetWithoutStretchingTheImage() {
        Pin(pattern(3, 420), Pt(3.0, 420.0)).use { pin ->
            assertEquals(Pt(24.0, 420.0), pin.size)
            assertEquals(Rect(10.0, 0.0, 3.0, 420.0), pin.content(24.0, 420.0))
            val original = pin.image.copyRgba()
            offscreen(24, 420) { pin.paint(it, 24.0, 420.0) }.use { preview ->
                assertEquals(pin.image.pixel(1, 45), preview.pixel(11, 45))
                assertEquals(Rgba(31, 39, 49), preview.pixel(9, 45))
                assertEquals(Rgba(31, 39, 49), preview.pixel(13, 45))
            }
            pin.adjust(-18.0, false)
            assertEquals(24.0, pin.size.x)
            assertContentEquals(original, pin.image.copyRgba())
        }
        Pin(pattern(4, 4), Pt(4.0, 4.0)).use { pin ->
            assertEquals(Pt(44.0, 44.0), pin.size)
            assertEquals(Rect(0.0, 0.0, 44.0, 44.0), pin.content(44.0, 44.0))
            assertEquals(4, pin.image.width)
        }
    }
}
