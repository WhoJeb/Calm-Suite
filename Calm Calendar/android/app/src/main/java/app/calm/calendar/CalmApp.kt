package app.calm.calendar

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.calm.calendar.data.CalmDatabase
import app.calm.calendar.data.Repository
import app.calm.calendar.data.RoomStore
import app.calm.calendar.reminders.ReminderScheduler
import app.calm.calendar.sync.SyncWorker

class CalmApp : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = Repository(this, RoomStore(CalmDatabase.open(this)))
        ReminderScheduler.ensureChannel(this)
        repository.start()
        SyncWorker.schedule(this)
        // Live updates over SSE only while some activity is visible (started).
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = repository.setForeground(true)
            override fun onStop(owner: LifecycleOwner) = repository.setForeground(false)
        })
    }
}
