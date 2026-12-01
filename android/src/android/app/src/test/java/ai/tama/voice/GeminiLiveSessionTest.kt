package ai.tama.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class GeminiLiveSessionTest {
    private class Link : LiveConnector, LiveSocket {
        val connected = CompletableDeferred<(LiveWireEvent) -> Unit>()
        val sent = Channel<String>(Channel.UNLIMITED)
        val connections = AtomicInteger()
        val cancels = AtomicInteger()
        val accepting = AtomicBoolean(true)

        override fun connect(key: String, receive: (LiveWireEvent) -> Unit): LiveSocket {
            check(key == "not-a-real-key")
            connections.incrementAndGet()
            connected.complete(receive)
            receive(LiveWireEvent.Open)
            return this
        }
        override fun send(text: String): Boolean = accepting.get() && sent.trySend(text).isSuccess
        override fun cancel() { cancels.incrementAndGet() }

        suspend fun message(json: String) = connected.await().invoke(LiveWireEvent.Message(json))
        suspend fun setup(): JSONObject = JSONObject(sent.receive()).getJSONObject("setup")
        suspend fun ack() = message("""{"setupComplete":{}}""")
    }

    private class Audio : LiveAudio {
        val capture = Channel<ByteArray>()
        val playing = Channel<ByteArray>(Channel.UNLIMITED)
        val played = Channel<Boolean>(Channel.UNLIMITED)
        val unblock = Channel<Unit>()
        val flushed = Channel<Unit>(Channel.UNLIMITED)
        val opens = AtomicInteger()
        val closes = AtomicInteger()
        val focusLost = CompletableDeferred<() -> Unit>()
        fun open(onLoss: () -> Unit): LiveAudio {
            opens.incrementAndGet()
            focusLost.complete(onLoss)
            return this
        }
        override suspend fun read(): ByteArray = capture.receive()
        override suspend fun play(pcm: ByteArray, current: () -> Boolean) {
            playing.send(pcm)
            unblock.receive()
            played.send(current())
        }
        override fun interruptPlayback() { check(flushed.trySend(Unit).isSuccess) }
        override fun close() { closes.incrementAndGet() }
    }

    @Test fun setupAndAudioKeepTheSelectedModelAndTheWireFormat() {
        val setup = JSONObject(GeminiLiveProtocol.setup()).getJSONObject("setup")
        assertEquals("models/gemini-3.1-flash-live-preview", setup.getString("model"))
        assertEquals("AUDIO", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertEquals("START_OF_ACTIVITY_INTERRUPTS", setup.getJSONObject("realtimeInputConfig").getString("activityHandling"))
        assertFalse(setup.has("tools"))
        assertFalse(setup.has("sessionResumption"))
        val audio = JSONObject(GeminiLiveProtocol.audio(input)).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertArrayEquals(input, Base64.getDecoder().decode(audio.getString("data")))
    }

    @Test fun microphoneIsNotOpenedBeforeAcknowledgementOrAfterEarlyStop() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val task = async { GeminiLiveSession(link, audio::open).run(key, { true }) { error("not ready") } }
            link.setup()
            assertEquals(0, audio.opens.get())
            assertTrue(link.sent.tryReceive().isFailure)
            task.cancelAndJoin()
            link.ack() // late frame from the cancelled socket
            assertEquals(1, link.cancels.get())
            assertEquals(1, link.connections.get())
            assertEquals(0, audio.opens.get())
        }
    }

    @Test fun inputKeepsFlowingWhileOutputPlaysAndInterruptionFlushesTheOldReply() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val ready = CompletableDeferred<Unit>()
            val task = async { GeminiLiveSession(link, audio::open).run(key, { true }) { ready.complete(Unit) } }
            link.setup()
            link.ack()
            ready.await()
            link.message(reply(1, 2))
            assertArrayEquals(byteArrayOf(1, 2), audio.playing.receive())
            audio.capture.send(input)
            assertEquals(GeminiLiveProtocol.audio(input), link.sent.receive())
            link.message(reply(5, 6)) // queued old output must be dropped, not played after interruption
            link.message("""{"serverContent":{"interrupted":true}}""")
            audio.flushed.receive()
            audio.unblock.send(Unit)
            assertFalse(audio.played.receive())
            link.message(reply(3, 4))
            assertArrayEquals(byteArrayOf(3, 4), audio.playing.receive())
            audio.unblock.send(Unit)
            assertTrue(audio.played.receive())
            task.cancelAndJoin()
            assertEquals(1, audio.closes.get())
            assertEquals(1, link.cancels.get())
            assertTrue(link.sent.tryReceive().isFailure)
        }
    }

    @Test fun defaultDenyNeverOpensASocket() = runBlocking<Unit> {
        val link = Link()
        val audio = Audio()
        assertEquals(LiveEnd.AUTH, GeminiLiveSession(link, audio::open).run(key, { false }) { error("not authorized") })
        assertEquals(0, link.connections.get())
        assertEquals(0, audio.opens.get())
    }

    @Test fun revocationDuringHandshakeNeverOpensTheMic() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val authorized = AtomicBoolean(true)
            val task = async { GeminiLiveSession(link, audio::open).run(key, authorized::get) { error("revoked") } }
            link.setup()
            authorized.set(false)
            link.ack()
            assertEquals(LiveEnd.AUTH, task.await())
            assertEquals(0, audio.opens.get())
            assertEquals(1, link.cancels.get())
        }
    }

    @Test fun aSecondScreenCannotStartAnotherSessionAndRevocationEndsTheFirst() = runBlocking<Unit> {
        withTimeout(5_000) {
            val first = Link()
            val audio = Audio()
            val ready = CompletableDeferred<Unit>()
            val authorized = AtomicBoolean(true)
            val task = async { GeminiLiveSession(first, audio::open).run(key, authorized::get) { ready.complete(Unit) } }
            first.setup()
            first.ack()
            ready.await()
            val second = Link()
            assertEquals(LiveEnd.BUSY, GeminiLiveSession(second, audio::open).run(key, { true }) { error("busy") })
            assertEquals(0, second.connections.get())
            authorized.set(false)
            assertEquals(LiveEnd.AUTH, task.await())
            assertEquals(1, audio.closes.get())
            assertEquals(1, first.connections.get())
        }
    }

    @Test fun anUnacknowledgedHandshakeTimesOutWithoutRecording() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val result = GeminiLiveSession(link, audio::open, setupTimeoutMs = 120).run(key, { true }) { error("timeout") }
            assertEquals(LiveEnd.TIMEOUT, result)
            assertEquals(0, audio.opens.get())
            assertEquals(1, link.cancels.get())
        }
    }

    @Test fun theSessionDeadlineReleasesBothHandles() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val ready = CompletableDeferred<Unit>()
            val task = async { GeminiLiveSession(link, audio::open, sessionLimitMs = 500).run(key, { true }) { ready.complete(Unit) } }
            link.setup()
            link.ack()
            ready.await()
            assertEquals(LiveEnd.TIMEOUT, task.await())
            assertEquals(1, audio.closes.get())
            assertEquals(1, link.cancels.get())
        }
    }

    @Test fun toolRequestsConnectionLossFocusLossAndGoAwayDoNotReconnect() = runBlocking<Unit> {
        for (reason in listOf(LiveEnd.PROTOCOL, LiveEnd.CONNECTION, LiveEnd.AUDIO, LiveEnd.GO_AWAY)) {
            withTimeout(5_000) {
                val link = Link()
                val audio = Audio()
                val ready = CompletableDeferred<Unit>()
                val task = async { GeminiLiveSession(link, audio::open).run(key, { true }) { ready.complete(Unit) } }
                link.setup()
                link.ack()
                ready.await()
                when (reason) {
                    LiveEnd.PROTOCOL -> link.message("""{"toolCall":{"functionCalls":[{"name":"fixture"}]}}""")
                    LiveEnd.CONNECTION -> link.connected.await().invoke(LiveWireEvent.End(LiveEnd.CONNECTION))
                    LiveEnd.AUDIO -> audio.focusLost.await().invoke()
                    LiveEnd.GO_AWAY -> link.message("""{"goAway":{"timeLeft":"1s"}}""")
                    else -> error("bad fixture")
                }
                assertEquals(reason, task.await())
                assertEquals(1, link.connections.get())
                assertEquals(1, link.cancels.get())
                assertEquals(1, audio.closes.get())
                assertTrue(link.sent.tryReceive().isFailure)
            }
        }
    }

    @Test fun failedSocketSendDoesNotQueueOrRetryAudio() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val ready = CompletableDeferred<Unit>()
            val task = async { GeminiLiveSession(link, audio::open).run(key, { true }) { ready.complete(Unit) } }
            link.setup()
            link.ack()
            ready.await()
            link.accepting.set(false)
            audio.capture.send(input)
            assertEquals(LiveEnd.CONNECTION, task.await())
            assertEquals(1, audio.closes.get())
            assertEquals(1, link.connections.get())
            assertTrue(link.sent.tryReceive().isFailure)
        }
    }

    @Test fun lossOfForegroundBeforeCaptureNeverOpensAudio() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val task = async {
                GeminiLiveSession(link, audio::open).run(key, { true }, beforeCapture = {
                    assertEquals(0, audio.opens.get())
                    throw LiveFailure(LiveEnd.BUSY)
                }) { error("not in foreground") }
            }
            link.setup()
            link.ack()
            assertEquals(LiveEnd.BUSY, task.await())
            assertEquals(0, audio.opens.get())
            assertEquals(1, link.cancels.get())
        }
    }

    @Test fun inputOverflowBeforeMicrophoneAdmissionFailsWithoutDrainingTheQueue() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val before = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val task = async {
                GeminiLiveSession(link, audio::open).run(key, { true }, beforeCapture = {
                    before.complete(Unit)
                    release.await()
                }) { error("buffer overflowed") }
            }
            link.setup()
            link.ack()
            before.await()
            repeat(10) { link.message(reply(1, 2)) }
            release.complete(Unit)
            assertEquals(LiveEnd.CONNECTION, task.await())
            assertEquals(0, audio.opens.get())
            assertEquals(1, link.cancels.get())
        }
    }

    @Test fun aStalledSpeakerCannotGrowTheQueueOrKeepTheMicrophoneOpen() = runBlocking<Unit> {
        withTimeout(5_000) {
            val link = Link()
            val audio = Audio()
            val ready = CompletableDeferred<Unit>()
            val task = async { GeminiLiveSession(link, audio::open).run(key, { true }) { ready.complete(Unit) } }
            link.setup()
            link.ack()
            ready.await()
            link.message(reply(1, 2))
            audio.playing.receive()
            val part = """{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQI="}}"""
            val parts = List(7) { part }.joinToString(",")
            link.message("""{"serverContent":{"modelTurn":{"parts":[$parts]}}}""")
            assertEquals(LiveEnd.AUDIO, task.await())
            assertEquals(1, audio.closes.get())
            assertEquals(1, link.cancels.get())
            assertTrue(audio.playing.tryReceive().isFailure)
        }
    }

    @Test fun invalidMediaAndMalformedMessagesAreRejectedWithNoProviderText() {
        val messages = listOf("{", "x".repeat(GeminiLiveProtocol.MAX_MESSAGE + 1), reply(2).replace("Ag==", "invalid?"),
            reply(2), reply(2, 0).replace("24000", "16000"), reply(2, 0).replace("audio/pcm", "audio/wav"),
            """{"error":{"message":"not safe to show"}}""", """{"setupComplete":true}""")
        for (message in messages) {
            val error = assertThrows(LiveFailure::class.java) { GeminiLiveProtocol.parse(message) }
            assertEquals(LiveEnd.PROTOCOL.name, error.message)
        }
    }

    private companion object {
        const val key = "not-a-real-key"
        val input = byteArrayOf(13, 0, 24, 0)
        fun reply(vararg pcm: Byte) = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(pcm)}"}}]}}}"""
    }
}
