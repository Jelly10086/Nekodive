// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.auth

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
 * 仅监听本机回环地址的一次性 OAuth 回调接收器，只接受携带匹配 state 的 `/auth/callback` 请求。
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

    /** 返回授权码；请求与本次登录无关时返回 `null` 继续等待。 */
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
            respond(socket, "400 Bad Request", "授权回调无效，请回到 NekoDive 重试。")
            return null
        }
        url.queryParameter("error")?.let { error ->
            respond(socket, "200 OK", "授权未完成，请回到 NekoDive 重试。")
            throw ProviderAuthException(
                if (error == "access_denied") "oauth_access_denied" else "oauth_authorization_failed",
                if (error == "access_denied") "登录未获授权" else "授权失败，请重试",
            )
        }
        val code = url.queryParameter("code")?.takeIf { it.isNotBlank() && it.length <= 4096 }
        if (code == null) {
            respond(socket, "400 Bad Request", "授权回调缺少授权码。")
            return null
        }
        respond(socket, "200 OK", "授权已返回，请回到 NekoDive 完成登录。")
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
            // 浏览器提前断开时无需回写页面。
        }
    }

    override fun close() {
        try {
            server.close()
        } catch (_: java.io.IOException) {
            // 关闭监听端口失败不影响登录结果。
        }
    }

    private companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        const val CALLBACK_PATH = "/auth/callback"
        const val ACCEPT_TIMEOUT_MS = 500
        const val READ_TIMEOUT_MS = 5_000
    }
}
