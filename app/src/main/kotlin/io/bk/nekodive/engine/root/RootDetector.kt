// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

object RootDetector {

    suspend fun isRootAvailable(timeoutMs: Long = 3_000L): Boolean = withContext(Dispatchers.IO) {
        val (exitCode, output) = runSuCommand("id", timeoutMs)
        exitCode == 0 && output.contains("uid=0")
    }

    suspend fun runSuCommand(
        command: String,
        timeoutMs: Long = 10_000L,
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val process = try {
            ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
        } catch (t: Throwable) {
            return@withContext -1 to (t.message ?: "su not found")
        }

        val out = ByteArrayOutputStream(1024)
        val reader = Thread {
            try {
                process.inputStream.use { input ->
                    val buf = ByteArray(2048)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (out.size() < 64 * 1024) {
                            out.write(buf, 0, n)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Stream closed on timeout or exit.
            }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(250L)
                return@withContext -1 to "timeout"
            }
            reader.join(500L)
            process.exitValue() to out.toString(Charsets.UTF_8.name()).trim()
        } catch (t: Throwable) {
            process.destroyForcibly()
            -1 to (t.message ?: "su exec failed")
        }
    }
}
