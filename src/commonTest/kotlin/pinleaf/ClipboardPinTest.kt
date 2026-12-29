package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.marki.ClipboardFormat.*
import kotlin.test.*

class ClipboardPinTest {
    @Test fun mixedOffersPreferExistingImageWorkflow() {
        assertEquals(IMAGE, preferredFormat(setOf(HTML, FILES, TEXT, IMAGE)))
        assertEquals(FILES, preferredFormat(setOf(HTML, TEXT, FILES)))
        assertEquals(TEXT, preferredFormat(setOf(HTML, TEXT)))
        assertEquals(HTML, preferredFormat(setOf(HTML)))
        assertNull(preferredFormat(emptySet()))
    }

    @Test fun breaksRespectWordsAndSurrogates() {
        val source = "项目记录\r\n\t还剩两步\n\n" + "https://example.invalid/".repeat(3) +
            "e\u0301👩‍🚀👍🏾".repeat(9)
        val rows = assertNotNull(wrapCard(source) { it.length * 24.0 })
        assertEquals(listOf("项目记录", "    还剩两步", ""), rows.take(3))
        assertEquals(source.replace("\t", "    ").lines().joinToString(""), rows.joinToString(""))
        for (row in rows) {
            assertTrue(row.length <= 20)
            assertFalse(row.startsWith("\u0301") || row.startsWith("\u200D") || row.endsWith("\u200D"))
            assertFalse(row.startsWith("🏾") || row.firstOrNull()?.isLowSurrogate() == true)
            assertFalse(row.lastOrNull()?.isHighSurrogate() == true)
        }
    }

    @Test fun oversizeCardsNeverSilentlyTruncate() {
        assertEquals(ClipboardResult.Failure.EMPTY, textCard("文本", "\n \t"))
        assertEquals(ClipboardResult.Failure.TOO_LARGE, textCard("文本", "x".repeat(32769)))
        assertEquals(ClipboardResult.Failure.TOO_LARGE, textCard("文本", "a\n".repeat(48)))
        val result = assertIs<ClipboardResult.Success<ClipboardPin>>(textCard("文本", "行\n".repeat(47) + "末"))
        result.value.image.use { assertEquals((58 + 48 * 26) * 2, it.height) }
    }

    @Test fun cardPixelsAndOriginalSurviveRecoveryAndRotation() {
        val text = "确定方案  ×  Pinleaf\n11:00  Review"
        val card = assertIs<ClipboardResult.Success<ClipboardPin>>(textCard("文本", text)).value
        val windows = TestWindows()
        PinBoard(windows).use { board ->
            val image = card.image
            assertEquals(220, image.height)
            val paper = image.pixel(0, 0)
            for (start in listOf(80, 132)) {
                assertTrue((start until start + 52).any { y ->
                    (28 until image.width - 28).any { x -> image.pixel(x, y).r < paper.r - 40 }
                }, "Missing line at $start")
            }
            assertTrue(board.add(image, Pt(image.width * .5, image.height * .5), null, card.original))
            board[1]!!.rotate(true)
            board.dismiss(1)
            assertTrue(board.recover())
            assertEquals(text, board[1]!!.original)
            assertTrue(board[1]!!.export { it.width == 220 && it.height == image.width })
            board.dismiss(1, permanent = true)
            assertTrue(image.isClosed)
        }
    }
}
