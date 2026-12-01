// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.debug

class RPCException(val code: Int, message: String) : RuntimeException(message)
