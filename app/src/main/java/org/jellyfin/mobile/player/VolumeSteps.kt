package org.jellyfin.mobile.player

import org.jellyfin.mobile.utils.extensions.scaleInRange

/** Carry sub-step adjustments only while the hardware still matches our last write. */
internal class VolumeSteps {
    private var previousRange: IntRange? = null
    private var previousLevel = -1
    private var requested = 0

    fun resolve(range: IntRange, current: Int, amount: Int, relative: Boolean): Int {
        val width = (range.last - range.first).coerceAtLeast(1)
        val base = when {
            !relative -> 0
            range == previousRange && current == previousLevel -> requested
            else -> ((current - range.first) * 100 + width / 2) / width
        }
        requested = (base + amount).coerceIn(0, 100)
        previousRange = range
        previousLevel = range.scaleInRange(requested)
        return previousLevel
    }
}
