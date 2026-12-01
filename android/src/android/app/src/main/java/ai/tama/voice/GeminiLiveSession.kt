package ai.tama.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

internal enum class LiveEnd { AUTH, CONNECTION, PROTOCOL, AUDIO, TIMEOUT, GO_AWAY, BUSY }
internal class LiveFailure(val reason: LiveEnd) : Exception(reason.name)

internal sealed interface LiveWireEvent {
    data object Open : LiveWireEvent
    class Message(val text: String) : LiveWireEvent
    class End(val reason: LiveEnd) : LiveWireEvent
}
internal interface LiveSocket {
    fun send(text: String): Boolean
    fun cancel()
}
internal fun interface LiveConnector {
    fun connect(key: String, receive: (LiveWireEvent) -> Unit): LiveSocket
}
internal interface LiveAudio : AutoCloseable {
    suspend fun read(): ByteArray
    suspend fun play(pcm: ByteArray, current: () -> Boolean)
    fun interruptPlayback()
}

/** One disposable audio-only session, without reconnect, replay, tool calls or model fallback. */
internal class GeminiLiveSession(
    private val connector: LiveConnector,
    private val openAudio: (focusLost: () -> Unit) -> LiveAudio,
    private val setupTimeoutMs: Long = 12_000,
    private val sessionLimitMs: Long = 4 * 60_000L,
) {
    private class Output(val bytes: ByteArray, val generation: Int)

    suspend fun run(
        key: String,
        authorized: () -> Boolean,
        beforeCapture: suspend () -> Unit = {},
        ready: suspend () -> Unit,
    ): LiveEnd = withContext(Dispatchers.IO) {
        if (!oneSession.tryLock()) return@withContext LiveEnd.BUSY
        try {
            withTimeoutOrNull(sessionLimitMs) {
                exchange(key, authorized, beforeCapture, ready)
            } ?: LiveEnd.TIMEOUT
        } catch (e: LiveFailure) {
            e.reason
        } finally {
            oneSession.unlock()
        }
    }

    private suspend fun exchange(
        key: String,
        authorized: () -> Boolean,
        beforeCapture: suspend () -> Unit,
        ready: suspend () -> Unit,
    ): LiveEnd {
        if (!authorized()) return LiveEnd.AUTH
        currentCoroutineContext().ensureActive()
        val incoming = Channel<LiveWireEvent>(8)
        val ended = CompletableDeferred<LiveEnd>()
        val socket = connector.connect(key) { event ->
            if (event is LiveWireEvent.End) ended.complete(event.reason)
            else if (!ended.isCompleted && incoming.trySend(event).isFailure) ended.complete(LiveEnd.CONNECTION)
        }
        try {
            val acknowledged = withTimeoutOrNull(setupTimeoutMs) {
                if (receive(incoming, ended) != LiveWireEvent.Open) throw LiveFailure(LiveEnd.PROTOCOL)
                if (!authorized()) throw LiveFailure(LiveEnd.AUTH)
                currentCoroutineContext().ensureActive()
                if (!socket.send(GeminiLiveProtocol.setup())) throw LiveFailure(LiveEnd.CONNECTION)
                val event = receive(incoming, ended) as? LiveWireEvent.Message ?: throw LiveFailure(LiveEnd.PROTOCOL)
                when (GeminiLiveProtocol.parse(event.text)) {
                    GeminiLiveProtocol.Message.Ready -> true
                    GeminiLiveProtocol.Message.Closing -> throw LiveFailure(LiveEnd.GO_AWAY)
                    else -> throw LiveFailure(LiveEnd.PROTOCOL)
                }
            } ?: return LiveEnd.TIMEOUT
            if (!acknowledged) return LiveEnd.PROTOCOL
            if (!authorized()) return LiveEnd.AUTH
            beforeCapture()
            if (ended.isCompleted) return ended.await()
            if (!authorized()) return LiveEnd.AUTH
            currentCoroutineContext().ensureActive()
            return openAudio { ended.complete(LiveEnd.AUDIO) }.use { audio ->
                if (ended.isCompleted) return ended.await()
                ready()
                duplex(socket, incoming, ended, audio, authorized)
            }
        } finally {
            ended.cancel()
            socket.cancel() // no unsent audio is deliberately flushed on Stop or on failure
            incoming.cancel()
        }
    }

    private suspend fun receive(incoming: Channel<LiveWireEvent>, ended: CompletableDeferred<LiveEnd>): LiveWireEvent =
        select {
            ended.onAwait { throw LiveFailure(it) }
            incoming.onReceive { it }
        }

    private suspend fun duplex(
        socket: LiveSocket,
        incoming: Channel<LiveWireEvent>,
        ended: CompletableDeferred<LiveEnd>,
        audio: LiveAudio,
        authorized: () -> Boolean,
    ): LiveEnd = coroutineScope {
        val output = Channel<Output>(6)
        val generation = AtomicInteger()
        val microphone = launch {
            while (isActive) {
                val bytes = audio.read()
                ensureActive()
                if (ended.isCompleted) break
                if (!socket.send(GeminiLiveProtocol.audio(bytes))) throw LiveFailure(LiveEnd.CONNECTION)
            }
        }
        val speaker = launch {
            for (frame in output) {
                audio.play(frame.bytes) { isActive && !ended.isCompleted && frame.generation == generation.get() }
            }
        }
        val permission = launch {
            while (isActive) {
                delay(1_000)
                if (!authorized()) throw LiveFailure(LiveEnd.AUTH)
            }
        }
        try {
            receiveAudio(incoming, ended, output, generation, audio)
        } finally {
            microphone.cancel()
            speaker.cancel()
            permission.cancel()
            output.cancel()
        }
    }

    private suspend fun receiveAudio(
        incoming: Channel<LiveWireEvent>,
        ended: CompletableDeferred<LiveEnd>,
        output: Channel<Output>,
        generation: AtomicInteger,
        audio: LiveAudio,
    ): LiveEnd {
        while (true) {
            val event = receive(incoming, ended) as? LiveWireEvent.Message ?: throw LiveFailure(LiveEnd.PROTOCOL)
            when (val message = GeminiLiveProtocol.parse(event.text)) {
                GeminiLiveProtocol.Message.Ready -> throw LiveFailure(LiveEnd.PROTOCOL)
                GeminiLiveProtocol.Message.Closing -> return LiveEnd.GO_AWAY
                GeminiLiveProtocol.Message.Interrupt -> {
                    generation.incrementAndGet()
                    while (output.tryReceive().isSuccess) { /* discard the interrupted answer */ }
                    audio.interruptPlayback()
                }
                GeminiLiveProtocol.Message.Ignore -> Unit
                is GeminiLiveProtocol.Message.Audio -> for (pcm in message.pcm) {
                    if (output.trySend(Output(pcm, generation.get())).isFailure) throw LiveFailure(LiveEnd.AUDIO)
                }
            }
        }
    }

    private companion object {
        val oneSession = Mutex()
    }
}
