// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.ui.chat.ChatViewModel
import io.github.nanomuse.chat.RoutineWakes
import io.github.nanomuse.feed.FeedStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CompletableDeferred

class MinisApp : Context() {
    val alarms = AlarmManager()
    val notifications = NotificationManager()
    private val preferences = ConcurrentHashMap<String, Prefs>()
    val chatRepository = ChatRepository()
    val providerRepository = ProviderRepository()
    val memoryRepository = Unit
    val skillRepository = Unit
    val mcpRepository = Unit
    private val chats = ConcurrentHashMap<String, ChatViewModel>()
    lateinit var localSession: String
    val chat get() = chatFor(localSession)
    fun chatFor(sessionId: String): ChatViewModel = chats.computeIfAbsent(sessionId) { ChatViewModel(this, it) }
    internal suspend fun disposeChats() = chats.values.forEach { it.dispose() }
    var onAttachChat: (ChatViewModel) -> Unit = {}
    val vmCreated = CompletableDeferred<Unit>()
    var feedTaskId: String? = null
    var feedSession: String? = null
    var goalSession: String? = null
    val verifiedFeedReplies = ConcurrentLinkedQueue<String>()
    val feedNoticeChecks = ConcurrentLinkedQueue<String>()
    init { RoutineWakes.init(this); FeedStore.reset() }
    fun subsystemsReady() = true

    override fun getString(resId: Int) = when (resId) {
        R.string.nm_model_cost_blocked -> BLOCKED_COST
        R.string.scheduled_task_run_now_failed -> TASK_FAILED
        R.string.nm_coding_stopped -> STOPPED
        R.string.nm_feed_session_title -> "Fixture feed"
        R.string.nm_feed_limit_notice -> "%d omitted"
        else -> super.getString(resId)
    }
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        require(mode == MODE_PRIVATE)
        return preferences.computeIfAbsent(name) { Prefs() }
    }
    override fun getSystemService(name: String): Any = when (name) {
        ALARM_SERVICE -> alarms
        NOTIFICATION_SERVICE -> notifications
        else -> error("Unexpected service: $name")
    }
    companion object {
        const val BLOCKED_COST = "fixture blocked: cost policy"
        const val TASK_FAILED = "fixture scheduled run failed"
        const val STOPPED = "fixture stopped"
    }
}

object R {
    object drawable { const val ic_stat_tama = 1 }
    object string {
        const val nm_model_cost_blocked = 2
        const val scheduled_task_run_now_failed = 3
        const val nm_coding_stopped = 4
        const val nm_feed_session_title = 5
        const val nm_feed_limit_notice = 6
    }
}

/** Only a live map. Apply and commit do not imply persistence. */
private class Prefs : SharedPreferences {
    private val values = ConcurrentHashMap<String, Any>()
    override val all: Map<String, *> get() = values.toMap()
    override fun contains(key: String) = values.containsKey(key)
    override fun getString(key: String, defValue: String?) = (values[key] as String?) ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = (values[key] as Boolean?) ?: defValue
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val edits = mutableMapOf<String, Any?>()
        override fun putString(key: String, value: String?) = apply { edits[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { edits[key] = value }
        override fun remove(key: String) = putString(key, null)
        override fun apply() {
            edits.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
        override fun commit() = true.also { apply() }
    }
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
}
