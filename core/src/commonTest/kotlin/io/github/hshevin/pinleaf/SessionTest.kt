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
    override fun input(at: Pt, size: Double) { events += "input" }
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
}
