package io.github.hshevin.pinleaf

import io.github.hshevin.marki.*

/** Opt-in and memory only. The desktop records completed, flattened crops, never the frozen screen. */
class Replay : AutoCloseable {
    private val images = ArrayDeque<RasterImage>()
    private var pixels = 0
    val size get() = images.size
    var limit = 0
        set(value) {
            field = value.coerceIn(0, 20)
            trim(field, 0)
        }

    private fun trim(count: Int, extra: Int) {
        while (images.isNotEmpty() && (images.size > count || pixels + extra > 32_000_000)) {
            val old = images.removeLast()
            pixels -= old.width * old.height
            old.close()
        }
    }

    /** The caller retains its image. Record only after the destination accepted it. */
    fun remember(image: RasterImage) {
        if (limit == 0) return
        val area = image.width * image.height
        trim(limit - 1, area)
        images.addFirst(duplicate(image))
        pixels += area
    }

    internal fun snapshot(index: Int) = duplicate(images[index])
    private fun duplicate(image: RasterImage) = offscreen(image.width, image.height) {
        it.image(image, image.bounds, sampling = ImageSampling.NEAREST)
    }

    fun clear() = trim(0, 0)
    override fun close() { limit = 0 }
}
