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
        p1.reset()
        assertEquals(Pt(180.0, 120.0), p1.size)
        p1.close()
        assertTrue(p1.image.isClosed)
        assertFalse(p2.image.isClosed)
        assertEquals(1.0, p2.zoom)
        assertEquals(1.0, p2.opacity)
        p2.close()
    }
}
