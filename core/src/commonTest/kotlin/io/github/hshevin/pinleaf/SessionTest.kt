package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlin.test.*

private class StubOverlay : OverlayHost {
    val queue = ArrayDeque<() -> Unit>()
    val events = mutableListOf<String>()
    val results = mutableListOf<CaptureResult>()
    var initial: CaptureResult? = null
    var script: (CaptureRun) -> Unit = {}
    var source: RasterImage? = null
    var acquired = 0
    fun start(frozen: RasterImage? = null, tools: DesktopTools? = null): CaptureRun {
        val session = CaptureRun(if (tools == null) "做成卡片" else null, frozen, tools, this, {
            results += it
            events += "callback"
        }, queue::addLast)
        session.start()
        return session
    }
    fun pump() { while (queue.isNotEmpty()) queue.removeFirst().invoke() }
    override fun begin(run: CaptureRun, synthetic: Boolean) {
        events += "begin"
        initial?.let { run.fail(it); return }
        run.ready(640.0, 400.0, Pt(-1280.0, -800.0), 2.0) {
            check(!synthetic)
            acquired++
            pattern(1280, 800).also { source = it }
        }
        script(run)
    }
    override fun end() { events += "end" }
    var redraws = 0
    override fun invalidate() { redraws++ }
    override fun input(at: Pt, size: Double, initial: String) { events += "input" }
    override fun visible(value: Boolean) { events += if (value) "show" else "hide" }
}

class SessionTest {
    private fun select(run: CaptureRun) {
        run.event { it.down(Pt(20.0, 35.0)) }
        run.event { it.up(Pt(590.0, 313.0)) }
    }

    @Test fun earlyCancelConsumesInput() {
        val host = StubOverlay()
        val frozen = pattern(400, 260)
        val session = host.start(frozen)
        session.cancel()
        session.cancel()
        assertTrue(frozen.isClosed)
        assertTrue(host.events.isEmpty())
        host.pump()
        session.cancel()
        assertEquals(listOf("callback"), host.events)
        assertSame(CaptureResult.Cancelled, host.results.single())
    }

    @Test fun confirmationIsIsolatedAndSingleShot() {
        val host = StubOverlay()
        val frozen = pattern(1280, 800)
        val expected = frozen.pixel(40, 70)
        host.script = { run ->
            select(run)
            run.event {
                val bar = it.toolbar!!
                assertEquals("做成卡片", it.confirmLabel)
                assertEquals(0, bar.cells.count { c -> c.button == Button.Command(Action.PIN) || c.button == Button.Command(Action.SAVE) })
                assertEquals(Effect.None, it.key("p"))
                assertEquals(Effect.None, it.key("s"))
                it.key("a")
            }
            run.event { it.down(Pt(220.0, 140.0)) }
            run.event { it.up(Pt(351.0, 237.0)) }
            run.event { it.key("t") }
            run.event { it.down(Pt(250.0, 135.0)) }
            run.event { it.commitText("中文"); it.key("enter") }
            run.event { error("must not receive late input") }
            run.fail(CaptureResult.Failed("late"))
            assertTrue(frozen.isClosed)
            assertTrue(host.results.isEmpty())
        }
        val session = host.start(frozen)
        host.pump()
        session.cancel()
        assertEquals(0, host.acquired)
        assertEquals(listOf("begin", "input", "end", "callback"), host.events)
        val image = assertIs<CaptureResult.Confirmed>(host.results.single()).image
        image.use {
            assertEquals(1140, it.width)
            assertEquals(556, it.height)
            assertEquals(expected, it.pixel(0, 0))
        }
    }

    @Test fun lateCancelDiscardsUndeliveredImage() {
        val host = StubOverlay()
        host.script = {
            select(it)
            it.event { e -> e.key("enter") }
            it.cancel()
        }
        host.start()
        host.pump()
        assertTrue(host.source!!.isClosed)
        assertSame(CaptureResult.Cancelled, host.results.single())
    }

    @Test fun terminalStatesAndEscape() {
        for (error in listOf(CaptureResult.PermissionDenied("no"), CaptureResult.Unavailable("busy"), CaptureResult.Failed("io"), null)) {
            val host = StubOverlay()
            host.initial = error
            host.script = {
                select(it)
                it.event { e -> e.key("escape") }
            }
            val session = host.start()
            host.pump()
            session.cancel()
            assertSame(error ?: CaptureResult.Cancelled, host.results.single())
            assertEquals(listOf("begin", "end", "callback"), host.events)
            assertTrue(host.source?.isClosed != false)
        }
    }

    @Test fun desktopSaveCancelThenPinOnLeftMonitor() {
        val host = StubOverlay()
        val tools = DesktopTools({ false }, { error("unrequested copy") })
        host.script = { run ->
            select(run)
            run.event { it.key("s") }
            assertTrue(run.active)
            run.event { it.key("p") }
        }
        host.start(tools = tools)
        host.pump()
        assertEquals(listOf("begin", "hide", "show", "end", "callback"), host.events)
        assertEquals(Rect(-1240.0, -730.0, 1140.0, 556.0), tools.placement)
        assertIs<CaptureResult.Confirmed>(host.results.single()).image.close()
    }

