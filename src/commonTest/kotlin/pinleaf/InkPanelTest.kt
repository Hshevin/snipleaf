package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.*
import kotlin.test.*

class InkPanelTest {
    private lateinit var panel: InkPanel
    private fun editor(w: Int = 800, h: Int = 500, label: String? = null): Editor {
        val source = offscreen(w, h) { it.fill(Rect(0.0, 0.0, w.toDouble(), h.toDouble()), Rgba(255, 255, 255)) }
        return Editor(source, w.toDouble(), h.toDouble(), confirmLabel = label,
            colorPanel = if (label != null) null else { color -> InkPanel(color).also { panel = it } }).apply {
            key("a", Mods(primary = true))
        }
    }
    private fun Editor.draw() = offscreen(source.width, source.height, paint = ::paint).close()
    private fun Editor.click(at: Pt): Effect { down(at); return up(at) }

    @Test fun editSelectedColorAsOneChange() = editor().use { e ->
        e.key("r")
        e.down(Pt(50.0, 50.0))
        e.up(Pt(250.0, 250.0))
        e.key("e")
        val before = e.marks.single()
        e.key("i")
        e.click(e.toolbar!!.cells.single { it.button == Button.Custom }.box.center)
        e.draw()
        assertNull(e.toolbar)
        assertEquals(Effect.None, e.middle(Pt(100.0, 100.0)))
        assertEquals(Effect.None, e.key("s"))
        assertEquals(Effect.None, e.key("c", Mods(primary = true)))
        assertEquals(Effect.None, e.key(","))
        val request = assertIs<Effect.Input>(e.key("tab"))
        assertEquals("#FFFF5456", request.initial)
        e.commitText("#803BCC93")
        assertEquals(Rgba(59, 204, 147, 128), panel.draft)
        assertEquals(before, e.marks.single())
        e.draw()
        e.key("tab")
        e.commitText("0")
        e.draw()
        assertEquals(Effect.None, e.key("enter"))
        assertEquals(Rgba(0, 204, 147, 128), e.style.tint)
        assertEquals(e.style.tint, (e.marks.single() as Mark.Box).color)
        e.result().use {
            val pixel = it.pixel(50, 125)
            assertTrue(pixel.r in 125..129 && pixel.g in 227..232 && pixel.b in 198..204, pixel.toString())
            assertEquals(Rgba(255, 255, 255), it.pixel(675, 370))
        }
        e.key("z")
        assertEquals(before, e.marks.single())
        e.key("y")
        assertEquals(e.style.tint, (e.marks.single() as Mark.Box).color)
        e.key("]")
        assertEquals(Rgba(0, 204, 147, 128), e.style.tint)
        e.key("3")
        assertEquals(colors[2], e.style.tint)
        assertEquals(Effect.Copy, e.key("enter"))
    }

    @Test fun invalidInputEscAndCaptureLoss() = editor().use { e ->
        e.key("g")
        e.draw()
        val origin = panel.frame.topLeft
        assertIs<Effect.Input>(e.click(origin + Pt(175.0, 84.0)))
        e.commitText("#xyz")
        e.draw()
        assertEquals(Effect.None, e.key("enter"))
        assertNull(panel.accepted)
        e.click(origin + Pt(175.0, 84.0))
        e.commitText("183D51")
        e.draw()
        val initial = panel.draft
        assertEquals(Rgba(24, 61, 81), initial)
        e.down(origin + Pt(70.0, 118.0))
        e.move(Pt(799.0, 499.0))
        assertEquals(255, panel.draft.r)
        e.interrupt()
        assertEquals(initial, panel.draft)
        e.down(origin + Pt(100.0, 118.0))
        e.key("escape")
        assertEquals(initial, panel.draft)
        e.up(Pt.ZERO)
        assertNull(panel.accepted)
        assertEquals(Effect.None, e.key("escape"))
        assertFalse(panel.accepted!!)
        assertEquals(Style(), e.style)
        assertFalse(e.canUndo)
        assertEquals(Effect.Cancel, e.key("escape"))
    }

    @Test fun smallScreensAndTransparentLabels() {
        for ((w, h) in listOf(212 to 244, 160 to 120, 384 to 820, 520 to 300)) editor(w, h).use { e ->
            e.key("g")
            e.draw()
            val box = panel.frame
            assertTrue(box.x >= 0 && box.y >= 0 && box.right <= w && box.bottom <= h)
            e.key("tab")
            e.commitText("#00FF00FF")
            e.draw()
            e.click(Pt(box.x + box.w * .72, box.bottom - box.h * .09))
            assertEquals(true, panel.accepted)
            e.key("t")
            assertIs<Effect.Input>(e.down(Pt(28.0, 36.0)))
            e.commitText("测试")
            assertEquals(0, (e.marks.single() as Mark.Label).color.a)
            e.result().use { assertContentEquals(e.source.copyRgba(), it.copyRgba()) }
        }
    }

    @Test fun translucentJoinsArePaintedOnce() = editor().use { e ->
        e.key("g")
        e.draw()
        assertIs<Effect.Input>(e.key("tab"))
        e.commitText("#80000000")
        e.key("enter")
        e.key("]")
        e.key("r")
        e.down(Pt(80.0, 80.0))
        e.up(Pt(180.0, 180.0))
        e.key("a")
        e.down(Pt(80.0, 280.0))
        e.up(Pt(280.0, 280.0))
        e.result().use { result ->
            assertEquals(255, result.pixel(130, 130).r)
            for ((x, y) in listOf(80 to 80, 179 to 179, 125 to 80, 80 to 125, 120 to 280, 263 to 280))
                assertTrue(result.pixel(x, y).r in 125..129, "Wrong coverage at $x,$y")
            assertTrue(result.copyRgba().all { it.toInt() and 255 >= 125 })
        }
    }

    @Test fun embeddedHostRetainsOriginalPalette() = editor(label = "制卡").use { e ->
        e.key("g")
        e.key("i")
        assertFalse(e.toolbar!!.cells.any { it.button == Button.Custom })
        assertEquals(Effect.None, e.key("escape"))
        assertEquals(Effect.Copy, e.key("enter"))
    }
}
