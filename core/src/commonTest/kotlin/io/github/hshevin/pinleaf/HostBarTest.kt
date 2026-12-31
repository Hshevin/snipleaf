package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.test.*

private class Strip : HostBar {
    override val skin = Skin.Leaf
    override var size = Pt(320.0, 44.0)
    override var tools = false
    var frame = Rect(0.0, 0.0, 0.0, 0.0)
    var menu: Rect? = null
    var note = ""
    var interrupted = 0
    override fun place(frame: Rect, bounds: Rect) { this.frame = frame }
    override fun paint(canvas: Canvas, pointer: Pt?) {}
    override fun cursor(at: Pt) = if (frame.contains(at) || menu?.contains(at) == true) Cursor.HAND else null
    override fun down(at: Pt): Boolean {
        if (menu != null && cursor(at) == null) { menu = null; return true }
        return cursor(at) != null
    }
    override fun up(at: Pt): Effect = when {
        !frame.contains(at) -> Effect.None
        at.x < frame.x + 100 -> Effect.Input(frame.topLeft, 13.0, note, 190.0, "写一句")
        at.x > frame.right - 60 -> Effect.Copy
        else -> Effect.None
    }
    val keys = mutableListOf<String>()
    override fun key(name: String, mods: Mods): Effect? {
        keys += name
        return when {
            name == "c" && mods.primary -> Effect.Copy
            name == "n" -> Effect.Input(frame.topLeft, 13.0, note, 190.0, "写一句")
            else -> null
        }
    }
    override fun text(value: String?, entered: Boolean): Effect {
        if (value != null) note = value
        return if (entered) Effect.Copy else Effect.None
    }
    override fun interrupt() { interrupted++ }
    var lent: RasterImage? = null
    var ended = false
    override fun confirmed(image: RasterImage) {
        assertFalse(ended || image.isClosed)
        lent = image
    }
}

class HostBarTest {
    private val bar = Strip()
    private fun editor(w: Double = 640.0, h: Double = 400.0) = Editor(pattern(1280, 800), w, h, confirmLabel = "确认", host = bar)
    private fun Editor.choose(l: Double = 60.0, t: Double = 60.0, r: Double = 500.0, b: Double = 240.0) {
        down(Pt(l, t)); move(Pt(r, b)); up(Pt(r, b))
        checkNotNull(strip) // Laid out by the first frame in an application.
    }
    private fun Editor.click(at: Pt): Effect { move(at); down(at); return up(at) }

    @Test fun toolsStandBesideTheStripOnlyWhenAsked() = editor().use { e ->
        assertNull(e.strip)
        e.choose()
        val strip = assertNotNull(e.strip)
        assertEquals(strip, bar.frame)
        assertTrue(strip.top > 240 && strip.right == 500.0)
        assertNull(e.toolbar)
        e.key("a")
        assertTrue(bar.tools)
        val tools = assertNotNull(e.toolbar)
        assertFalse(tools.frame.intersects(strip))
        assertTrue(tools.cells.none { it.button == Button.Command(Action.COPY) || it.button == Button.Command(Action.CANCEL) })
        e.key("i")
        assertFalse(assertNotNull(assertNotNull(e.toolbar).palette).intersects(strip))
        // The size may change while a host's label does.
        bar.size = Pt(420.0, 44.0)
        assertEquals(420.0, e.strip?.w)
        // Nothing is in the way while the selection is dragged.
        e.key("escape"); e.key("v")
        e.down(Pt(200.0, 150.0)); e.move(Pt(220.0, 160.0))
        assertNull(e.strip)
    }

    @Test fun aSelectionOfTheWholeScreenKeepsBothRowsInside() = editor().use { e ->
        e.key("a", Mods(primary = true))
        e.key("r")
        e.key("i")
        val bounds = e.view.bounds
        val rows = listOfNotNull(e.strip, e.toolbar?.frame, e.toolbar?.palette)
        assertEquals(3, rows.size)
        for (row in rows) assertEquals(row, row.intersection(bounds))
        for (i in rows.indices) for (j in 0 until i) assertFalse(rows[i].intersects(rows[j]), "$i $j $rows")
    }