    @Test fun settledPointerDoesNotRedrawScreen() {
        val host = StubOverlay()
        host.script = { run ->
            select(run)
            val before = host.redraws
            repeat(500) { i -> run.motion(Pt(50.0 + i, 206.0), Mods()) }
            assertEquals(before, host.redraws)
            assertEquals(Cursor.HAND, run.motion(Pt(560.0, 346.0), Mods()))
            assertEquals(before + 1, host.redraws)
            run.motion(Pt(561.0, 346.0), Mods())
            assertEquals(before + 1, host.redraws)
            run.motion(Pt(75.0, 17.0), Mods())
            assertEquals(before + 2, host.redraws)
            run.cancel()
        }
        host.start()
        host.pump()
        assertSame(CaptureResult.Cancelled, host.results.single())
    }

    @Test fun failedCopyKeepsFocusAndImageForRetry() {
        val host = StubOverlay()
        var copies = 0
        var transient: RasterImage? = null
        val tools = DesktopTools({ error("unexpected save") }, { image ->
            assertTrue(transient?.isClosed != false)
            transient = image
            ++copies == 2
        })
        host.script = { run ->
            select(run)
            run.event { it.key("enter") }
            assertTrue(run.active)
            assertTrue(transient!!.isClosed)
            run.event { it.key("c", Mods(primary = true)) }
        }
        host.start(tools = tools)
        host.pump()
        assertEquals(2, copies)
        assertEquals(listOf("begin", "end", "callback"), host.events)
        assertIs<CaptureResult.Confirmed>(host.results.single()).image.use { assertFalse(it.isClosed) }
    }
    @Test fun historyOnlyShowsAcceptedCropsAndKeepsTheLiveEditor() {
        val tools = DesktopTools({ false }, { true })
        val host = StubOverlay()
        val sample = pattern(70, 90)
        val bytes = sample.copyRgba()
        tools.replay.remember(sample)
        assertEquals(0, tools.replay.size)
        tools.replay.limit = 2
        for (w in 20..21) pattern(w, 50).use(tools.replay::remember)
        tools.replay.remember(sample)
        sample.close()
        assertEquals(2, tools.replay.size)
        host.script = { run ->
            select(run)
            run.event { it.key("r"); it.drag(Pt(78.0, 90.0), Pt(180.0, 138.0)); it.key(",") }
            run.event {
                assertContentEquals(bytes, it.result().use { r -> r.copyRgba() })
                it.key("right", Mods(alt = true))
                it.key(",")
            }
            run.event { assertEquals(21, it.extent.width); it.key(".") }
            run.event { assertEquals(69, it.crop!!.width); it.key(".") }
            run.event {
                assertIs<Mark.Box>(it.marks.single())
                assertEquals(Crop(40, 70, 1180, 626), it.crop)
                it.key("s")
            }
            run.cancel()
        }
        host.start(tools = tools)
        host.pump()
        assertSame(CaptureResult.Cancelled, host.results.single())
        assertEquals(2, tools.replay.size)
        tools.replay.limit = 0
        assertEquals(0, tools.replay.size)
    }

    @Test fun explicitColorCopyAndRejectionOfAllDesktopActionsInEmbeddedMode() {
        val host = StubOverlay()
        var copied: String? = null
        val tools = DesktopTools({ error("save") }, { error("image copy") })
        tools.copyColor = { copied = it; true }
        host.script = { run ->
            run.motion(Pt(123.0, 222.0), Mods())
            run.event { it.key("c") }
            run.event { assertTrue(it.copied); Effect.None }
            assertEquals(host.source!!.pixel(246, 444).notation(false), copied)
            run.cancel()
        }
        host.start(tools = tools)
        host.pump()
        val embedded = StubOverlay()
        embedded.script = { run ->
            select(run)
            run.event { e ->
                e.move(Pt(100.0, 90.0))
                e.key("alt")
                for (key in listOf("c", "s", "p", ".", ",")) assertSame(Effect.None, e.key(key))
                assertSame(Effect.None, e.key("s", Mods(shift = true, primary = true)))
                assertSame(Effect.None, e.key("t", Mods(primary = true)))
                assertSame(Effect.None, e.middle(e.selection!!.center))
                e.key("enter")
            }
        }
        embedded.start()
        embedded.pump()
        assertIs<CaptureResult.Confirmed>(embedded.results.single()).image.close()
    }

    @Test fun blurOptionCannotDisableForcedCancelAndQuickSaveCanRetry() {
        val tools = DesktopTools({ error("chooser") }, { error("copy") })
        var attempts = 0
        tools.quickSave = { ++attempts == 2 }
        tools.cancelOnBlur = false
        val host = StubOverlay()
        host.script = { run ->
            select(run)
            run.event { it.down(Pt(311.0, 179.0)) }
            run.motion(Pt(375.0, 339.0), Mods())
            run.blur()
            assertTrue(run.active)
            run.event {
                assertEquals(Crop(40, 70, 1180, 626), it.crop)
                it.key("s", Mods(shift = true))
            }
            assertTrue(run.active)
            run.event { it.key("s", Mods(primary = true, shift = true)) }
        }
        host.start(tools = tools)
        host.pump()
        assertEquals(2, attempts)
        assertIs<CaptureResult.Confirmed>(host.results.single()).image.close()
        for (cancel in listOf(true, false)) {
            tools.cancelOnBlur = cancel
            val other = StubOverlay()
            other.script = { run ->
                run.blur()
                assertEquals(!cancel, run.active)
                run.cancel()
            }
            other.start(tools = tools)
            other.pump()
            assertSame(CaptureResult.Cancelled, other.results.single())
        }
    }
}
