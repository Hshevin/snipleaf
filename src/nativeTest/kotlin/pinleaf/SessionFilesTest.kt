@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.*
import kotlinx.cinterop.toKString
import pinleaf.host.*
import platform.posix.getenv
import kotlin.test.*

class SessionFilesTest {
    @Test fun optInResumeUsesOneSnapshotAndExcludesClosedPins() {
        val home = getenv("PINLEAF_TEST_HOME")?.toKString() ?: return
        check(home.endsWith("pinleaf-private-test"))
        val disk = LocalFiles(home)
        assertFalse(Preferences().keepPins)
        assertEquals(0, Preferences().replay)
        val value = Preferences(5, 1, false, true)
        assertTrue(disk.save(value))
        assertEquals(value, disk.preferences())
        val expected: ByteArray
        val moved = Pt(-384.0, 121.0)
        PinBoard(TestWindows()).use { board ->
            assertTrue(board.add(pattern(), Pt(96.0, 54.0), moved, original = "本次会话的合成文字"))
            assertTrue(board.add(pattern(), Pt(96.0, 54.0), null))
            board.dismiss(2)
            val pin = board[1]!!
            pin.rotate(false)
            pin.flip(false)
            pin.adjust(-5.0, true)
            pin.toggleThumbnail()
            board.move(1, 2)
            expected = pin.export { it.copyRgba() }
            board.toggle()
            assertTrue(disk.suspendPins(board))
        }
        val windows = TestWindows()
        PinBoard(windows).use { next ->
            assertTrue(disk.resumePins(next))
            assertEquals(1, next.count)
            assertTrue(next.hidden)
            assertTrue(windows.open.isEmpty())
            assertFalse(next.canRecover)
            next.toggle()
            assertEquals(moved, windows.open[1])
            assertEquals(2, next[1]?.group)
            assertEquals(.5, next[1]?.opacity)
            assertEquals(true, next[1]?.thumbnail)
            assertNull(next[1]?.original)
            assertContentEquals(expected, next[1]!!.export { it.copyRgba() })
            assertNull(RasterImage.load("$home/pin-0.png"))
            next.destroyGroup(2)
            assertTrue(disk.suspendPins(next))
        }
        PinBoard(TestWindows()).use { empty ->
            assertTrue(disk.resumePins(empty))
            assertEquals(0, empty.count)
            assertTrue(pl_store("$home/open-pins-v2", "unexpected record") != 0)
            assertFalse(disk.resumePins(empty))
            assertEquals(0, empty.count)
        }
        assertTrue(pl_remove("$home/desktop-v2") != 0)
        assertEquals(Preferences(), disk.preferences())
    }
}
