package app.vox

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/** Keeps the mesh alive while the app is in the background. */
class MeshService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.createChannels(this)
        val notification = NotificationCompat.Builder(this, Notifier.CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Vox mesh is running")
            .setContentText("Looking for nearby phones")
            .setOngoing(true)
            .setContentIntent(Notifier.openAppIntent(this))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, 1, notification, type)
        (application as VoxApp).mesh.start()
        return START_STICKY
    }

    override fun onDestroy() {
        (application as VoxApp).mesh.stop()
        super.onDestroy()
    }
}