    @Test fun theNoteIsTypedOverTheStripAndReturnConfirms() = editor().use { e ->
        e.choose()
        val field = Pt(bar.frame.x + 20, bar.frame.centerY)
        val request = assertIs<Effect.Input>(e.click(field))
        assertEquals("写一句", request.hint)
        assertNotNull(e.strip)
        // Letters belong to the field and not to the tools.
        e.key("a")
        assertFalse(bar.tools)
        assertEquals(Effect.None, e.finishInput("海岸"))
        assertEquals("海岸", bar.note)
        assertIs<Effect.Input>(e.click(field))
        assertEquals(Effect.None, e.finishInput(null))
        assertEquals("海岸", bar.note)
        assertIs<Effect.Input>(e.click(field))
        assertEquals(Effect.Copy, e.finishInput("潮线", entered = true))
        assertTrue(e.marks.isEmpty())
    }

    @Test fun anOpenMenuTakesThePressBesideIt() = editor().use { e ->
        e.choose()
        val before = e.crop
        assertNotNull(e.strip)
        bar.menu = Rect(10.0, 10.0, 40.0, 40.0)
        e.click(Pt(600.0, 40.0))
        assertNull(bar.menu)
        assertEquals(before, e.crop)
        e.down(bar.frame.center)
        e.interrupt()
        assertEquals(1, bar.interrupted)
        assertEquals(before, e.crop)
        assertEquals(Effect.Copy, e.key("c", Mods(primary = true)))
        assertEquals(Effect.Copy, e.click(Pt(bar.frame.right - 10, bar.frame.centerY)))
    }

    @Test fun theHostKeepsItsKeysWhileTheStripIsHidden() = editor().use { e ->
        e.choose()
        e.key("h")
        assertNull(e.strip)
        e.key("right")
        bar.keys.clear()
        assertEquals(Effect.Copy, e.key("c", Mods(primary = true)))
        assertEquals(listOf("c"), bar.keys)
        // A field needs the strip behind it, where the selection is now.
        val request = assertIs<Effect.Input>(e.key("n"))
        assertEquals(request.at, assertNotNull(e.strip).topLeft)
        assertEquals(Effect.None, e.finishInput(null))
    }

    @Test fun aLineThatIsNotFinishedIsInTheConfirmedPicture() = editor().use { e ->
        e.choose()
        for (confirm in listOf<() -> Effect>(
            { e.click(Pt(bar.frame.right - 10, bar.frame.centerY)) },
            { e.key("c", Mods(primary = true)) },
        )) {
            val before = e.marks.size
            e.key("l")
            assertEquals(Action.LINE, e.tool)
            e.click(Pt(100.0, 100.0)); e.click(Pt(180.0, 150.0))
            assertEquals(2, e.chain.size)
            assertNotNull(e.strip)
            assertEquals(Effect.Copy, confirm())
            assertTrue(e.chain.isEmpty())
            assertEquals(before + 1, e.marks.size)
            e.key("l")
        }
    }

    @Test fun theConfirmedAreaIsInDesktopUnits() {
        val results = mutableListOf<CaptureResult>()
        val queue = ArrayDeque<() -> Unit>()
        val host = object : OverlayHost {
            override fun begin(run: CaptureRun, synthetic: Boolean) {
                assertTrue(run.quiet)
                run.ready(640.0, 400.0, Pt(-1280.0, 100.0), 2.0) { pattern(1280, 800) }
                run.event { it.down(Pt(20.0, 35.0)) }
                run.event { it.up(Pt(120.0, 95.0)) }
                run.event { it.key("enter") }
            }
            override fun end() { bar.ended = true }
            override fun invalidate() {}
            override fun input(request: Effect.Input) {}
            override fun visible(value: Boolean) {}
        }
        CaptureRun("确认", null, null, host, { results += it }, queue::addLast, bar).start()
        while (queue.isNotEmpty()) queue.removeFirst()()
        val done = assertIs<CaptureResult.Confirmed>(results.single())
        assertSame(done.image, bar.lent)
        done.image.use { assertEquals(200, it.width) }
        assertEquals(Rect(-1240.0, 170.0, 200.0, 120.0), done.area)
    }
}
