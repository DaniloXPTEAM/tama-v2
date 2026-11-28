// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.net.Uri

internal object RoutineAlarmIdentity {
    fun requestCode(taskId: String): Int = taskId.hashCode() and Int.MAX_VALUE

    // An opaque URI keeps even a legacy ID with reserved characters intact.
    // Data participates in Intent.filterEquals; task/time extras do not.
    fun testData(taskId: String): Uri = Uri.fromParts("tama-scheduled", taskId, null)
}
