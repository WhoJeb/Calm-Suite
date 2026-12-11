package app.calm.notes.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.calm.notes.core.NotesStore
import app.calm.notes.core.NotesTest
import app.calm.notes.core.WriterTest
import app.calm.notes.sync.SyncEngineTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/*
 * The same outbox, notes and sync tests as on the in-memory store, run against
 * the real Room/SQLite store (RoomStore) inside Robolectric: proves the SQL
 * (outbox upsert keeping its place, FTS search, generic row columns) behaves
 * like the reference MemoryStore.
 */

private fun roomStore(): NotesStore = RoomStore(
    Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), NotesDatabase::class.java)
        .allowMainThreadQueries() // tests only: the app runs every query on Dispatchers.IO
        .build(),
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class) // not CalmApp: no WorkManager here
class RoomWriterTest : WriterTest() {
    override fun newStore() = roomStore()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class) // not CalmApp: no WorkManager here
class RoomNotesTest : NotesTest() {
    override fun newStore() = roomStore()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class) // not CalmApp: no WorkManager here
class RoomSyncEngineTest : SyncEngineTest() {
    override fun newStore() = roomStore()
}
