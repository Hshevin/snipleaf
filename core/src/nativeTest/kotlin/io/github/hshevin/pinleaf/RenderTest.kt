@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*
import kotlinx.cinterop.toKString
import platform.posix.getenv
import kotlin.math.*
import kotlin.test.*

/** Controlled test card. All content is generated locally, with no capture API calls. */
private fun card(w: Int, h: Int, scale: Double) = offscreen(w, h, scale) { c ->
    val width = w / scale
    val height = h / scale
    fun mix(a: Rgba, b: Rgba, t: Double) = Rgba(
        (a.r + (b.r - a.r) * t).roundToInt(), (a.g + (b.g - a.g) * t).roundToInt(), (a.b + (b.b - a.b) * t).roundToInt())
    for (i in 0 until h) c.fill(Rect(0.0, i / scale, width, 1.05 / scale),
        mix(Rgba(255, 229, 179), Rgba(255, 132, 109), i.toDouble() / h))
    val sun = Pt(.62 * width, .38 * height)
    c.circle(sun, height * .162, Rgba(255, 246, 210))
    for (i in 0..3) {
        val color = listOf(Rgba(213, 123, 100), Rgba(150, 91, 94), Rgba(65, 71, 88), Rgba(29, 48, 63))[i]
        c.fill(VectorPath {
            moveTo(Pt(0.0, height))
            for (x in 0..240) {
                val t = x / 240.0
                val wave = .05 * cos(t * 12 + i * 2.7) + .07 * cos(t * 5 + i) + .012 * sin(t * 79) + .006 * sin(t * 193.1)
                lineTo(Pt(t * width, (.48 + i * .109 + wave) * height))
            }
            lineTo(Pt(width, height))
            close()
        }, color)
    }
    val tree = Rgba(21, 39, 51)
    for (i in 0..75) {
        val x = (i / 75.0) * width
        val top = height * (.82 - .19 * cos(i * .08 + .7) + sin(i * 7.5) * .05)
        val spread = width * (.015 + .008 * cos(i * 53.0))
        for (j in 0..6) {
            val y = top + j * height * .041
            c.fill(VectorPath {
                moveTo(Pt(x, y))
                lineTo(Pt(x - spread * (1 + j * .14), y + height * .09))
                lineTo(Pt(x + spread * (1 + j * .14), y + height * .09))
                close()
            }, tree)
        }
    }
    val bright = Rgba(252, 247, 227)
    c.fixed("RIDGELINE    /    03", Rect(width * .07, height * .082, width * .8, 30.0), 13.0, ink, false)
    c.text("夕照", Rect(width * .07, height * .15, width * .8, 62.0), 45.0, ink, true, false)
    c.text("Mountain light", Rect(width * .07, height * .255, width * .8, 28.0), 17.0, ink, false, false)
    c.fixed("35° 26′ N    138° 47′ E", Rect(width * .07, height * .86, width * .7, 42.0), 14.0, bright, false)
}

class RenderTest {
    @Test fun roundTripPng() {
        val dir = getenv("PINLEAF_CHECKS")?.toKString() ?: return
        val path = "$dir/截图 测试.png"
        Editor(pattern(600, 480), 300.0, 240.0).use { e ->
            e.drag(Pt(16.0, 23.0), Pt(280.0, 210.0))
            e.key("a")
            e.drag(Pt(44.0, 70.0), Pt(110.0, 125.0))
            e.result().use { expected ->
                assertTrue(expected.writePng(path))
                assertNotNull(RasterImage.load(path)).use { restored ->
                    assertEquals(528, restored.width)
                    assertEquals(374, restored.height)
                    assertContentEquals(expected.copyRgba(), restored.copyRgba())
                }
            }
        }
    }

    @Test fun review() {
        val dir = getenv("PINLEAF_CHECKS")?.toKString() ?: return
        fun frame(w: Int, h: Int, scale: Double, name: String, body: Editor.() -> Unit) {
            val image = card((w * scale).toInt(), (h * scale).toInt(), scale)
            Editor(image, w.toDouble(), h.toDouble()).use { e ->
                e.body()
                offscreen(image.width, image.height, scale, e::paint).use { assertTrue(it.writePng("$dir/$name.png")) }
            }
        }
        frame(1080, 700, 1.0, "start") { move(Pt(565.0, 208.0)) }
        frame(1080, 700, 1.0, "drag") { down(Pt(184.0, 99.0)); move(Pt(798.0, 486.0)) }
        for (s in listOf(1.0, 1.25, 2.0)) frame(1080, 700, s, "edit-$s") {
            drag(Pt(263.0, 105.0), Pt(865.0, 509.0))
            key("a")
            key("]")
            drag(Pt(381.0, 350.0), Pt(564.0, 284.0))
            key("t")
            key("6")
            down(Pt(342.0, 355.0))
            commitText("日落时分")
            key("a")
            key("1")
            leave()
            result().use { assertTrue(it.writePng("$dir/result-$s.png")) }
        }
        frame(900, 560, 1.0, "transform") {
            drag(Pt(125.0, 90.0), Pt(775.0, 410.0))
            key("l")
            key("]")
            for (p in listOf(Pt(248.0, 327.0), Pt(345.0, 228.0), Pt(465.0, 233.0), Pt(542.0, 201.0))) drag(p, p)
            key("tab")
            key("secondary")
            key("t")
            key("6")
            down(Pt(325.0, 160.0))
            commitText("夕阳 · 17:05")
            val f = editFrame!!
            drag(view.point(f.turn!!), f.box.center + Pt(-15.0, -60.0))
            leave()
            result().use { assertTrue(it.writePng("$dir/transformed-result.png")) }
        }
        frame(650, 400, 1.0, "precision") {
            move(Pt(215.0, 203.0))
            key("w")
            key("shift")
        }
        frame(850, 550, 1.0, "palette") {
            drag(Pt(64.0, 65.0), Pt(739.0, 340.0))
            key("r")
            drag(Pt(411.0, 85.0), Pt(641.0, 305.0))
            key("i")
            move(toolbar!!.box(Action.PIN).center)
        }
        frame(360, 350, 1.0, "small") {
            drag(Pt(1.0, 314.0), Pt(16.0, 348.0))
            key("i")
            leave()
        }
        frame(640, 400, 2.0, "corner") {
            drag(Pt(638.0, 398.0), Pt(639.0, 399.0))
        }
        frame(910, 520, 1.0, "full") {
            key("a", Mods(primary = true))
            key("m")
            drag(Pt(38.0, 100.0), Pt(254.0, 163.0))
            leave()
        }
        card(1280, 800, 1.0).use { assertTrue(it.writePng("$dir/card.png")) }
    }

    @Test fun icons() {
        val dir = getenv("PINLEAF_ICONS")?.toKString() ?: return
        for (n in listOf(16, 18, 20, 24, 32, 36, 40, 48, 64, 128, 256, 512, 1024)) {
            for (type in listOf("icon", "mac", "template")) {
                if (type == "template" && n > 64) continue
                offscreen(n, n) { it.brand(n.toDouble(), type == "mac", type == "template") }
                    .use { assertTrue(it.writePng("$dir/$type-$n.png")) }
            }
        }
    }
}
