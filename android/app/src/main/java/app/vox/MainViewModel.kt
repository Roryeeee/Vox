package app.vox

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.vox.ble.BleMesh
import kotlin.random.Random

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val nickname: String = loadNickname()
    private val mesh = BleMesh(app, nickname)

    val peers = mesh.peers
    val log = mesh.log
    val running = mesh.running

    fun start() {
        mesh.start()
    }

    fun stop() = mesh.stop()

    override fun onCleared() {
        mesh.stop()
    }

    private fun loadNickname(): String {
        val prefs = getApplication<Application>().getSharedPreferences("vox", 0)
        return prefs.getString("nickname", null) ?: "anon${Random.nextInt(1000, 9999)}".also {
            prefs.edit().putString("nickname", it).apply()
        }
    }
}
