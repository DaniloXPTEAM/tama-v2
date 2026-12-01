// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import android.content.Context
import android.os.SystemClock
import io.github.nanomuse.hub.Hub
import io.github.nanomuse.hub.HubActions
import io.github.nanomuse.hub.HubClient
import java.net.InetAddress
import java.util.Collections
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject

/** One in-guest WebSocket. The real client dispatches the calls; no relay sign-in or proxy. */
internal class LocalRoutineHubFixture(context: Context) : AutoCloseable {
    private val server = MockWebServer()
    private val client: HubClient
    private val frames = Collections.synchronizedList(mutableListOf<JSONObject>())
    @Volatile private var peer: WebSocket? = null

    init {
        check(Hub.remoteControl(context)) { "The isolated guest must have its default Hub setting" }
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { peer = webSocket }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = JSONObject(text)
                if (frame.optString("type") == "hello") {
                    check(webSocket.send(JSONObject().put("type", "welcome").put("device_id", "p21-phone").toString()))
                } else {
                    frames.add(frame)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        client = HubClient(
            url = "ws://127.0.0.1:${server.port}/hub",
            key = "p21-synthetic-not-a-credential",
            hello = { JSONObject().put("type", "hello").put("device_id", "p21-phone") },
            onCall = { HubActions.handle(context, it) },
            onDevices = {},
            onState = { _, _ -> },
        )
        try {
            client.start()
            checkNotNull(await { peer?.takeIf { client.connected } }) { "loopback Hub handshake did not complete" }
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun call(id: String, action: String, args: JSONObject, sender: String = "p21-owner") {
        require(action in setOf("task", "task.status", "stop"))
        val from = JSONObject().put("id", sender).put("name", "Dispositivo de teste").put("kind", "web")
        val frame = JSONObject().put("type", "call").put("id", id).put("from", from).put("action", action).put("args", args)
        check(checkNotNull(peer).send(frame.toString()))
    }

    fun thinkingSession(id: String): String = frame(id, "event", stage = "thinking")
        .getJSONObject("body").getString("session")

    fun result(id: String): JSONObject = frame(id, "result")

    fun hasEvents(id: String): Boolean = synchronized(frames) {
        frames.any { it.optString("id") == id && it.optString("type") == "event" }
    }

    fun stopped(id: String): Boolean = result(id).let {
        check(it.getBoolean("ok"))
        it.getJSONObject("body").getBoolean("stopped")
    }

    private fun frame(id: String, type: String, stage: String? = null): JSONObject = checkNotNull(await {
        synchronized(frames) {
            frames.firstOrNull {
                it.optString("id") == id && it.optString("type") == type &&
                    (stage == null || it.optJSONObject("body")?.optString("stage") == stage)
            }
        }
    }) { "expected loopback Hub frame was not received" }

    private fun <T : Any> await(block: () -> T?): T? {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        do {
            block()?.let { return it }
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        return null
    }

    override fun close() {
        try { client.stop() } finally { server.close() }
    }
}
