// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data

import android.content.Context
import androidx.core.util.AtomicFile
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.ConversationMessage
import io.bk.nekodive.model.TokenUsage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class ConversationRecord(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val isArchived: Boolean = false,
    val messages: List<ConversationMessage> = emptyList(),
    val lastSession: TaskSessionLog? = null,
    val sessions: List<TaskSessionLog> = emptyList(),
    val lastInputTokens: Int = 0,
    val lastCachedTokens: Int = 0,
    val lastOutputTokens: Int = 0,
    val lastContextLimit: Int = 128_000,
    val contextSummary: String? = null,
    val compactedUpToIndex: Int = 0,
    val compactedCount: Int = 0,
) {
    fun restoredUsage(): TokenUsage = TokenUsage(
        inputTokens = lastInputTokens,
        cachedTokens = lastCachedTokens,
        outputTokens = lastOutputTokens,
        contextLimit = lastContextLimit.coerceAtLeast(1),
    )

    fun resolvedSessions(): List<TaskSessionLog> =
        sessions.ifEmpty { listOfNotNull(lastSession) }
}

@Serializable
private data class PersistedConversationsPayload(
    val conversations: List<ConversationRecord> = emptyList(),
)

class ConversationRepository(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val ioLock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _conversations = MutableStateFlow<List<ConversationRecord>>(emptyList())
    val conversations: StateFlow<List<ConversationRecord>> = _conversations.asStateFlow()

    init {
        scope.launch {
            val loaded = readFromDisk()
            synchronized(lock) {
                if (_conversations.value.isEmpty()) {
                    _conversations.value = loaded.conversations
                        .sortedByDescending(ConversationRecord::updatedAt)
                        .take(MAX_CONVERSATIONS)
                }
            }
        }
    }

    fun get(id: String): ConversationRecord? =
        _conversations.value.firstOrNull { it.id == id }

    fun create(
        title: String,
        messages: List<ConversationMessage> = emptyList(),
        lastSession: TaskSessionLog? = null,
        sessions: List<TaskSessionLog> = listOfNotNull(lastSession),
        contextSummary: String? = null,
        compactedUpToIndex: Int = 0,
        compactedCount: Int = 0,
    ): ConversationRecord {
        val now = System.currentTimeMillis()
        val boundedSessions = sessions.takeLast(MAX_SESSIONS_PER_CONVERSATION)
        val record = ConversationRecord(
            id = UUID.randomUUID().toString(),
            title = normalizeTitle(title),
            createdAt = now,
            updatedAt = now,
            messages = messages,
            lastSession = boundedSessions.lastOrNull() ?: lastSession,
            sessions = boundedSessions,
            contextSummary = contextSummary,
            compactedUpToIndex = compactedUpToIndex.coerceIn(0, messages.size),
            compactedCount = compactedCount.coerceAtLeast(0),
        )
        synchronized(lock) {
            _conversations.value = (listOf(record) + _conversations.value)
                .sortedByDescending(ConversationRecord::updatedAt)
                .take(MAX_CONVERSATIONS)
        }
        schedulePersist()
        return record
    }

    fun updateSnapshot(
        id: String,
        messages: List<ConversationMessage>,
        lastSession: TaskSessionLog?,
        lastUsage: TokenUsage? = null,
        sessions: List<TaskSessionLog>? = null,
        contextSummary: String? = null,
        compactedUpToIndex: Int? = null,
        compactedCount: Int? = null,
        updateCompaction: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        var changed = false
        synchronized(lock) {
            val updated = _conversations.value.map { record ->
                if (record.id == id) {
                    changed = true
                    val nextSessions = when {
                        sessions != null -> sessions.takeLast(MAX_SESSIONS_PER_CONVERSATION)
                        lastSession != null -> {
                            val existing = record.resolvedSessions().filterNot { it.id == lastSession.id }
                            (existing + lastSession).takeLast(MAX_SESSIONS_PER_CONVERSATION)
                        }
                        else -> record.sessions
                    }
                    val nextSummary = if (updateCompaction) contextSummary else record.contextSummary
                    val nextCompactedIndex = if (updateCompaction) {
                        (compactedUpToIndex ?: 0).coerceIn(0, messages.size)
                    } else {
                        record.compactedUpToIndex.coerceIn(0, messages.size)
                    }
                    val nextCompactedCount = if (updateCompaction) {
                        (compactedCount ?: 0).coerceAtLeast(0)
                    } else {
                        record.compactedCount
                    }
                    record.copy(
                        updatedAt = now,
                        messages = messages,
                        lastSession = lastSession ?: nextSessions.lastOrNull() ?: record.lastSession,
                        sessions = nextSessions,
                        lastInputTokens = lastUsage?.takeIf { it.totalTokens > 0 }?.inputTokens ?: record.lastInputTokens,
                        lastCachedTokens = lastUsage?.takeIf { it.totalTokens > 0 }?.cachedTokens ?: record.lastCachedTokens,
                        lastOutputTokens = lastUsage?.takeIf { it.totalTokens > 0 }?.outputTokens ?: record.lastOutputTokens,
                        lastContextLimit = lastUsage?.takeIf { it.contextLimit > 0 }?.contextLimit ?: record.lastContextLimit,
                        contextSummary = nextSummary,
                        compactedUpToIndex = nextCompactedIndex,
                        compactedCount = nextCompactedCount,
                    )
                } else {
                    record
                }
            }
            if (changed) {
                _conversations.value = updated.sortedByDescending(ConversationRecord::updatedAt)
            }
        }
        if (changed) schedulePersist()
    }

    fun rename(id: String, newTitle: String) {
        val cleaned = normalizeTitle(newTitle)
        if (cleaned.isEmpty()) return
        var changed = false
        synchronized(lock) {
            _conversations.value = _conversations.value.map { record ->
                if (record.id == id) {
                    changed = true
                    record.copy(title = cleaned)
                } else {
                    record
                }
            }
        }
        if (changed) schedulePersist()
    }

    fun setArchived(id: String, archived: Boolean) {
        var changed = false
        synchronized(lock) {
            _conversations.value = _conversations.value.map { record ->
                if (record.id == id && record.isArchived != archived) {
                    changed = true
                    record.copy(isArchived = archived)
                } else {
                    record
                }
            }
        }
        if (changed) schedulePersist()
    }

    fun delete(id: String) {
        var changed = false
        synchronized(lock) {
            val filtered = _conversations.value.filterNot { it.id == id }
            if (filtered.size != _conversations.value.size) {
                changed = true
                _conversations.value = filtered
            }
        }
        if (changed) schedulePersist()
    }

    private fun normalizeTitle(raw: String): String {
        val singleLine = raw.replace('\n', ' ').replace('\r', ' ').trim()
        return if (singleLine.length > MAX_TITLE_LENGTH) {
            singleLine.take(MAX_TITLE_LENGTH).trimEnd() + "…"
        } else {
            singleLine.ifEmpty { AppLocaleManager.string(appContext, R.string.conversation_default_title) }
        }
    }

    private fun schedulePersist() {
        val snapshot = synchronized(lock) {
            PersistedConversationsPayload(conversations = _conversations.value)
        }
        scope.launch {
            writeToDisk(snapshot)
        }
    }

    private fun readFromDisk(): PersistedConversationsPayload {
        if (!file.exists()) return PersistedConversationsPayload()
        return runCatching {
            val raw = AtomicFile(file).readFully()
            json.decodeFromString<PersistedConversationsPayload>(String(raw, Charsets.UTF_8))
        }.getOrElse { PersistedConversationsPayload() }
    }

    private fun writeToDisk(payload: PersistedConversationsPayload) {
        val encoded = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        synchronized(ioLock) {
            val atomicFile = AtomicFile(file)
            val out = atomicFile.startWrite()
            try {
                out.write(encoded)
                out.flush()
                atomicFile.finishWrite(out)
            } catch (_: Throwable) {
                atomicFile.failWrite(out)
            }
        }
    }

    private companion object {
        const val FILE_NAME = "conversations.json"
        const val MAX_CONVERSATIONS = 200
        const val MAX_SESSIONS_PER_CONVERSATION = 20
        const val MAX_TITLE_LENGTH = 36
    }
}
