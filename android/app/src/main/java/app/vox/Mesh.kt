package app.vox

import android.app.Application
import app.vox.ble.BleTransport
import app.vox.core.JsonFileStore
import app.vox.core.Messenger
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/** Wires the Bluetooth transport, the messenger and audio together for the whole app process. */
class Mesh(private val app: Application) {
    val core: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "vox-core").also { it.isDaemon = true }
    }
    private val state = JsonFileStore(File(app.filesDir, "state"))
    val transport = BleTransport(app, core)
    val audio = AudioIO(app)
    val messenger: Messenger

    init {
        val identity = state.loadOrCreateIdentity()
        val files = File(app.filesDir, "files").also { it.mkdirs() }
        messenger = Messenger(identity, state.load(), state, transport, files, core)
        messenger.onCallActive = { audio.startCall { frame -> messenger.sendVoice(frame) } }
        messenger.onCallEnded = { audio.stopCall() }
        messenger.onVoiceFrame = { _, frame -> audio.onCallFrame(frame) }
        messenger.onNotify = { title, text -> Notifier.post(app, title, text) }
    }

    fun start() = transport.start()

    fun stop() = transport.stop()
}
