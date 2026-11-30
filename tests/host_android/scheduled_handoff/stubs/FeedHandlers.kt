// SPDX-License-Identifier: GPL-3.0-or-later
package android.os

class Looper { companion object { fun getMainLooper() = Looper() } }
@Suppress("UNUSED_PARAMETER")
class Handler(looper: Looper) { fun post(action: Runnable): Boolean = error("The host feed is in the background") }
