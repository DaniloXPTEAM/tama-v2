// SPDX-License-Identifier: GPL-3.0-or-later
package android.os

object Build {
    object VERSION { const val SDK_INT = 35 }
    object VERSION_CODES { const val O = 26 }
}

object SystemClock {
    fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000L
}
