// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.pet

import android.content.Context

data class PetQueuedOrigin(val id: String, val petGeneration: Long?)

@Suppress("UNUSED_PARAMETER")
object PetEvents {
    fun queuedChats(context: Context, rowId: String, origins: List<PetQueuedOrigin>) = Unit
}
