// SPDX-License-Identifier: GPL-3.0-or-later
package android.content

import android.app.PendingIntent
import android.net.Uri

abstract class Context {
    internal val broadcastTokens = mutableMapOf<PendingIntent.Key, PendingIntent>()

    val applicationContext: Context get() = this

    abstract fun getSystemService(name: String): Any?
    abstract fun getSharedPreferences(name: String, mode: Int): SharedPreferences
    open fun getString(resId: Int): String = error("Unexpected resource: $resId")
    fun getString(resId: Int, vararg args: Any): String = getString(resId).format(*args)

    companion object {
        const val ALARM_SERVICE = "alarm"
        const val NOTIFICATION_SERVICE = "notification"
        const val MODE_PRIVATE = 0
    }
}

@Suppress("UNUSED_PARAMETER")
class Intent(context: Context, val component: Class<*>) {
    var action: String? = null
    var data: Uri? = null
    private val extras = mutableMapOf<String, Any>()
    fun putExtra(key: String, value: String) = apply { extras[key] = value }
    fun putExtra(key: String, value: Long) = apply { extras[key] = value }
    fun getStringExtra(key: String): String? = extras[key] as? String
    fun getLongExtra(key: String, default: Long): Long = extras[key] as? Long ?: default
}

interface SharedPreferences {
    fun getString(key: String, defValue: String?): String?
    fun getBoolean(key: String, defValue: Boolean): Boolean = error("Unexpected boolean preference: $key")
    fun contains(key: String): Boolean = all.containsKey(key)
    val all: Map<String, *> get() = error("This host fixture does not enumerate preferences")
    fun edit(): Editor
    fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener)
    fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener)

    fun interface OnSharedPreferenceChangeListener {
        fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?)
    }

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putBoolean(key: String, value: Boolean): Editor = error("Unexpected boolean preference: $key")
        fun remove(key: String): Editor
        fun apply()
        fun commit(): Boolean
    }
}
