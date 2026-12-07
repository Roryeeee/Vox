package app.vox

import android.app.Application
import app.vox.ble.BleTransport
import app.vox.core.CompositeTransport
import app.vox.core.JsonFileStore
import app.vox.core.Messenger
import app.vox.net.InternetTransport
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Wires the Bluetooth transport, the messenger and audio together for the whole app process. */
class Mesh(private val app: Application) {
    val core: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "vox-core").also { it.isDaemon = true }
    }
    private val state = JsonFileStore(File(app.filesDir, "state"))
    val ble = BleTransport(app, core)
    val net = InternetTransport(core)
    val transport = CompositeTransport(ble, net)
    private val prefs = app.getSharedPreferences("vox_net", 0)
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
        net.configure(netEnabled, netUrl, netPassphrase)
    }

    val netEnabled: Boolean get() = prefs.getBoolean("enabled", false)
    val netUrl: String get() = prefs.getString("url", DEFAULT_BROKER) ?: DEFAULT_BROKER
    val netPassphrase: String get() = prefs.getString("pass", "") ?: ""

    fun applyInternet(enabled: Boolean, url: String, passphrase: String) {
        prefs.edit().putBoolean("enabled", enabled).putString("url", url.trim()).putString("pass", passphrase).apply()
        net.configure(enabled, url, passphrase)
    }

    // ---- unread tracking: "last time you looked at this chat", per conversation
    private val readPrefs = app.getSharedPreferences("vox_read", 0)
    private val _readMarks = MutableStateFlow(
        readPrefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap(),
    )
    val readMarks: StateFlow<Map<String, Long>> = _readMarks.asStateFlow()

    fun markRead(convo: String) {
        val now = System.currentTimeMillis()
        readPrefs.edit().putLong(convo, now).apply()
        _readMarks.value = _readMarks.value + (convo to now)
    }

    fun start() = ble.start()

    fun stop() = ble.stop()

    companion object {
        const val DEFAULT_BROKER = "wss://broker.hivemq.com:8884/mqtt"
    }
}
