// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.feed

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.logging.AppLogger
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskManager
import io.github.nanomuse.deeplink.OwnScheme
import io.github.nanomuse.identity.NanoMuseIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FeedFlow {
    private const val TAG = "Fixture Feed"
    private const val NOTIFICATION_ID = 1
    // @feed-block
    // @feed-parser
    // @feed-recent-state
    fun isFeedSession(context: Context, sessionId: String) = (context as MinisApp).feedSession == sessionId
    fun taskId(context: Context) = (context as MinisApp).feedTaskId
    // @feed-notices
}
