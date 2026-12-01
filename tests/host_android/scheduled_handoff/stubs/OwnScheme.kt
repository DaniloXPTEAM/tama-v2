// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.deeplink

import android.content.Context
import android.content.Intent
import android.net.Uri

@Suppress("UNUSED_PARAMETER")
object OwnScheme {
    fun intent(context: Context, uri: Uri, flags: Int) = Intent(context, javaClass).apply { data = uri }
}
