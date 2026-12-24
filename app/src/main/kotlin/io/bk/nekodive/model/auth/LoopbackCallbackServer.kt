// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.auth

import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * One-shot loopback OAuth callback receiver that only accepts `/auth/callback` requests matching the expected state.
 */
internal class LoopbackCallbackServer(port: Int) : Closeable {
    private val server = ServerSocket(port, 4, InetAddress.getByName(LOOPBACK_HOST)).apply {
        soTimeout = ACCEPT_TIMEOUT_MS
    }

    val redirectUri: String = "http://$LOOPBACK_HOST:${server.localPort}$CALLBACK_PATH"

    suspend fun awaitCode(expectedState: String): String = withContext(Dispatchers.IO) {
        var code: String? = null
        while (code == null) {
            ensureActive()
            val socket = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            }
            code = socket.use { handle(it, expectedState) }
        }
        checkNotNull(code)
    }

    /** Returns the authorization code, or `null` to keep waiting if the request is unrelated to this login. */
    private fun handle(socket: Socket, expectedState: String): String? {
        socket.soTimeout = READ_TIMEOUT_MS
        val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        val requestLine = reader.readLine() ?: return null
        while (true) {
            val header = reader.readLine() ?: break
            if (header.isEmpty()) break
        }
        val parts = requestLine.split(' ')
        if (parts.size != 3 || parts[0] != "GET" || !parts[1].startsWith("$CALLBACK_PATH?")) {
            respond(socket, "404 Not Found", "Not found")
            return null
        }
        val url = "http://$LOOPBACK_HOST${parts[1]}".toHttpUrlOrNull()
        if (url == null || url.queryParameter("state") != expectedState) {
            respond(
                socket,
                "400 Bad Request",
                AppLocaleManager.stringOrFallback(
                    R.string.rt_oauth_cb_invalid,
                    "Invalid authorization callback. Return to Nekodive and try again.",
                ),
            )
            return null
        }
        url.queryParameter("error")?.let { error ->
            respond(
                socket,
                "200 OK",
                AppLocaleManager.stringOrFallback(
                    R.string.rt_oauth_cb_incomplete,
                    "Authorization was not completed. Return to Nekodive and try again.",
                ),
            )
            throw ProviderAuthException(
                if (error == "access_denied") "oauth_access_denied" else "oauth_authorization_failed",
                if (error == "access_denied") {
                    AppLocaleManager.stringOrFallback(R.string.rt_oauth_cb_denied, "Sign-in was not authorized")
                } else {
                    AppLocaleManager.stringOrFallback(R.string.rt_oauth_cb_failed, "Authorization failed, please try again")
                },
            )
        }
        val code = url.queryParameter("code")?.takeIf { it.isNotBlank() && it.length <= 4096 }
        if (code == null) {
            respond(
                socket,
                "400 Bad Request",
                AppLocaleManager.stringOrFallback(
                    R.string.rt_oauth_cb_missing_code,
                    "Authorization callback is missing the authorization code.",
                ),
            )
            return null
        }
        respond(
            socket,
            "200 OK",
            AppLocaleManager.stringOrFallback(
                R.string.rt_oauth_cb_success,
                "Authorization received. Return to Nekodive to finish signing in.",
            ),
        )
        return code
    }

    private fun respond(socket: Socket, status: String, message: String) {
        val body = ("<!doctype html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width\"></head>" +
            "<body style=\"font-family:sans-serif;padding:24px\"><p>$message</p></body></html>")
            .toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        try {
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.US_ASCII))
                write(body)
                flush()
            }
        } catch (_: java.io.IOException) {
            // Browser disconnected early; no need to write a response page.
        }
    }

    override fun close() {
        try {
            server.close()
        } catch (_: java.io.IOException) {
            // Ignoring socket close failure does not affect login outcome.
        }
    }

    private companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        const val CALLBACK_PATH = "/auth/callback"
        const val ACCEPT_TIMEOUT_MS = 500
        const val READ_TIMEOUT_MS = 5_000
    }
}
