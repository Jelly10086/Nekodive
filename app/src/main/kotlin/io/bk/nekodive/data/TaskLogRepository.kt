// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data

import android.content.Context
import android.os.Process
import androidx.core.util.AtomicFile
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
enum class TaskSessionStatus {
    Running,
    WaitingTakeover,
    WaitingConfirmation,
    Completed,
    Failed,
    Cancelled,
}

@Serializable
data class TaskStepLog(
    val stepIndex: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val actionType: String,
    val summary: String,
    val tier: String? = null,
    val success: Boolean = true,
    val detail: String? = null,
)

@Serializable
data class TaskSessionLog(
    val id: String,
    val prompt: String,
    val modelLabel: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val status: TaskSessionStatus = TaskSessionStatus.Running,
    val steps: List<TaskStepLog> = emptyList(),
    val finalReply: String? = null,
)

@Serializable
enum class LogLevel {
    Debug,
    Info,
    Warn,
    Error,
}

@Serializable
data class RuntimeLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val level: LogLevel,
    val tag: String,
    val message: String,
    val uidPid: String = "",
)

@Serializable
private data class PersistedLogsPayload(
    val sessions: List<TaskSessionLog> = emptyList(),
    val runtimeLogs: List<RuntimeLogEntry> = emptyList(),
)

class TaskLogRepository(context: Context) {
    private val file = File(context.applicationContext.filesDir, LOG_FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _sessions = MutableStateFlow<List<TaskSessionLog>>(emptyList())
    val sessions: StateFlow<List<TaskSessionLog>> = _sessions.asStateFlow()

    private val _runtimeLogs = MutableStateFlow<List<RuntimeLogEntry>>(emptyList())
    val runtimeLogs: StateFlow<List<RuntimeLogEntry>> = _runtimeLogs.asStateFlow()

    init {
        scope.launch {
            val loaded = readFromDisk()
            synchronized(lock) {
                if (_sessions.value.isEmpty()) {
                    _sessions.value = loaded.sessions.take(MAX_SESSIONS)
                }
                if (_runtimeLogs.value.isEmpty()) {
                    _runtimeLogs.value = loaded.runtimeLogs.takeLast(MAX_RUNTIME_LOGS)
                }
            }
        }
    }

    fun startSession(prompt: String, modelLabel: String): TaskSessionLog {
        val session = TaskSessionLog(
            id = UUID.randomUUID().toString(),
            prompt = prompt,
            modelLabel = modelLabel,
            startedAt = System.currentTimeMillis(),
            status = TaskSessionStatus.Running,
        )
        synchronized(lock) {
            _sessions.value = (listOf(session) + _sessions.value).take(MAX_SESSIONS)
        }
        schedulePersist()
        return session
    }

    fun appendStep(sessionId: String, step: TaskStepLog) {
        synchronized(lock) {
            _sessions.value = _sessions.value.map { session ->
                if (session.id == sessionId) {
                    session.copy(steps = session.steps + step)
                } else {
                    session
                }
            }
        }
        schedulePersist()
    }

    fun updateSessionStatus(
        sessionId: String,
        status: TaskSessionStatus,
        finalReply: String? = null,
        finishedAt: Long? = null,
    ) {
        synchronized(lock) {
            _sessions.value = _sessions.value.map { session ->
                if (session.id == sessionId) {
                    session.copy(
                        status = status,
                        finalReply = finalReply ?: session.finalReply,
                        finishedAt = finishedAt ?: session.finishedAt,
                    )
                } else {
                    session
                }
            }
        }
        schedulePersist()
    }

    fun getSession(sessionId: String): TaskSessionLog? =
        _sessions.value.firstOrNull { it.id == sessionId }

    fun log(level: LogLevel, tag: String, message: String) {
        val processIds = "${Process.myUid()}:${Process.myPid()}:${Process.myTid()}"
        val entry = RuntimeLogEntry(
            timestamp = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = message,
            uidPid = processIds,
        )
        synchronized(lock) {
            _runtimeLogs.value = (_runtimeLogs.value + entry).takeLast(MAX_RUNTIME_LOGS)
        }
        schedulePersist()
    }

    fun clearSessions() {
        synchronized(lock) {
            _sessions.value = emptyList()
        }
        schedulePersist()
    }

    fun clearRuntimeLogs() {
        synchronized(lock) {
            _runtimeLogs.value = emptyList()
        }
        schedulePersist()
    }

    private fun schedulePersist() {
        val snapshot = synchronized(lock) {
            PersistedLogsPayload(
                sessions = _sessions.value,
                runtimeLogs = _runtimeLogs.value,
            )
        }
        scope.launch {
            writeToDisk(snapshot)
        }
    }

    private fun readFromDisk(): PersistedLogsPayload {
        if (!file.exists()) return PersistedLogsPayload()
        return runCatching {
            val raw = AtomicFile(file).readFully()
            json.decodeFromString<PersistedLogsPayload>(String(raw, Charsets.UTF_8))
        }.getOrElse { PersistedLogsPayload() }
    }

    private fun writeToDisk(payload: PersistedLogsPayload) {
        synchronized(lock) {
            val encoded = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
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
        const val LOG_FILE_NAME = "task_logs.json"
        const val MAX_SESSIONS = 100
        const val MAX_RUNTIME_LOGS = 500
    }
}
