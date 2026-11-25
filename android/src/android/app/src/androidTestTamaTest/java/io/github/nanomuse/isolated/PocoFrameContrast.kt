// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

internal data class PocoFrameContrast(val low: Int, val high: Int) {
    val visible: Boolean get() = high >= 32 && high - low >= 32
}

/** Measure contrast inside the expected screen content, not the amount of bright screen area. */
internal fun pocoFrameContrast(width: Int, height: Int, pixel: (Int, Int) -> Int): PocoFrameContrast {
    require(width >= 8 && height >= 8)
    val columns = minOf(width, 160)
    val rows = minOf(height, 96)
    val histogram = IntArray(256)
    for (row in 0 until rows) for (column in 0 until columns) {
        val p = pixel((2 * column + 1) * width / (2 * columns), (2 * row + 1) * height / (2 * rows))
        val red = (p ushr 16) and 255
        val green = (p ushr 8) and 255
        val blue = p and 255
        histogram[(77 * red + 150 * green + 29 * blue) ushr 8]++
    }
    // Require at least 2% of pixels in each tail; isolated bright or dark pixels do not count.
    val tail = (columns * rows + 49) / 50
    fun quantile(bins: IntProgression): Int {
        var count = 0
        for (bin in bins) {
            count += histogram[bin]
            if (count >= tail) return bin
        }
        error("Empty frame histogram")
    }
    return PocoFrameContrast(quantile(0..255), quantile(255 downTo 0))
}
