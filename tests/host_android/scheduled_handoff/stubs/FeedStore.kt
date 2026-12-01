// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.feed

import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory only: not a test of FeedStore files, capacity, reload or ordering. */
data class FeedPost(val day: String, val title: String, val body: String)
object FeedStore {
    data class Draft(val title: String, val type: String, val emoji: String, val body: String, val source: List<String>)
    data class AppendResult(val written: List<FeedPost>, val droppedByLimit: Int)
    val posts = MutableStateFlow<List<FeedPost>>(emptyList())
    fun reset() { posts.value = emptyList() }
    fun append(drafts: List<Draft>): AppendResult {
        val written = drafts.map { FeedPost(LocalDate.now().toString(), it.title, it.body) }
        posts.value += written
        return AppendResult(written, 0)
    }
}
