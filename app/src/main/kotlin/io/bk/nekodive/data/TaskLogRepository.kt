// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data

import android.content.Context
import android.os.Process
import androidx.core.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    private val ioLock = Any()
    private val persistScheduleLock = Any()
    private var persistJob: Job? = null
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
                    _sessions.value = loaded.sessions
                        .take(MAX_SESSIONS)
                        .map { session ->
                            if (session.steps.size > MAX_STEPS_PER_SESSION) {
                                session.copy(steps = session.steps.takeLast(MAX_STEPS_PER_SESSION))
                            } else {
                                session
                            }
                        }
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
        schedulePersist(immediate = true)
        return session
    }

    fun appendStep(sessionId: String, step: TaskStepLog) {
        synchronized(lock) {
            _sessions.value = _sessions.value.map { session ->
                if (session.id == sessionId) {
                    val updatedSteps = if (session.steps.size >= MAX_STEPS_PER_SESSION) {
                        session.steps.drop(session.steps.size - MAX_STEPS_PER_SESSION + 1) + step
                    } else {
                        session.steps + step
                    }
                    session.copy(steps = updatedSteps)
                } else {
                    session
                }
            }
        }
        schedulePersist(immediate = false)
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
        schedulePersist(immediate = true)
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
        schedulePersist(immediate = false)
    }

    fun clearSessions() {
        synchronized(lock) {
            _sessions.value = emptyList()
        }
        schedulePersist(immediate = true)
    }

    fun clearRuntimeLogs() {
        synchronized(lock) {
            _runtimeLogs.value = emptyList()
        }
        schedulePersist(immediate = true)
    }

    private fun schedulePersist(immediate: Boolean = false) {
        if (immediate) {
            synchronized(persistScheduleLock) {
                persistJob?.cancel()
                persistJob = null
            }
            scope.launch {
                flushPersist()
            }
            return
        }
        synchronized(persistScheduleLock) {
            if (persistJob?.isActive == true) return
            persistJob = scope.launch {
                delay(PERSIST_DEBOUNCE_MS)
                synchronized(persistScheduleLock) {
                    persistJob = null
                }
                flushPersist()
            }
        }
    }

    private fun flushPersist() {
        // Acquire ioLock before snapshotting so disk writes always serialize in latest-state order
        // without blocking in-memory step/log appends on disk I/O.
        synchronized(ioLock) {
            val snapshot = synchronized(lock) {
                PersistedLogsPayload(
                    sessions = _sessions.value,
                    runtimeLogs = _runtimeLogs.value,
                )
            }
            writeToDiskLocked(snapshot)
        }
    }

    private fun readFromDisk(): PersistedLogsPayload {
        if (!file.exists()) return PersistedLogsPayload()
        return runCatching {
            val raw = AtomicFile(file).readFully()
            json.decodeFromString<PersistedLogsPayload>(String(raw, Charsets.UTF_8))
        }.getOrElse { PersistedLogsPayload() }
    }

    private fun writeToDiskLocked(payload: PersistedLogsPayload) {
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

    private companion object {
        const val LOG_FILE_NAME = "task_logs.json"
        const val MAX_SESSIONS = 100
        const val MAX_STEPS_PER_SESSION = 500
        const val MAX_RUNTIME_LOGS = 500
        const val PERSIST_DEBOUNCE_MS = 500L
    }
}
