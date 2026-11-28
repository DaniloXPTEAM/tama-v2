// SPDX-License-Identifier: GPL-3.0-or-later
package android.net

/** Identity of an opaque URI; no URL handling or Android framework in this fixture. */
data class Uri(val scheme: String, val schemeSpecificPart: String, val fragment: String?) {
    companion object {
        fun fromParts(scheme: String, ssp: String, fragment: String?): Uri = Uri(scheme, ssp, fragment)
        fun parse(value: String): Uri = Uri(value.substringBefore(':'), value.substringAfter(':'), null)
    }
}
