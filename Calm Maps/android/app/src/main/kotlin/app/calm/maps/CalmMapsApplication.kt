package app.calm.maps

import android.app.Application

/** Holds the [AppContainer] for the life of the process. */
class CalmMapsApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
