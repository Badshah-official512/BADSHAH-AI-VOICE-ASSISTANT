package dev.pages.badshah222ai

import dev.pages.badshah222ai.data.voice.live.LiveJson
import dev.pages.badshah222ai.data.voice.live.LiveProtocol
import dev.pages.badshah222ai.data.voice.live.LiveSocket
import dev.pages.badshah222ai.data.voice.live.LiveTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Transport round-trip test: [LiveSocket] (OkHttp WebSocket) against a
 * minimal in-test WebSocket server built on plain java.net sockets — no
 * new dependencies, no network, no Google key.
 *
 * Proves: the HTTP upgrade handshake (101 + Sec-WebSocket-Accept), that the
 * client sends a well-formed setup frame (model / voice / tools, built by
 * [LiveProtocol] exactly as [dev.pages.badshah222ai.data.voice.live.NativeLiveClient]
 * builds it), that server frames arrive at the listener, and that a
 * tool-call frame from the server gets a well-formed toolResponse frame
 * back from the client side.
 *
 * Does NOT prove: the full NativeLiveClient tool round-trip (that class
 * needs an Android Context for mic/speaker, so it cannot run in a unit
 * test) or a live session against Google (needs a real key). Both are
 * recorded as NOT proven in DEV-LOG.md.
 */
class LiveSocketFakeServerTest {

    /** One accepted connection: HTTP upgrade + raw WebSocket frames. */
    private class FakeWsServer(port: Int) {
        // RFC 6455 WebSocket GUID. Declared here (not on the outer class):
        // a nested class cannot see the outer class's instance members,
        // so the outer `private val wsGuid` was unresolved (CI run #214).
        private val wsGuid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val serverSocket = ServerSocket(port).apply { soTimeout = 20_000 }
        val port: Int get() = serverSocket.localPort
        val failure = AtomicReference<Throwable?>(null)
        val receivedFrames = mutableListOf<String>()
        val upgradeRequest = StringBuilder()
        lateinit var socket: Socket
        lateinit var input: InputStream
        lateinit var output: OutputStream

        fun acceptAndHandshake() {
            socket = serverSocket.accept()
            socket.soTimeout = 15_000
            input = socket.getInputStream()
            output = socket.getOutputStream()
            val headers = readHttpHeaders()
            upgradeRequest.append(headers)
            val key = headers.lines()
                .firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
                ?: throw IllegalStateException("no Sec-WebSocket-Key in upgrade request")
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((key + wsGuid).toByteArray(Charsets.US_ASCII)),
            )
            val response = "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            output.write(response.toByteArray(Charsets.US_ASCII))
            output.flush()
        }

        private fun readHttpHeaders(): String {
            val buf = StringBuilder()
            val one = ByteArray(1)
            while (!buf.endsWith("\r\n\r\n")) {
                val n = input.read(one)
                if (n < 0) throw IllegalStateException("EOF during HTTP upgrade")
                buf.append(one[0].toInt().toChar())
                if (buf.length > 8192) throw IllegalStateException("upgrade request too large")
            }
            return buf.toString()
        }

        /** Read one complete text frame (handles masking + 126/127 lengths + ping/pong). */
        fun readTextFrame(): String? {
            while (true) {
                val header = readExact(2) ?: return null
                val fin = (header[0].toInt() and 0x80) != 0
                val opcode = header[0].toInt() and 0x0F
                val masked = (header[1].toInt() and 0x80) != 0
                var len = (header[1].toInt() and 0x7F).toLong()
                if (len == 126L) {
                    val ext = readExact(2) ?: return null
                    len = ((ext[0].toInt() and 0xFF) shl 8 or (ext[1].toInt() and 0xFF)).toLong()
                } else if (len == 127L) {
                    val ext = readExact(8) ?: return null
                    var l = 0L
                    for (b in ext) l = (l shl 8) or (b.toInt() and 0xFF).toLong()
                    len = l
                }
                val mask = if (masked) readExact(4) else null
                val payload = readExact(len.toInt()) ?: return null
                if (mask != null) {
                    for (i in payload.indices) payload[i] = (payload[i].toInt() xor (mask[i % 4].toInt() and 0xFF)).toByte()
                }
                when (opcode) {
                    9 -> {
                        // Ping: answer with a pong and keep reading.
                        writeFrame(payload, opcode = 10)
                        continue
                    }
                    8 -> return null // close
                    1 -> {
                        var text = String(payload, Charsets.UTF_8)
                        while (!fin) {
                            // Fragmented message (not expected from OkHttp): read continuations.
                            val cont = readTextFrame() ?: return text
                            text += cont
                            break
                        }
                        return text
                    }
                    else -> continue // binary / continuation: skip
                }
            }
        }

        fun writeFrame(payload: ByteArray, opcode: Int = 1) {
            val header = mutableListOf<Byte>()
            header.add((0x80 or opcode).toByte())
            when {
                payload.size < 126 -> header.add(payload.size.toByte())
                payload.size <= 0xFFFF -> {
                    header.add(126)
                    header.add((payload.size shr 8).toByte())
                    header.add(payload.size.toByte())
                }
                else -> {
                    header.add(127)
                    for (shift in 56 downTo 0 step 8) header.add((payload.size.toLong() shr shift).toByte())
                }
            }
            output.write(header.toByteArray())
            output.write(payload)
            output.flush()
        }

        fun sendText(text: String) = writeFrame(text.toByteArray(Charsets.UTF_8))

        /** Send a WebSocket close frame (opcode 8, empty payload). */
        fun sendClose() = writeFrame(ByteArray(0), opcode = 8)

