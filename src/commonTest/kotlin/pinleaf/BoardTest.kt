package pinleaf

import io.github.hshevin.marki.*
import kotlin.test.*

internal fun pattern(w: Int = 96, h: Int = 54): RasterImage {
    val bytes = ByteArray(w * h * 4)
    for (i in 0 until w * h) {
        bytes[i * 4] = (i % w).toByte()
        bytes[i * 4 + 1] = (i / w).toByte()
        bytes[i * 4 + 2] = (i * 7).toByte()
        bytes[i * 4 + 3] = -1
    }
    return RasterImage.fromRgba(w, h, bytes)
}

internal class TestWindows : PinWindows {
    val open = mutableMapOf<Int, Pt>()
    var fail = false
    override fun open(id: Int, pin: Pin): Boolean {
        if (fail) return false
        assertNull(open.put(id, pin.origin ?: Pt(40.0, 80.0)))
        return true
    }
    override fun locate(id: Int) = open[id]
    override fun close(id: Int) { assertNotNull(open.remove(id)) }
}

class BoardTest {
    @Test fun transformationsMatchEveryPixelAndDoNotChangeSource() {
        val source = pattern(97, 55)
        val expected = source.copyRgba()
        Pin(source, Pt(97.0, 55.0)).use { pin ->
            for (flip in 0..1) {
                for (quarter in 0..3) {
                    val size = if (quarter % 2 == 0) Pt(97.0, 55.0) else Pt(55.0, 97.0)
                    assertEquals(size, pin.size)
                    pin.export { result ->
                        assertEquals(size.x.toInt(), result.width)
                        assertEquals(size.y.toInt(), result.height)
                        for (y in 0 until 55) for (x in 0 until 97) {
                            val m = if (flip == 0) x else 96 - x
                            val (dx, dy) = when (quarter) {
                                0 -> m to y
                                1 -> 54 - y to m
                                2 -> 96 - m to 54 - y
                                else -> y to 96 - m
                            }
                            val p = pin.sample(Pt(dx.toDouble(), dy.toDouble()), size.x, size.y)
                            assertEquals(Pt(x.toDouble(), y.toDouble()), p)
                            assertEquals(source.pixel(x, y), result.pixel(dx, dy))
                        }
                    }
                    pin.rotate(true)
                }
                pin.flip(false)
            }
            pin.rotate(false)
            pin.flip(true)
            pin.export { result ->
                assertEquals(source.pixel(0, 0), result.pixel(0, 0))
                assertEquals(source.pixel(96, 54), result.pixel(54, 96))
            }
            assertContentEquals(expected, pin.image.copyRgba())
        }
    }

    @Test fun zoomThumbnailAndLensNeverEnterOutput() {
        Pin(pattern(680, 440), Pt(170.0, 110.0)).use { pin ->
            pin.rotate(true)
            val before = pin.export { it.copyRgba() }
            pin.adjust(-3.0, true)
            pin.toggleThumbnail()
            assertEquals(Pt(55.0, 85.0), pin.size)
            pin.toggleThumbnail()
            assertEquals(Pt(110.0, 170.0), pin.size)
            pin.reset(2.0)
            assertEquals(Pt(220.0, 340.0), pin.size)
            assertEquals(1.0, pin.opacity)
            val clean = offscreen(220, 340) { pin.paint(it, 220.0, 340.0) }.use { it.copyRgba() }
            assertTrue(pin.inspect(Pt(28.0, 31.0), 220.0, 340.0))
            var value = ""
            pin.copyColor { value = it; true }
            val color = pin.image.pixel(62, 383)
            assertEquals(Rgba.toHex(color).uppercase(), value)
            pin.menuAt(Pt(28.0, 31.0), 220.0, 340.0)
            assertEquals(value, pin.contextColor)
            pin.switchFormat()
            pin.copyColor { value = it; true }
            assertEquals("rgb(${color.r}, ${color.g}, ${color.b})", value)
            offscreen(220, 340) { pin.paint(it, 220.0, 340.0) }.use {
                assertFalse(clean.contentEquals(it.copyRgba()))
            }
            assertContentEquals(before, pin.export { it.copyRgba() })
            pin.stopInspecting()
            pin.reset(1.0)
            assertEquals(Pt(440.0, 680.0), pin.size)
        }
        Pin(pattern(3, 1), Pt(3.0, 1.0)).use {
            it.reset()
            assertEquals(Pt(24.0, 24.0), it.size)
            assertEquals(Rect(10.0, 11.0, 3.0, 1.0), it.content(24.0, 24.0))
            assertNull(it.sample(Pt.ZERO, 24.0, 24.0))
        }
    }

    @Test fun groupingVisibilityRecoveryAndPermanentRemovalHaveSeparateLifetimes() {
        val windows = TestWindows()
        val board = PinBoard(windows)
        val images = List(4) { pattern() }
        board.recovery = 2
        images.forEach { assertTrue(board.add(it, Pt(96.0, 54.0), null)) }
        val moved = Pt(-1104.0, 324.0)
        windows.open[1] = moved
        board.move(2, 2)
        board.move(3, 3)
        board.select(1)
        assertEquals(setOf(1, 4), windows.open.keys)
        board.toggle()
        assertTrue(windows.open.isEmpty())
        assertFalse(board.canRecover)
        board.toggle()
        assertEquals(moved, windows.open[1])
        board.select(0)
        assertEquals(4, windows.open.size)
        board.dismiss(1)
        board.dismiss(2)
        board.dismiss(3)
        assertTrue(images.first().isClosed)
        board.destroyGroup(2)
        assertTrue(images[1].isClosed)
        assertTrue(board.recover())
        assertEquals(3, board[3]?.group)
        assertFalse(board.canRecover)
        board.dismiss(3, permanent = true)
        assertTrue(images[2].isClosed)
        board.closeAll()
        assertTrue(board.canRecover)
        board.forgetClosed()
        assertTrue(images.all { it.isClosed })
        assertFalse(board.recover())
        board.close()
    }

    @Test fun failedWindowCreationDoesNotConsumeRecovery() {
        val windows = TestWindows()
        val image = pattern()
        PinBoard(windows).use { board ->
            assertTrue(board.add(image, Pt(96.0, 54.0), Pt(-16.0, 43.0)))
            board.dismiss(1)
            windows.fail = true
            assertFalse(board.recover())
            assertTrue(board.canRecover)
            val rejected = pattern()
            assertFalse(board.add(rejected, Pt(96.0, 54.0), null))
            assertTrue(rejected.isClosed)
            windows.fail = false
            assertTrue(board.recover())
            assertEquals(Pt(-16.0, 43.0), windows.open[1])
            board.recovery = 0
            board.dismiss(1)
            assertTrue(image.isClosed)
        }
    }
}
