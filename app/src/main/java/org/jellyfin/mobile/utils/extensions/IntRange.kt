@file:Suppress("NOTHING_TO_INLINE")

package org.jellyfin.mobile.utils.extensions

import androidx.annotation.CheckResult
import org.jellyfin.mobile.utils.Constants

@get:CheckResult
val IntRange.width: Int
    get() = endInclusive - start

@CheckResult
fun IntRange.scaleInRange(percent: Int): Int {
    val bounded = percent.coerceIn(0, Constants.PERCENT_MAX)
    return start + (width * bounded + Constants.PERCENT_MAX / 2) / Constants.PERCENT_MAX
}
