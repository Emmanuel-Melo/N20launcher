package com.tvbox.launcher

import android.content.Context
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoWSD
import fi.iki.elonen.NanoWSD.WebSocket
import fi.iki.elonen.NanoWSD.WebSocketFrame
import fi.iki.elonen.NanoWSD.WebSocketFrame.CloseCode
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Servidor HTTP + WebSocket na mesma porta:
 *  - GET /            → painel de controle (assets/web/index.html)
 *  - GET /api/status  → JSON de estado
 *  - WS  /ws          → frames JPEG (binário) do servidor e comandos JSON (texto) do cliente
 */
class MirrorWebServer(
    private val context: Context,
    port: Int,
    private val listener: Listener
) : NanoWSD(port) {

    interface Listener {
        fun onClientOpen(client: Client)
        fun onClientClose(client: Client)
        fun onClientText(client: Client, text: String)
        fun statusJson(): String
    }

    private val clients = CopyOnWriteArraySet<Client>()

    val clientCount: Int get() = clients.size

    fun hasClients(): Boolean = clients.isNotEmpty()

    fun broadcast(bytes: ByteArray) {
        for (client in clients) client.safeSend(bytes)
    }

    fun broadcast(text: String) {
        for (client in clients) client.safeSend(text)
    }

    override fun openWebSocket(handshake: IHTTPSession): WebSocket = Client(handshake)

    override fun serveHttp(session: IHTTPSession): Response {
        return when (session.uri) {
            "/", "/index.html" -> asset("web/index.html", "text/html; charset=utf-8")
            "/api/status" -> NanoHTTPD.newFixedLengthResponse(
                Response.Status.OK, "application/json; charset=utf-8", listener.statusJson()
            ).apply { addHeader("Cache-Control", "no-store") }
            "/favicon.ico" -> NanoHTTPD.newFixedLengthResponse(
                Response.Status.NO_CONTENT, "image/x-icon", ""
            )
            else -> NanoHTTPD.newFixedLengthResponse(
                Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "404 – não encontrado"
            )
        }
    }

    private fun asset(path: String, mime: String): Response = try {
        val bytes = context.assets.open(path).use { it.readBytes() }
        NanoHTTPD.newFixedLengthResponse(
            Response.Status.OK, mime, ByteArrayInputStream(bytes), bytes.size.toLong()
        ).apply { addHeader("Cache-Control", "no-cache") }
    } catch (e: IOException) {
        NanoHTTPD.newFixedLengthResponse(
            Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, "Erro: ${e.message}"
        )
    }

    inner class Client(handshake: IHTTPSession) : WebSocket(handshake) {

        override fun onOpen() {
            clients.add(this)
            listener.onClientOpen(this)
        }

        override fun onClose(code: CloseCode?, reason: String?, initiatedByRemote: Boolean) {
            if (clients.remove(this)) listener.onClientClose(this)
        }

        override fun onMessage(message: WebSocketFrame) {
            val text = message.textPayload ?: return
            if (text == "ping") {
                safeSend("pong")
                return
            }
            listener.onClientText(this, text)
        }

        override fun onPong(pong: WebSocketFrame?) {}

        override fun onException(exception: IOException?) {
            if (clients.remove(this)) listener.onClientClose(this)
        }

        fun safeSend(text: String): Boolean = try {
            synchronized(this) { send(text) }
            true
        } catch (e: Exception) {
            drop()
            false
        }

        fun safeSend(bytes: ByteArray): Boolean = try {
            synchronized(this) { send(bytes) }
            true
        } catch (e: Exception) {
            drop()
            false
        }

        private fun drop() {
            if (clients.remove(this)) {
                listener.onClientClose(this)
                try {
                    close(CloseCode.GoingAway, "erro de envio", false)
                } catch (_: Exception) {
                }
            }
        }
    }
}