        private fun readExact(n: Int): ByteArray? {
            if (n == 0) return ByteArray(0)
            val buf = ByteArray(n)
            var read = 0
            while (read < n) {
                val r = input.read(buf, read, n - read)
                if (r < 0) return null
                read += r
            }
            return buf
        }

        fun close() {
            runCatching { socket.close() }
            runCatching { serverSocket.close() }
        }
    }

    @Test
    fun handshakeSetupToolCallRoundTrip() {
        val server = FakeWsServer(0)
        val serverThread = thread(isDaemon = true, name = "fake-ws-server") {
            try {
                server.acceptAndHandshake()
                // 1) The client must send the setup frame first.
                val setupFrame = server.readTextFrame()
                    ?: throw IllegalStateException("no setup frame from client")
                server.receivedFrames.add(setupFrame)
                // 2) Accept the setup, then send a tool call.
                server.sendText("{\"setupComplete\":{}}")
                Thread.sleep(200)
                server.sendText(
                    "{\"toolCall\":{\"functionCalls\":[" +
                        "{\"id\":\"tc-1\",\"name\":\"set_torch\",\"args\":{\"on\":true}}]}}",
                )
                // 3) Read the client's toolResponse back.
                val responseFrame = server.readTextFrame()
                    ?: throw IllegalStateException("no toolResponse frame from client")
                server.receivedFrames.add(responseFrame)
                // 4) Close the WebSocket cleanly (opcode 8) so the client
                // gets onClosed, not onFailure: an abrupt TCP close is
                // reported by OkHttp as a failure (EOF), which failed this
                // test at :294 via clientFailure. Keep the connection open
                // briefly so the client can process the close frame.
                server.sendClose()
                Thread.sleep(500)
            } catch (e: Throwable) {
                server.failure.set(e)
            } finally {
                server.close()
            }
        }

        val opened = CountDownLatch(1)
        val serverTexts = mutableListOf<String>()
        val setupCompleteSeen = CountDownLatch(1)
        val toolCallSeen = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val clientFailure = AtomicReference<Throwable?>(null)

        lateinit var socket: LiveSocket
        socket = LiveSocket("ws://127.0.0.1:${server.port}/ws/test?key=fake-test-key", object : LiveSocket.Listener {
            override fun onOpen() {
                opened.countDown()
                // Send exactly what NativeLiveClient sends on open.
                socket.send(LiveProtocol.buildSetup("Charon", "Be BADSHAH.", null))
            }

            override fun onText(text: String) {
                synchronized(serverTexts) { serverTexts.add(text) }
                when {
                    text.contains("setupComplete") -> setupCompleteSeen.countDown()
                    text.contains("toolCall") -> {
                        toolCallSeen.countDown()
                        // Answer the tool call exactly as NativeLiveClient does.
                        val event = LiveProtocol.parseServerMessage(text)
                                as LiveProtocol.ServerEvent.ToolCall
                        val call = event.calls.first()
                        socket.send(
                            LiveProtocol.buildToolResponse(
                                call.id, call.name, LiveTools.resultText("ok"),
                            ),
                        )
                    }
                }
            }

            override fun onFailure(error: Throwable, responseCode: Int?) {
                clientFailure.set(error)
                opened.countDown()
                setupCompleteSeen.countDown()
                toolCallSeen.countDown()
                closed.countDown()
            }

            override fun onClosed(code: Int, reason: String) {
                closed.countDown()
            }
        })

        try {
            socket.connect()
            assertTrue("WebSocket handshake did not complete", opened.await(10, TimeUnit.SECONDS))
            assertTrue("setupComplete never arrived", setupCompleteSeen.await(10, TimeUnit.SECONDS))
            assertTrue("toolCall never arrived", toolCallSeen.await(10, TimeUnit.SECONDS))
            serverThread.join(15_000)
            server.failure.get()?.let { throw it }

            // --- verify what the fake server saw ---
            assertTrue(
                "upgrade request was not a WebSocket upgrade",
                server.upgradeRequest.contains("Upgrade: websocket", ignoreCase = true),
            )
            assertEquals("expected setup + toolResponse frames", 2, server.receivedFrames.size)

            val setup = LiveJson.asMap(LiveJson.parse(server.receivedFrames[0]))
                ?: throw AssertionError("setup frame is not JSON")
            val setupBody = LiveJson.asMap(setup["setup"]) ?: throw AssertionError("no setup object")
            assertEquals("models/gemini-3.8-live", setupBody["model"])
            val voice = LiveJson.asMap(
                LiveJson.asMap(
                    LiveJson.asMap(
                        LiveJson.asMap(setupBody["generationConfig"])?.get("speechConfig"),
                    )?.get("voiceConfig"),
                )?.get("prebuiltVoiceConfig"),
            )
            assertEquals("Charon", voice?.get("voiceName"))

            val response = LiveJson.asMap(LiveJson.parse(server.receivedFrames[1]))
                ?: throw AssertionError("toolResponse frame is not JSON")
            val fn = LiveJson.asMap(
                LiveJson.asList(
                    LiveJson.asMap(response["toolResponse"])?.get("functionResponses"),
                )?.firstOrNull(),
            ) ?: throw AssertionError("no functionResponses")
            assertEquals("tc-1", fn["id"])
            assertEquals("set_torch", fn["name"])
            assertEquals("ok", LiveJson.asMap(fn["response"])?.get("result"))
        } finally {
            socket.close()
            closed.await(5, TimeUnit.SECONDS)
            server.close()
        }
        clientFailure.get()?.let { fail("client failed: $it") }
    }
}
