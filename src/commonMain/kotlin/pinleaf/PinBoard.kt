package pinleaf

import io.github.hshevin.marki.*

internal interface PinWindows {
    fun open(id: Int, pin: Pin): Boolean
    fun locate(id: Int): Pt?
    fun close(id: Int)
}

/** Hidden pins have no window. Closed pins have no group presence and are never persisted. */
internal class PinBoard(private val windows: PinWindows) : AutoCloseable {
    private data class Entry(val id: Int, val pin: Pin)
    private val pins = linkedMapOf<Int, Pin>()
    private val closed = ArrayDeque<Entry>()
    private var next = 1
    var group = 0
        private set
    var hidden = false
        private set
    var recovery = 1
        set(value) {
            field = value.coerceIn(0, 10)
            trim()
        }
    val count get() = pins.size
    val canRecover get() = closed.isNotEmpty()
    fun hasGroup(n: Int) = pins.values.any { it.group == n } || closed.any { it.pin.group == n }
    operator fun get(id: Int) = pins[id]

    private fun trim() {
        var pixels = closed.sumOf { it.pin.image.width.toLong() * it.pin.image.height }
        while (closed.size > recovery || pixels > 32_000_000) {
            val pin = closed.removeLast().pin
            pixels -= pin.image.width * pin.image.height
            pin.close()
        }
    }

    private fun show(id: Int, pin: Pin): Boolean {
        if (!pin.visible) pin.visible = windows.open(id, pin)
        return pin.visible
    }

    private fun hide(id: Int, pin: Pin) {
        if (!pin.visible) return
        pin.origin = windows.locate(id) ?: pin.origin
        pin.visible = false
        pin.reopening = true
        pin.stopInspecting()
        windows.close(id)
    }

    private fun sync(): Boolean {
        var ok = true
        for ((id, pin) in pins.toList()) {
            if (hidden || group != 0 && pin.group != group) hide(id, pin)
            else if (!show(id, pin)) ok = false
        }
        return ok
    }

    /** Consumes the image even when the native window fails. */
    fun add(image: RasterImage, size: Pt, origin: Pt?, original: String? = null): Boolean {
        val pin = Pin(image, size)
        pin.original = original
        pin.origin = origin
        pin.group = group.coerceAtLeast(1)
        val id = next++
        pins[id] = pin
        if (!show(id, pin)) {
            pins.remove(id)
            pin.close()
            return false
        }
        // While everything else is hidden a new pin should not expose the rest of the desk.
        if (hidden && count == 1) hidden = false
        return true
    }

    fun dismiss(id: Int, permanent: Boolean = false) {
        val pin = pins.remove(id) ?: return
        hide(id, pin)
        if (permanent || recovery == 0) pin.close() else {
            closed.addFirst(Entry(id, pin))
            trim()
        }
        if (pins.isEmpty()) hidden = false
    }

    fun recover(): Boolean {
        val entry = closed.removeFirstOrNull() ?: return false
        val (id, pin) = entry
        pins[id] = pin
        if (!show(id, pin)) {
            pins.remove(id)
            closed.addFirst(entry)
            return false
        }
        if (group != 0 && group != pin.group) {
            group = pin.group
            if (!hidden) sync()
        }
        return true
    }

    fun toggle(): Boolean {
        hidden = !hidden && pins.isNotEmpty()
        return sync()
    }

    fun select(n: Int): Boolean {
        require(n in 0..3)
        group = n
        hidden = false
        return sync()
    }

    fun move(id: Int, n: Int) {
        require(n in 1..3)
        val pin = pins[id] ?: return
        pin.group = n
        if (group != 0 && group != n) hide(id, pin)
    }

    fun destroyGroup(n: Int) {
        require(n in 1..3)
        for (id in pins.filterValues { it.group == n }.keys) dismiss(id, permanent = true)
        for (entry in closed.filter { it.pin.group == n }) {
            closed.remove(entry)
            entry.pin.close()
        }
    }

    fun closeAll() { for (id in pins.keys.toList()) dismiss(id) }
    fun forgetClosed() {
        for (entry in closed) entry.pin.close()
        closed.clear()
    }

    fun entries(): List<Pin> {
        for ((id, pin) in pins) if (pin.visible) pin.origin = windows.locate(id) ?: pin.origin
        return pins.values.toList()
    }

    fun resume(saved: List<Pin>, active: Int, concealed: Boolean, visible: Set<Int>): Boolean {
        require(pins.isEmpty() && active in 0..3)
        group = active
        hidden = concealed && saved.isNotEmpty()
        var ok = true
        for ((i, pin) in saved.withIndex()) {
            val id = next++
            pins[id] = pin
            pin.reopening = true
            if (i in visible && !show(id, pin)) ok = false
        }
        return ok
    }

    override fun close() {
        for (id in pins.keys.toList()) dismiss(id, permanent = true)
        forgetClosed()
    }
}
