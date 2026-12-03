package dev.pages.badshah222ai.data.voice.live

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thin OkHttp WebSocket transport for the Live session — no Android
 * dependencies, no protocol knowledge. It only connects, sends text frames,
 * and delivers received text frames to [Listener]. All protocol work
 * (setup / parse / reconnect policy) lives in [LiveProtocol] and
 * [NativeLiveClient], so this class is unit-testable against a local fake
 * WebSocket server (see LiveSocketFakeServerTest).
 *
 * The URL carries `?key=<apiKey>` — the same auth shape v8.0 used (both the
 * web engine and the native LiveSession). The key is held only in memory for
 * the call; this class never logs the URL or any frame.
 */
class LiveSocket(
    private val endpointUrl: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onOpen()
        fun onText(text: String)
        fun onFailure(error: Throwable, responseCode: Int?)
        fun onClosed(code: Int, reason: String)
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val connecting = AtomicBoolean(false)

    @Volatile
    private var ws: WebSocket? = null

    val isOpen: Boolean get() = ws != null

    /** Single-flight connect: a second call while a socket is live is a no-op. */
    fun connect() {
        if (ws != null || !connecting.compareAndSet(false, true)) return
        try {
            ws = client.newWebSocket(Request.Builder().url(endpointUrl).build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    connecting.set(false)
                    listener.onOpen()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    listener.onText(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (ws === webSocket) ws = null
                    connecting.set(false)
                    listener.onFailure(t, response?.code)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (ws === webSocket) ws = null
                    connecting.set(false)
                    listener.onClosed(code, reason)
                }
            })
        } catch (e: Exception) {
            ws = null
            connecting.set(false)
            listener.onFailure(e, null)
        }
    }

    fun send(text: String): Boolean {
        val socket = ws ?: return false
        return try {
            socket.send(text)
        } catch (e: Exception) {
            false
        }
    }

    fun close(code: Int = 1000, reason: String = "") {
        val socket = ws
        ws = null
        connecting.set(false)
        runCatching { socket?.close(code, reason) }
    }
}
