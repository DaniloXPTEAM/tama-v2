// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.data.repository

import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.Model
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ModelGroup
import com.openminis.app.data.model.ProviderInstance
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

class FakeDao {
    val messages = ConcurrentHashMap<String, List<MessageEntity>>()
    val sources = ConcurrentHashMap<String, String>()
    fun updateSource(id: String, source: String) { sources[id] = source }
    fun loadMessages(id: String): List<MessageEntity> = messages[id].orEmpty()

    fun message(session: String, role: String, text: String): MessageEntity {
        val part = JSONObject().put("type", "text").put("value", text)
        return append(session, role, JSONArray().put(part).toString())
    }

    fun append(session: String, role: String, partsJson: String): MessageEntity {
        val previous = loadMessages(session)
        return MessageEntity(
            UUID.randomUUID().toString(), session, role, partsJson,
            createdAt = 1L, sortOrder = previous.size,
        ).also { messages[session] = previous + it }
    }
}

class ChatRepository {
    val sessions = ConcurrentHashMap<String, ChatSessionEntity>()
    val dao = FakeDao()
    val bindings = ConcurrentHashMap<String, String>()
    var beforeLookup: suspend () -> Unit = {}
    var beforeAppend: suspend () -> Unit = {}

    suspend fun appendMessage(id: String, role: String, partsJson: String): MessageEntity {
        beforeAppend()
        return dao.append(id, role, partsJson)
    }

    suspend fun getSession(id: String): ChatSessionEntity? {
        beforeLookup()
        return sessions[id]
    }

    fun createSession(modelId: String, title: String?, memoryEnabled: Boolean = false): ChatSessionEntity =
        ChatSessionEntity(id = UUID.randomUUID().toString(), title = title, modelId = modelId,
            memoryEnabled = if (memoryEnabled) 1 else 0).also { sessions[it.id] = it }

    fun updateSessionBinding(session: String, binding: String, model: String) {
        bindings[session] = binding
        sessions.computeIfPresent(session) { _, before -> before.copy(modelId = model) }
    }
}

class ProviderRepository {
    private val model = ModelEntry("fixture-entry", "fixture-provider", Model("fixture-model"))
    data class Config(
        val modelEntries: List<ModelEntry>,
        val modelGroups: List<ModelGroup> = emptyList(),
        val instances: List<ProviderInstance> = emptyList(),
        val defaultPrimaryGroupId: String? = null,
    )
    val config = MutableStateFlow(Config(listOf(model)))
    val defaultPrimaryGroupId get() = config.value.defaultPrimaryGroupId
    fun allVisibleEntries() = config.value.modelEntries
    fun group(id: String) = config.value.modelGroups.firstOrNull { it.id == id }
    fun availableMemberEntries(group: ModelGroup) = config.value.modelEntries.filter { it.id in group.memberEntryIds }
}
