package ai.tama.voice

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GeminiLiveSocketTest {
    private class Wire : WebSocket.Factory, WebSocket {
        lateinit var handshake: Request
        lateinit var listener: WebSocketListener
        var connections = 0
        var queue = 0L
        var cancels = 0
        val sent = mutableListOf<String>()

        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            handshake = request
            this.listener = listener
            connections++
            return this
        }

        override fun request() = handshake
        override fun queueSize() = queue
        override fun send(text: String) = sent.add(text)
        override fun send(bytes: ByteString) = error("unexpected client binary frame")
        override fun close(code: Int, reason: String?) = error("Stop must cancel, not drain the queue")
        override fun cancel() { cancels++ }

        fun response(code: Int) = Response.Builder().protocol(Protocol.HTTP_1_1)
            .request(handshake).code(code).message("provider response fixture").build()
    }

    @Test fun theOnlyDestinationIsTheOfficialTlsWebSocketWithAHeader() {
        val wire = Wire()
        val socket = GeminiLiveSocket(wire).connect("synthetic-key") { error("no network") }
        val url = wire.handshake.url
        assertEquals("https", url.scheme) // OkHttp normalizes wss: to https: for the upgrade.
        assertEquals("generativelanguage.googleapis.com", url.host)
        assertEquals(443, url.port)
        assertEquals("/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent", url.encodedPath)
        assertNull(url.query)
        assertEquals("synthetic-key", wire.handshake.header("x-goog-api-key"))
        assertTrue(socket.send("setup fixture"))
        wire.queue = 64 * 1024L
        assertFalse(socket.send("audio fixture"))
        socket.cancel()
        assertEquals(listOf("setup fixture"), wire.sent)
        assertEquals(1, wire.cancels)
        assertEquals(1, wire.connections)
    }

    @Test fun invalidHeaderMaterialNeverReachesTheFactory() {
        val wire = Wire()
        for (key in listOf("", " ", "fixture\nfixture", "fixture with spaces", "inválido")) {
            val error = assertThrows(LiveFailure::class.java) { GeminiLiveSocket(wire).connect(key) {} }
            assertEquals(LiveEnd.AUTH, error.reason)
        }
        assertEquals(0, wire.connections)
    }

    @Test fun textAndBinaryFramesAreBoundedAndTransportErrorsAreSanitized() {
        val wire = Wire()
        val events = mutableListOf<LiveWireEvent>()
        GeminiLiveSocket(wire).connect("synthetic-key") { events.add(it) }
        wire.listener.onOpen(wire, wire.response(101))
        wire.listener.onMessage(wire, "{\"setupComplete\":{}}".encodeUtf8())
        wire.listener.onMessage(wire, "{}")
        wire.listener.onMessage(wire, ByteArray(GeminiLiveProtocol.MAX_MESSAGE + 1).toByteString())
        wire.listener.onFailure(wire, IOException("do not log fixture"), wire.response(403))
        wire.listener.onClosing(wire, 1000, "do not show fixture")
        assertEquals(LiveWireEvent.Open, events[0])
        assertEquals("{\"setupComplete\":{}}", (events[1] as LiveWireEvent.Message).text)
        assertEquals("{}", (events[2] as LiveWireEvent.Message).text)
        assertEquals(listOf(LiveEnd.PROTOCOL, LiveEnd.AUTH, LiveEnd.CONNECTION), events.drop(3).map { (it as LiveWireEvent.End).reason })
        assertEquals(1, wire.cancels)
    }
}
