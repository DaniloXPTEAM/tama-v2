// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.net

internal object DirectModelUseGuard {
    data class Mode(val automatic: Boolean, val revision: Long)
}
