// SPDX-License-Identifier: GPL-3.0-or-later
package android.widget

import android.content.Context

class Toast {
    fun show(): Unit = error("The host feed is in the background")
    companion object {
        const val LENGTH_LONG = 1
        @Suppress("UNUSED_PARAMETER") fun makeText(context: Context, text: CharSequence, duration: Int) = Toast()
    }
}
