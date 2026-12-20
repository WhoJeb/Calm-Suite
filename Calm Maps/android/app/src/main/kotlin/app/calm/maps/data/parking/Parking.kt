package app.calm.maps.data.parking

import android.content.Context
import app.calm.maps.CalmMapsApplication
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.TravelMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * "Remember where I parked" for the whole app: the [repository] of the one parked car, the optional Bluetooth
 * setting, and the hooks the drive calls as it starts and ends ([ParkingRules] decides). Writes run one at a time,
 * off the main thread, so a drive's start and end never race.
 */
class Parking private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val container = (appContext as CalmMapsApplication).container

    val repository = ParkingRepository(container.database.parkedCar(), container.clock, File(appContext.filesDir, PHOTOS_DIR))

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val bluetoothFlow = MutableStateFlow(readBluetooth())

    /** "Save parking when the phone leaves my car's Bluetooth": off by default. */
    val bluetooth: StateFlow<BluetoothParking> = bluetoothFlow.asStateFlow()

    fun setBluetooth(setting: BluetoothParking) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, setting.enabled)
            .putString(KEY_ADDRESS, setting.deviceAddress)
            .putString(KEY_NAME, setting.deviceName)
            .apply()
        bluetoothFlow.value = setting
        CarBluetoothReceiver.setEnabled(appContext, setting.enabled && setting.deviceAddress != null)
    }

    /** A drive is starting at [start]: if it's away from the car, the car has gone with it, so the spot is let go. */
    fun driveStarted(start: LatLng?, mode: TravelMode, demo: Boolean) {
        scope.launch {
            val car = repository.current() ?: return@launch
            if (ParkingRules.clearsAtStart(car.point, start, mode, demo)) repository.clear()
        }
    }

    /** A drive ended as [end] says: parks the car at the last fix when it ended normally, unless that's at Home. */
    fun driveEnded(end: DriveEnd) {
        if (ParkingRules.spotAtEnd(end) == null) return
        scope.launch {
            val spot = ParkingRules.spotAtEnd(end.copy(home = home())) ?: return@launch
            repository.save(spot, ParkedBy.DRIVE_END)
        }
    }

    /** The car card's note, saved as it is typed. */
    fun saveNote(note: String) {
        scope.launch { repository.setNote(note) }
    }

    /** The camera finished: [fileName] is the car's photo if [taken], else it is thrown away. */
    fun photoTaken(fileName: String, taken: Boolean) {
        scope.launch { if (taken) repository.setPhoto(fileName) else repository.discard(fileName) }
    }

    /** "Clear": forgets the car, its note and its photo. */
    fun clear() {
        scope.launch { repository.clear() }
    }

    /** Parks the car at [point] now (the phone left the car's Bluetooth), unless that's at Home. */
    fun saveFromBluetooth(point: LatLng): Job = scope.launch {
        val spot = ParkingRules.spotOnDisconnect(point, home()) ?: return@launch
        repository.save(spot, ParkedBy.BLUETOOTH)
    }

    /** Where the Home saved place is, if one is set. */
    private suspend fun home(): LatLng? = container.savedPlaces.home.first()?.point

    private fun readBluetooth() = BluetoothParking(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        deviceAddress = prefs.getString(KEY_ADDRESS, null),
        deviceName = prefs.getString(KEY_NAME, null),
    )

    companion object {
        /** Under the app's `files/`; the FileProvider shares only this folder, with the camera app. */
        const val PHOTOS_DIR = "parking"
        private const val PREFS = "parking"
        private const val KEY_ENABLED = "bluetooth.enabled"
        private const val KEY_ADDRESS = "bluetooth.address"
        private const val KEY_NAME = "bluetooth.name"

        @Volatile private var shared: Parking? = null

        fun get(context: Context): Parking = shared ?: synchronized(this) {
            shared ?: Parking(context).also { shared = it }
        }
    }
}
