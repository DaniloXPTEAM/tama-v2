// SPDX-License-Identifier: GPL-3.0-or-later
package android.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.Channel

/** Records calls only. This cannot fire an alarm, invoke a receiver, or post a notification. */
@Suppress("UNUSED_PARAMETER")
class AlarmManager {
    data class Armed(val triggerAt: Long, val operation: PendingIntent, val exact: Boolean) {
        val intent: Intent get() = operation.intent
    }

    private val armed = ConcurrentHashMap<PendingIntent, Armed>()
    val alarms: List<Armed> get() = armed.values.toList()
    var denyExact = false

    fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        if (denyExact) throw SecurityException("fixture exact-alarm denial")
        armed[operation] = Armed(triggerAtMs, operation, exact = true)
    }

    fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        armed[operation] = Armed(triggerAtMs, operation, exact = false)
    }

    fun cancel(operation: PendingIntent) { armed.remove(operation) }

    companion object { const val RTC_WAKEUP = 0 }
}

/** Models only the fields/flags used by the manager. Extras are not part of the key. */
class PendingIntent private constructor(
    val key: Key,
    intent: Intent,
    private val tokens: MutableMap<Key, PendingIntent>,
) {
    data class Key(val requestCode: Int, val component: Class<*>, val action: String?, val data: Uri?, val immutable: Boolean)

    @Volatile var intent: Intent = intent
        private set

    fun cancel() {
        synchronized(tokens) { if (tokens[key] === this) tokens.remove(key) }
    }

    companion object {
        const val FLAG_IMMUTABLE = 0x04000000
        const val FLAG_UPDATE_CURRENT = 0x08000000
        const val FLAG_NO_CREATE = 0x20000000

        fun getActivity(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent =
            PendingIntent(Key(requestCode, intent.component, intent.action, intent.data, true), intent, mutableMapOf())

        fun getBroadcast(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent? {
            val key = Key(requestCode, intent.component, intent.action, intent.data, flags and FLAG_IMMUTABLE != 0)
            val tokens = context.broadcastTokens
            return synchronized(tokens) {
                val existing = tokens[key]
                when {
                    existing != null -> existing.also {
                        if (flags and FLAG_UPDATE_CURRENT != 0) it.intent = intent
                    }
                    flags and FLAG_NO_CREATE != 0 -> null
                    else -> PendingIntent(key, intent, tokens).also { tokens[key] = it }
                }
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
class NotificationChannel(val id: String, name: String, importance: Int) {
    var description: String? = null
}

data class Notification(val preview: CharSequence?, val contentIntent: PendingIntent? = null)

class NotificationManager {
    private val channels = ConcurrentHashMap<String, NotificationChannel>()
    val posted = Channel<Notification>(Channel.UNLIMITED)
    fun getNotificationChannel(id: String): NotificationChannel? = channels[id]
    fun createNotificationChannel(channel: NotificationChannel) { channels[channel.id] = channel }
    val active = ConcurrentHashMap<Pair<String?, Int>, Notification>()
    @Volatile var denyPosting = false
    fun notify(id: Int, notification: Notification) = notify(null, id, notification)
    fun notify(tag: String?, id: Int, notification: Notification) {
        if (denyPosting) throw SecurityException("fixture notification permission denied")
        active[tag to id] = notification
        check(posted.trySend(notification).isSuccess)
    }
    companion object { const val IMPORTANCE_DEFAULT = 3 }
}
