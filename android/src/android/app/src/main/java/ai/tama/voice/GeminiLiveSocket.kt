package ai.tama.voice

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal class GeminiLiveSocket(private val factory: WebSocket.Factory = directClient) : LiveConnector {
    override fun connect(key: String, receive: (LiveWireEvent) -> Unit): LiveSocket {
        if (key.isBlank() || key.any { it <= ' ' || it >= '\u007f' }) throw LiveFailure(LiveEnd.AUTH)
        val request = Request.Builder().url(GeminiLiveProtocol.URL)
            .header("x-goog-api-key", key)
            .build()
        val socket = factory.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = receive(LiveWireEvent.Open)

            override fun onMessage(webSocket: WebSocket, text: String) = message(webSocket, text)

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (bytes.size > GeminiLiveProtocol.MAX_MESSAGE) overLimit(webSocket)
                else message(webSocket, bytes.utf8())
            }

            private fun message(webSocket: WebSocket, text: String) {
                if (text.length > GeminiLiveProtocol.MAX_MESSAGE) overLimit(webSocket)
                else receive(LiveWireEvent.Message(text))
            }

            private fun overLimit(webSocket: WebSocket) {
                receive(LiveWireEvent.End(LiveEnd.PROTOCOL))
                webSocket.cancel()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                receive(LiveWireEvent.End(LiveEnd.CONNECTION))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val reason = if (response?.code in setOf(401, 403)) LiveEnd.AUTH else LiveEnd.CONNECTION
                receive(LiveWireEvent.End(reason))
            }
        })
        return object : LiveSocket {
            override fun send(text: String): Boolean = socket.queueSize() < 64 * 1024 && socket.send(text)
            override fun cancel() = socket.cancel()
        }
    }

    private companion object {
        // Never reuse a chat, relay or instrumented/logging client. The key is not in a URL.
        val directClient by lazy {
            OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .build()
        }
    }
}
