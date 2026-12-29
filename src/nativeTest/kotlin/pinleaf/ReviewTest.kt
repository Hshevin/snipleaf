@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.*
import io.github.hshevin.pinleaf.*
import kotlinx.cinterop.toKString
import platform.posix.getenv
import kotlin.test.*

class ReviewTest {
    @Test fun cardAndColorControl() {
        val dir = getenv("PINLEAF_CHECKS")?.toKString() ?: return
        val card = assertIs<ClipboardResult.Success<ClipboardPin>>(textCard("文本",
            "周五 · 拍摄清单\n16:30  山脊集合，带上三脚架。\n17:10  等最后一束光。"))
        card.value.image.use { assertTrue(it.writePng("$dir/text-card.png")) }
        val source = RasterImage.load("$dir/card.png") ?: return
        Editor(source, 960.0, 600.0, colorPanel = ::InkPanel).use { e ->
            e.down(Pt(120.0, 70.0))
            e.up(Pt(610.0, 463.0))
            e.key("a")
            e.key("]")
            e.down(Pt(231.0, 328.0))
            e.up(Pt(463.0, 235.0))
            e.key("e")
            e.key("g")
            fun render() = offscreen(960, 600, paint = e::paint)
            render().close()
            assertIs<Effect.Input>(e.key("tab"))
            e.commitText("#F0125370")
            render().use { assertTrue(it.writePng("$dir/ink-panel.png")) }
        }
    }
}
