package app.calm.maps.data.parking

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.calm.maps.CalmMapsApplication

/**
 * The phone left a Bluetooth device: if it is the car the user picked and the setting is on, the car's spot is saved
 * at the phone's last known position (spec "Remember where I parked"). No location is asked for: it uses only what
 * the phone already knows, and nothing tracks in the background.
 *
 * The receiver is switched off in the manifest and only switched on while the setting is on ([setEnabled]), so the
 * app isn't woken by every Bluetooth disconnect.
 */
class CarBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_DISCONNECTED) return
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val parking = Parking.get(context)
        if (!ParkingRules.savesOnDisconnect(parking.bluetooth.value, device.address)) return
        val location = (context.applicationContext as CalmMapsApplication).container.location
        val fix = location.lastKnown(maxAgeMillis = LAST_KNOWN_MAX_AGE_MILLIS) ?: return
        val pending = goAsync()
        parking.saveFromBluetooth(fix.position).invokeOnCompletion { pending.finish() }
    }

    companion object {
        /** A last known position older than this is too stale to mark where the car is. */
        const val LAST_KNOWN_MAX_AGE_MILLIS = 10 * 60_000L

        /** Switches the receiver on or off with the setting. */
        fun setEnabled(context: Context, enabled: Boolean) {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, CarBluetoothReceiver::class.java),
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
