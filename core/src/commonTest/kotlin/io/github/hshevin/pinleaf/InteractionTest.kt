package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.math.*
import kotlin.test.*

class InteractionTest {
    @Test fun cursorNudgesSourcePixelsAndSurvivesPhysicalButtonRelease() {
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) {
            Editor(pattern(1000, 700), 1000 / scale, 700 / scale).use { e ->
                val start = Pt(110.0, 90.0) / scale
                val end = Pt(512.0, 391.0) / scale
                e.move(start)
                e.key("d")
                e.key("w")
                assertEquals(Pt(111.0, 89.0), e.view.pixel(e.pointer!!))
                e.down(start)
                e.move(end)
                e.key("a")
                e.key("s")
                e.up(end)
                assertEquals(Crop(111, 89, 511, 392), e.crop)
                e.move(Pt(200.0, 130.0) / scale)
                assertFalse(e.magnifying)
                e.key("alt")
                assertTrue(e.magnifying)
                val sample = e.source.pixel(200, 130)
                assertEquals(Effect.Color(sample.notation(false)), e.key("c"))
                e.key("shift")
                assertEquals(Effect.Color("rgb(${sample.r}, ${sample.g}, ${sample.b})"), e.key("c"))
                assertEquals(Effect.Copy, e.key("c", Mods(primary = true)))
                e.key("alt-up")
                assertFalse(e.magnifying)
                assertEquals(Effect.Save, e.key("s"))
                assertEquals(Effect.QuickSave, e.key("s", Mods(primary = true, shift = true)))
                assertEquals(Effect.Pin, e.key("t", Mods(primary = true)))
                assertEquals(Effect.Pin, e.middle(e.selection!!.center))
                assertEquals(Effect.None, e.middle(Pt.ZERO))
                val save = e.toolbar!!.box(Action.SAVE).center
                e.down(save, mods = Mods(shift = true))
                assertEquals(Effect.QuickSave, e.up(save))
            }
        }
    }

    @Test fun keyboardOnlySelectionAndHoverAtScreenEdges() {
        Editor(pattern(640, 400), 320.0, 200.0).use { e ->
            e.move(Pt.ZERO)
            e.key("w")
            e.key("a")
            assertEquals(Pt.ZERO, e.pointer)
            e.key("space")
            repeat(11) { e.key("d") }
            repeat(9) { e.key("s") }
            e.key("space")
            assertEquals(Crop(0, 0, 11, 9), e.crop)
            e.move(Pt(319.5, 199.5))
            e.key("d", Mods(alt = true))
            assertEquals(Effect.Color(e.source.pixel(639, 399).notation(false)), e.key("c"))
        }
    }

    @Test fun clickedAndDraggedLinesRightClickAndReopen() {
        Editor(pattern(800, 600), 800.0, 600.0).use { e ->
            e.drag(Pt(40.0, 50.0), Pt(700.0, 410.0))
            e.key("a")
            e.key("tab")
            assertEquals(Action.LINE, e.tool)
            val a = Pt(112.0, 90.0)
            val b = Pt(223.0, 210.0)
            val c = Pt(331.0, 91.0)
            e.drag(a, b)
            assertEquals(listOf(a, b), assertIs<Mark.Polyline>(e.marks.single()).points)
            for (point in listOf(a, b, c)) e.drag(point, point)
            assertEquals(listOf(a, b, c), e.chain)
            e.move(Pt(410.0, 350.0))
            assertEquals(4, assertIs<Mark.Polyline>(e.draft).points.size)
            assertEquals(Effect.None, e.down(c, secondary = true))
            assertEquals(listOf(a, b, c), assertIs<Mark.Polyline>(e.marks.last()).points)
            val before = e.result().use { it.copyRgba() }
            e.key("z")
            e.key("y")
            assertNotNull(e.editFrame)
            val raised = b - Pt(0.0, 72.0)
            e.drag(b, raised)
            assertEquals(raised, assertIs<Mark.Polyline>(e.marks.last()).points[1])
            e.key("tab")
            assertTrue(assertIs<Mark.Polyline>(e.marks.last()).arrow)
            e.key("z")
            e.key("z")
            assertContentEquals(before, e.result().use { it.copyRgba() })
            e.key("b")
            e.down(a)
            e.move(c)
            assertEquals(Effect.None, e.key("secondary"))
            assertIs<Mark.Brush>(e.marks.last())
            e.up(c)
            assertEquals(3, e.marks.size)
            assertFalse(e.canRedo)
            assertEquals(Effect.None, e.key("secondary"))
            assertEquals(Effect.Cancel, e.key("secondary"))
        }
    }

    @Test fun everyRestoredShapeIsEditableAndLostGrabRollsBack() {
        for (tool in listOf("r", "a", "b", "m", "l")) {
            Editor(pattern(740, 480), 740.0, 480.0).use { e ->
                e.drag(Pt(30.0, 20.0), Pt(591.0, 390.0))
                e.key(tool)
                e.drag(Pt(128.0, 109.0), Pt(345.0, 254.0))
                val first = e.marks.single()
                e.key("z")
                e.key("y")
                val handle = e.editFrame!!.grips.last()
                val dest = handle + Pt(78.0, 29.0)
                e.down(handle)
                e.move(dest)
                assertNotEquals(first, e.preview(0))
                e.interrupt()
                assertEquals(first, e.preview(0))
                e.drag(handle, dest)
                val edited = e.marks.single()
                assertNotEquals(first, edited)
                e.key("z")
                assertEquals(first, e.marks.single())
                e.key("y")
                assertEquals(edited, e.marks.single())
                e.key("]")
                assertNotEquals(edited, e.marks.single())
            }
        }
    }

    @Test fun textRotationCornerScalingAndCorrectionAreRealPixels() {
        val solid = offscreen(840, 560) { it.fill(Rect(0.0, 0.0, 840.0, 560.0), Rgba(255, 255, 255)) }
        Editor(solid, 840.0, 560.0).use { e ->
            e.drag(Pt(44.0, 21.0), Pt(729.0, 479.0))
            e.key("t")
            e.down(Pt(315.0, 230.0))
            e.commitText("文字 abcdef")
            val original = assertIs<Mark.Label>(e.marks.single())
            val f = e.editFrame!!
            e.drag(f.grips[2], f.grips[2] + Pt(70.0, 15.0))
            val enlarged = assertIs<Mark.Label>(e.marks.single())
            assertTrue(enlarged.size > original.size)
            val frame = e.editFrame!!
            val center = frame.box.center
            e.drag(frame.turn!!, center + Pt(80.0, 0.0))
            val vertical = assertIs<Mark.Label>(e.marks.single())
            assertEquals(PI / 2, vertical.angle, .03)
            e.result().use { image ->
                val dots = mutableListOf<Pt>()
                for (y in 0 until image.height) for (x in 0 until image.width) {
                    val color = image.pixel(x, y)
                    if (color.g < 175 && color.r > 200) dots += Pt(x.toDouble(), y.toDouble())
                }
                val r = Rect.bounding(dots)
                assertTrue(dots.size > 90 && r.h > 2 * r.w, "Rotated text $r")
            }
            val edit = assertIs<Effect.Input>(e.key("e"))
            assertEquals(vertical.words, edit.initial)
            e.commitText(null)
            assertEquals(vertical, e.marks.single())
            e.key("e")
            e.commitText("中文")
            assertEquals("中文", assertIs<Mark.Label>(e.marks.single()).words)
            val corner = e.editFrame!!.grips.last()
            e.down(corner)
            e.up(corner + Pt(-8.0, 20.0), Mods(shift = true))
            assertEquals(0.0, assertIs<Mark.Label>(e.marks.single()).angle)
            e.key("z")
            e.key("z")
            assertEquals(vertical, e.marks.single())
            e.key("z")
            assertEquals(enlarged, e.marks.single())
        }
    }
}
