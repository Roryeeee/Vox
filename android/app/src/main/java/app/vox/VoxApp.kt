package app.vox

import android.app.Activity
import android.app.Application
import android.os.Bundle

class VoxApp : Application() {
    val mesh: Mesh by lazy { Mesh(this) }

    /** True while one of our screens is visible. Used to hold back notifications when the app is already open. */
    @Volatile
    var inForeground = false
        private set
    private var startedCount = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedCount++
                inForeground = true
            }

            override fun onActivityStopped(activity: Activity) {
                startedCount = maxOf(0, startedCount - 1)
                inForeground = startedCount > 0
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
