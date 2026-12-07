package app.vox.net

import app.vox.core.Crypto
import app.vox.core.LinkTransport
import app.vox.core.MqttCodec
import app.vox.core.MqttParser
import app.vox.core.NET_LINK
import app.vox.core.hex
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Internet link through a public MQTT broker (over secure WebSocket). Everything sent is encrypted with a key
 * derived from the room passphrase, so the broker only sees opaque blobs on a hashed topic. See protocol/SPEC.md §8.
 */
class InternetTransport(private val core: ScheduledExecutorService) : LinkTransport {
    override var listener: LinkTransport.Listener? = null

    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val lock = Any()
    private val aad = "vox-net".toByteArray(Charsets.UTF_8)

    @Volatile private var socket: WebSocket? = null
    @Volatile private var up = false
    private var enabled = false
    private var url = ""
    private var roomKey: ByteArray? = null
    private var topic = ""
    private var generation = 0

    private val _status = MutableStateFlow("Off")
    val status: StateFlow<String> = _status.asStateFlow()

    /** Call from any thread. Turns the internet link on or off, or changes room/broker. */
    fun configure(enable: Boolean, brokerUrl: String, passphrase: String) {
        val room = if (enable && passphrase.isNotBlank() && brokerUrl.isNotBlank()) Crypto.deriveRoom(passphrase) else null
        val gen: Int
        synchronized(lock) {
            generation++
            gen = generation
            socket?.close(1000, null)
            socket = null
            if (up) {
                up = false
                core.execute { listener?.onLinkDown(NET_LINK) }
            }
            enabled = room != null
            url = brokerUrl.trim()
            roomKey = room?.second
            topic = if (room != null) "vox/v1/" + room.first else ""
            _status.value = if (room != null) "Connecting…" else "Off"
        }
        if (room != null) connect(gen)
    }

    private fun connect(gen: Int) {
        val request = try {
            Request.Builder().url(url).header("Sec-WebSocket-Protocol", "mqtt").build()
        } catch (e: IllegalArgumentException) {
            _status.value = "Invalid server address"
            return
        }
        val parser = MqttParser()
        client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(lock) {
                    if (gen != generation) {
                        webSocket.close(1000, null)
                        return
                    }
                    socket = webSocket
                }
                webSocket.send(ByteString.of(*MqttCodec.connect("vox" + Crypto.random(6).hex(), 30)))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (gen != generation) return
                parser.feed(bytes.toByteArray()) { type, flags, body -> handlePacket(gen, webSocket, type, flags, body) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = down(gen, "Disconnected")

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                down(gen, "Offline: " + (t.message ?: "connection failed"))
        })
    }

    private fun handlePacket(gen: Int, ws: WebSocket, type: Int, flags: Int, body: ByteArray) {
        when (type) {
            2 -> { // CONNACK
                if (body.size >= 2 && body[1].toInt() == 0) {
                    ws.send(ByteString.of(*MqttCodec.subscribe(1, topic)))
                } else {
                    _status.value = "Server refused the connection"
                }
            }
            9 -> { // SUBACK: we are in the room
                up = true
                _status.value = "Connected"
                core.execute { listener?.onLinkUp(NET_LINK) }
                schedulePing(gen)
            }
            3 -> { // PUBLISH
                val frame = MqttCodec.publishPayload(flags, body) ?: return
                val key = roomKey ?: return
                if (frame.size < 12 + 16) return
                val plain = Crypto.aeadOpen(key, frame.copyOfRange(0, 12), aad, frame.copyOfRange(12, frame.size)) ?: return
                core.execute { listener?.onData(NET_LINK, plain) }
            }
        }
    }

    private fun schedulePing(gen: Int) {
        core.schedule(
            Runnable {
                if (gen != generation) return@Runnable
                socket?.send(ByteString.of(*MqttCodec.pingRequest()))
                schedulePing(gen)
            },
            20, TimeUnit.SECONDS,
        )
    }

    private fun down(gen: Int, reason: String) {
        synchronized(lock) {
            if (gen != generation) return
            socket = null
            if (up) {
                up = false
                core.execute { listener?.onLinkDown(NET_LINK) }
            }
            if (!enabled) return
            _status.value = "$reason. Retrying…"
        }
        core.schedule(
            Runnable {
                synchronized(lock) {
                    if (gen != generation || !enabled) return@Runnable
                }
                connect(gen)
            },
            5, TimeUnit.SECONDS,
        )
    }

    // ------------------------------------------------------------------ LinkTransport

    override fun send(linkId: String, data: ByteArray) {
        val ws = socket
        val key = roomKey
        if (!up || ws == null || key == null) return
        val isVoice = data.size > 1 && data[1].toInt() == 9
        if (isVoice && ws.queueSize() > 60_000) return // stale audio is worthless
        val nonce = Crypto.random(12)
        val frame = nonce + Crypto.aeadSeal(key, nonce, aad, data)
        ws.send(ByteString.of(*MqttCodec.publish(topic, frame)))
    }

    override fun links(): Collection<String> = if (up) listOf(NET_LINK) else emptyList()

    override fun isCentral(linkId: String): Boolean = false

    override fun disconnect(linkId: String) {}
}
