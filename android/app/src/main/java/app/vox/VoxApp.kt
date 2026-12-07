package app.vox

import android.app.Application

class VoxApp : Application() {
    val mesh: Mesh by lazy { Mesh(this) }
}
