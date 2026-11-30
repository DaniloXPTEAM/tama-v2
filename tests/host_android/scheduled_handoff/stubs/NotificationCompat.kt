// SPDX-License-Identifier: GPL-3.0-or-later
package androidx.core.app

import android.app.Notification
import android.app.PendingIntent
import android.content.Context

@Suppress("UNUSED_PARAMETER")
object NotificationCompat {
    const val PRIORITY_DEFAULT = 0
    class BigTextStyle { fun bigText(text: CharSequence) = this }
    class Builder(context: Context, channel: String) {
        private var preview: CharSequence? = null
        fun setSmallIcon(id: Int) = this
        fun setLargeIcon(image: Any?) = this
        fun setContentTitle(text: CharSequence) = this
        fun setContentText(text: CharSequence) = apply { preview = text }
        fun setStyle(style: BigTextStyle) = this
        private var contentIntent: PendingIntent? = null
        fun setContentIntent(intent: PendingIntent) = apply { contentIntent = intent }
        fun setAutoCancel(cancel: Boolean) = this
        fun setPriority(priority: Int) = this
        fun build() = Notification(preview, contentIntent)
    }
}
