package app.calm.notes

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.calm.notes.core.AssetCache
import app.calm.notes.data.NotesDatabase
import app.calm.notes.data.Repository
import app.calm.notes.data.RoomStore
import app.calm.notes.sync.SyncWorker

/** The process: one database, one repository, background sync scheduled. */
class CalmApp : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = Repository(this, RoomStore(NotesDatabase.open(this)), AssetCache(Repository.assetsDir(this)))
        repository.start()
        SyncWorker.schedule(this)
        // Live updates over SSE only while some activity is visible (started).
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = repository.setForeground(true)
            override fun onStop(owner: LifecycleOwner) = repository.setForeground(false)
        })
    }
}
