@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import pinleaf.host.*

internal data class Preferences(
    val replay: Int = 0,
    val recovery: Int = 1,
    val cancelOnBlur: Boolean = true,
    val keepPins: Boolean = false,
) {
    init {
        require(replay in listOf(0, 1, 5, 10, 20))
        require(recovery in listOf(0, 1, 5, 10))
    }
}

/** File names are derived only from the app directory and a bounded integer slot.
 * No input, source URL or file path is taken from a saved pin. */
internal class LocalFiles(directory: String) {
    private val root = directory.trimEnd('/', '\\')
    init { require(root.isNotBlank()) }
    private val settings = "$root/desktop-v2"
    private val index = "$root/open-pins-v2"
    private fun file(slot: Int) = "$root/pin-$slot.png"

    private fun read(path: String): String? = memScoped {
        val buf = allocArray<ByteVar>(16384)
        if (pl_read(path, buf, 16384) != 0) buf.toKString() else null
    }

    fun preferences(): Preferences = runCatching {
        val parts = read(settings)?.split(' ') ?: return Preferences()
        require(parts.size == 4)
        Preferences(parts[0].toInt(), parts[1].toInt(), parts[2].toBooleanStrict(), parts[3].toBooleanStrict())
    }.getOrElse { Preferences() }

    fun save(value: Preferences): Boolean = with(value) {
        pl_store(settings, "$replay $recovery $cancelOnBlur $keepPins") != 0
    }

    private fun clear(): Boolean {
        var ok = pl_remove(index) != 0
        for (slot in 0 until SLOTS) {
            if (pl_remove(file(slot)) == 0 || pl_remove(file(slot) + ".new") == 0) ok = false
        }
        return ok
    }

    /** Called once on normal exit, only if the user explicitly enabled pin persistence. */
    fun suspendPins(board: PinBoard): Boolean {
        val pins = board.entries()
        if (!clear() || pins.size > SLOTS ||
            pins.sumOf { it.image.width.toLong() * it.image.height } > MAX_PIXELS) return false
        if (pins.isEmpty()) return true
        val rows = mutableListOf("${board.group} ${board.hidden}")
        var committed = false
        try {
            for ((i, pin) in pins.withIndex()) {
                val stage = file(i) + ".new"
                if (pl_reserve(stage) == 0 || !pin.image.writePng(stage) || pl_commit(stage, file(i)) == 0)
                    return false
                val at = pin.origin
                rows += listOf(pin.group, at?.x ?: "-", at?.y ?: "-", pin.base.x, pin.base.y,
                    pin.zoom, pin.opacity, pin.thumbnail, pin.orientation.turns, pin.orientation.mirrored,
                    pin.visible).joinToString(" ")
            }
            committed = pl_store(index, rows.joinToString("\n")) != 0
            return committed
        } finally {
            if (!committed) clear()
        }
    }

    /** Consume once, including hidden groups. Never keep a second on-disk history during this run. */
    fun resumePins(board: PinBoard): Boolean {
        val rows = read(index)?.split('\n') ?: return clear()
        val pins = mutableListOf<Pin>()
        val visible = mutableSetOf<Int>()
        var pixels = 0L
        val result = runCatching {
            require(rows.size in 2..SLOTS + 1)
            val header = rows.first().split(' ')
            val group = header[0].toInt()
            val hidden = header[1].toBooleanStrict()
            require(group in 0..3)
            for ((i, row) in rows.drop(1).withIndex()) {
                val r = row.split(' ')
                require(r.size == 11)
                val g = r[0].toInt()
                require(g in 1..3)
                val at = if (r[1] == "-") null else Pt(r[1].toDouble(), r[2].toDouble()).also {
                    require(it.x in -1e7..1e7 && it.y in -1e7..1e7)
                }
                val base = Pt(r[3].toDouble(), r[4].toDouble())
                val image = checkNotNull(RasterImage.load(file(i)))
                val pin = try { Pin(image, base) } catch (error: Throwable) { image.close(); throw error }
                pins += pin
                pixels += image.width.toLong() * image.height
                require(pixels <= MAX_PIXELS)
                pin.origin = at
                pin.group = g
                pin.restore(r[5].toDouble(), r[6].toDouble(), r[7].toBooleanStrict(),
                    Orientation(r[8].toInt(), r[9].toBooleanStrict()))
                if (r[10].toBooleanStrict()) visible += i
            }
            board.resume(pins, group, hidden, visible)
        }.getOrElse {
            pins.forEach(Pin::close)
            false
        }
        return clear() && result
    }

    companion object {
        const val SLOTS = 64
        const val MAX_PIXELS = 96_000_000L
    }
}
