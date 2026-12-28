package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.test.*

internal fun pattern(w: Int, h: Int): RasterImage {
    val bytes = ByteArray(w * h * 4)
    for (i in 0 until w * h) {
        val x = i % w
        val y = i / w
        bytes[i * 4] = (17 * x).toByte()
        bytes[i * 4 + 1] = (y * 21).toByte()
        bytes[i * 4 + 2] = (y * 3 + x).toByte()
        bytes[i * 4 + 3] = -1
    }
    return RasterImage.fromRgba(w, h, bytes)
}
internal fun Editor.drag(from: Pt, to: Pt) {
    down(from)
    move(to)
    up(to)
}

class EditorTest {
    @Test fun reverseAndFractional() {
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) {
            Editor(pattern(640, 360), 640 / scale, 360 / scale).use { e ->
                e.drag(Pt(570.0, 274.0) / scale, Pt(13.0, 11.0) / scale)
                assertEquals(Crop(13, 11, 570, 274), e.crop)
                e.command(Action.STYLE)
                e.move(e.toolbar!!.box(Action.COPY).center)
                e.result().use { result ->
                    assertEquals(557, result.width)
                    assertEquals(263, result.height)
                    val bytes = result.copyRgba()
                    val original = e.source.copyRgba()
                    for (y in 0 until result.height) {
                        val offset = ((y + 11) * 640 + 13) * 4
                        assertContentEquals(original.copyOfRange(offset, offset + 557 * 4),
                            bytes.copyOfRange(y * 557 * 4, (y + 1) * 557 * 4))
                    }
                }
            }
        }
    }

    @Test fun moveAndHandleClamp() {
        Editor(pattern(800, 600), 800.0, 600.0).use { e ->
            e.drag(Pt(120.0, 100.0), Pt(400.0, 300.0))
            e.drag(Pt(210.0, 165.0), Pt(-500.0, 1000.0))
            assertEquals(Crop(0, 400, 280, 600), e.crop)
            e.drag(Pt(280.0, 400.0), Pt(305.0, 210.0))
            assertEquals(Crop(0, 210, 305, 600), e.crop)
            e.key("right")
            e.key("up", Mods(shift = true))
            e.key("right", Mods(primary = true))
            e.key("down", Mods(alt = true))
            assertEquals(Crop(1, 201, 307, 590), e.crop)
            e.drag(Pt(1.0, 201.0), Pt(400.0, 700.0))
            assertEquals(Crop(306, 589, 307, 590), e.crop)
            e.result().use { assertEquals(e.source.pixel(306, 589), it.pixel(0, 0)) }
        }
    }

    @Test fun noSelectionNoOutput() {
        Editor(pattern(500, 500), 500.0, 500.0).use { e ->
            assertEquals(Effect.None, e.key("enter"))
            e.drag(Pt(23.0, 23.0), Pt(23.0, 23.0))
            assertNull(e.crop)
            assertEquals(Effect.None, e.key("p"))
            assertEquals(Effect.Cancel, e.key("escape"))
            e.key("a", Mods(primary = true))
            assertEquals(e.extent, e.crop)
            assertEquals(Effect.Copy, e.down(Pt(122.0, 123.0), twice = true))
            assertEquals(Effect.Pin, e.key("p"))
            assertEquals(Effect.Save, e.key("s"))
            assertEquals(Effect.Copy, e.key("enter"))
        }
    }

    @Test fun lostGrabAndClickOutside() {
        Editor(pattern(640, 480), 640.0, 480.0).use { e ->
            e.drag(Pt(55.0, 66.0), Pt(333.0, 255.0))
            val before = e.crop
            for (p in listOf(Pt(2.0, 2.0), Pt(55.0, 66.0), Pt(155.0, 172.0))) {
                e.down(p)
                e.move(Pt(232.0, 25.0))
                e.interrupt()
                assertEquals(before, e.crop)
            }
            val outside = Pt(550.0, 430.0)
            e.drag(outside, outside)
            assertEquals(before, e.crop)
            e.down(e.toolbar!!.box(Action.COPY).center)
            assertEquals(Effect.None, e.up(outside))
            assertEquals(before, e.crop)
        }
    }

    @Test fun annotationsUndoAndFork() {
        Editor(pattern(610, 410), 610.0, 410.0).use { e ->
            e.drag(Pt(30.0, 40.0), Pt(560.0, 300.0))
            val clean = e.result().use { it.copyRgba() }
            val frames = mutableListOf(clean)
            for ((i, k) in listOf("r", "a", "b", "m", "t").withIndex()) {
                e.key(k)
                val from = Pt(50.0 + 83 * i, 95.0)
                if (k == "t") {
                    assertIs<Effect.Input>(e.down(from))
                    e.commitText("  测试 中文  ")
                } else e.drag(from, from + Pt(78.0, 86.0))
                val after = e.result().use { it.copyRgba() }
                assertFalse(frames.last().contentEquals(after), k)
                frames += after
                assertEquals(i + 1, e.marks.size)
            }
            assertEquals("测试 中文", (e.marks.last() as Mark.Label).words)
            for (i in 4 downTo 0) {
                e.key("z", Mods(primary = true))
                assertContentEquals(frames[i], e.result().use { it.copyRgba() })
            }
            assertFalse(e.canUndo)
            for (i in 1..5) {
                e.key("z", Mods(primary = true, shift = true))
                assertContentEquals(frames[i], e.result().use { it.copyRgba() })
            }
            e.key("z")
            e.down(Pt(100.0, 200.0))
            e.commitText(null)
            assertTrue(e.canRedo)
            e.key("b")
            e.drag(Pt(100.0, 210.0), Pt(100.0, 210.0))
            assertFalse(e.canRedo)
            assertEquals(5, e.marks.size)
        }
    }

    @Test fun keyboardAndPalette() {
        Editor(pattern(600, 400), 600.0, 400.0).use { e ->
            e.drag(Pt(40.0, 30.0), Pt(550.0, 260.0))
            e.key("tab")
            e.key("tab")
            e.key("space")
            assertEquals(Action.BOX, e.tool)
            val style = e.toolbar!!.box(Action.STYLE).center
            e.drag(style, style)
            assertTrue(e.palette)
            val color = e.toolbar!!.cells.first { it.button == Button.Color(3) }.box.center
            e.drag(color, color)
            assertEquals(3, e.style.color)
            e.key("]")
            assertEquals(1, e.style.weight)
            assertEquals(Effect.None, e.key("escape"))
            assertFalse(e.palette)
            assertEquals(Effect.Cancel, e.key("escape"))
        }
    }

    @Test fun viewportLetterboxAndBoundaries() {
        Editor(pattern(800, 400), 600.0, 600.0).use { e ->
            assertEquals(Rect(0.0, 150.0, 600.0, 300.0), e.view.image)
            e.drag(Pt(45.0, 80.0), Pt(127.0, 240.0))
            assertNull(e.crop)
            e.drag(Pt(0.0, 150.0), Pt(700.0, 700.0))
            assertEquals(e.extent, e.crop)
            e.resize(400.0, 300.0)
            assertEquals(Rect(0.0, 50.0, 400.0, 200.0), e.selection)
        }
    }

    @Test fun paletteFitsEdges() {
        for (w in listOf(240, 320, 390, 480, 520, 900, 1920)) for (h in listOf(220, 375, 1080)) {
            val view = Rect(0.0, 0.0, w.toDouble(), h.toDouble())
            for (x in listOf(0.0, w * .5, w - 1.0)) for (y in listOf(0.0, h * .5, h - 1.0))
                for (box in listOf(Rect(x, y, 1.0, 1.0), view)) for (open in listOf(true, false)) {
                    val bar = Toolbar.layout(view, box, open)
                    assertEquals(bar.frame, view.intersection(bar.frame))
                    val pal = bar.palette
                    if (pal != null) {
                        assertNull(bar.frame.intersection(pal), "width=$w, height=$h")
                        assertTrue(view.contains(pal.center))
                    }
                    for (cell in bar.cells) {
                        assertEquals(cell.button, bar.hit(cell.box.center))
                        assertTrue(view.contains(cell.box.center))
                        assertTrue(cell.box.w >= 18)
                    }
                    for (item in Action.entries) assertEquals(Button.Command(item), bar.hit(bar.box(item).center))
                }
        }
    }

}
