package app.calm.maps.ui.placecard

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.links.ShareLink
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.parking.BluetoothParking
import app.calm.maps.data.parking.ParkedBy
import app.calm.maps.data.parking.ParkedCar
import app.calm.maps.data.parking.Parking
import app.calm.maps.data.search.LocalLocationProvider
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.Hairline
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.components.Toggle
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.routepreview.RoutePreviewIcons
import app.calm.maps.ui.search.belowStatusBar
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The parked car's place card (spec "Remember where I parked"). Not in the mockups: built from mockup 03's parts
 * (eyebrow, title, the peach button, outlined actions, detail rows, the toggle row from mockup 07). It has a note
 * ("Level 3, bay 35"), an optional photo from the system camera, Walk there (the route preview in walk mode),
 * Share and Clear, and the optional "Save when the phone leaves my car's Bluetooth" setting. Closes itself once the
 * spot is cleared.
 */
@Composable
internal fun CarCardScreen(place: Place, navigator: Navigator) {
    val map = LocalMapController.current
    val container = LocalAppContainer.current
    val location = LocalLocationProvider.current
    val context = LocalContext.current
    val parking = remember { Parking.get(context) }
    val peach = M.colors.accent

    val stored by parking.repository.car.collectAsState(initial = PLACEHOLDER)
    // Cleared (here, or the next drive): nothing left to show.
    LaunchedEffect(stored) { if (stored == null) navigator.back() }
    val car = stored.takeUnless { it === PLACEHOLDER } ?: ParkedCar(place.point, place.note, null, container.clock.instant(), ParkedBy.DRIVE_END)
    val bluetooth by parking.bluetooth.collectAsState()

    val origin = remember { location.lastKnown() }
    val sheet = rememberSheetState(SheetHeight.HALF, SheetHeight.entries.toSet())
    var insetsSet by remember { mutableStateOf(false) }
    LaunchedEffect(car.point) { map.setPins(PinGroups.SELECTED, listOf(MapPin("car", car.point, peach))) }
    LaunchedEffect(car.point, insetsSet) {
        if (insetsSet) map.moveTo(car.point, zoom = maxOf(map.camera.value.zoom, CAR_ZOOM))
    }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setPins(PinGroups.SELECTED, emptyList()) } }

    // The photo: the system camera writes into files/parking/ through the FileProvider (no camera permission).
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        pendingPhoto?.let { parking.photoTaken(it, taken) }
        pendingPhoto = null
    }
    val photo = parking.repository.photoFile(car)
    val bitmap by produceState<ImageBitmap?>(null, photo?.path) { value = photo?.let { decodeThumbnail(it) } }

    // Bluetooth: the permission is asked for only when the setting is turned on, then the car is picked.
    var picking by remember { mutableStateOf(false) }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) picking = true
    }

    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        BackButton({ navigator.back() }, Modifier.belowStatusBar(12.dp).padding(start = 16.dp))
        CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)); insetsSet = true }) {
            CarCardContent(
                car = car,
                saved = CarCardText.saved(car, container.clock.instant(), container.clock.zone, DateFormat.is24HourFormat(context), bluetooth.deviceName),
                away = origin?.let { ResultLineFormatter.distance(Geo.distanceMetres(it, car.point)) + " from you" },
                photo = bitmap,
                bluetooth = bluetooth,
                onClose = { navigator.home() },
                onWalk = { navigator.open(app.calm.maps.ui.Screen.RoutePreview(Trip(listOf(Stop(car.asPlace())), mode = TravelMode.WALKING))) },
                onPhoto = {
                    val file = parking.repository.newPhotoFile()
                    pendingPhoto = file.name
                    try {
                        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                    } catch (_: ActivityNotFoundException) {
                        pendingPhoto = null
                    }
                },
                onOpenPhoto = { photo?.let { openPhoto(context, it) } },
                onShare = {
                    val link = ShareLink.build(car.point, ParkedCar.NAME)
                    context.launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link.text), null))
                },
                onClear = { parking.clear() },
                onNote = parking::saveNote,
                onBluetooth = { on ->
                    when {
                        !on -> parking.setBluetooth(bluetooth.copy(enabled = false))
                        hasBluetoothPermission(context) -> picking = true
                        else -> askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    }
                },
                onPickCar = { if (hasBluetoothPermission(context)) picking = true else askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT) },
            )
        }
    }
    if (picking) {
        CarPicker(
            devices = remember { pairedDevices(context) },
            onPick = { (address, name) ->
                parking.setBluetooth(BluetoothParking(enabled = true, deviceAddress = address, deviceName = name))
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

/** Stands in for the stored car until Room has answered (so a cleared spot can be told from one not yet read). */
private val PLACEHOLDER = ParkedCar(app.calm.maps.core.geo.LatLng(0.0, 0.0), null, null, java.time.Instant.EPOCH, ParkedBy.DRIVE_END)

private const val CAR_ZOOM = 16.5

@Composable
private fun CarCardContent(
    car: ParkedCar,
    saved: String,
    away: String?,
    photo: ImageBitmap?,
    bluetooth: BluetoothParking,
    onClose: () -> Unit,
    onWalk: () -> Unit,
    onPhoto: () -> Unit,
    onOpenPhoto: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
    onNote: (String) -> Unit,
    onBluetooth: (Boolean) -> Unit,
    onPickCar: () -> Unit,
) {
    val c = M.colors
    // The note is typed here and saved as it changes; a newly saved spot starts with an empty one.
    var note by remember(car.savedAt) { mutableStateOf(car.note.orEmpty()) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("YOUR CAR", style = M.type.eyebrow, maxLines = 1)
                Text(ParkedCar.NAME, style = M.type.title, modifier = Modifier.padding(top = 5.dp))
                Text(saved, style = text(14.5f, FontWeight.Normal, c.ink), modifier = Modifier.padding(top = 6.dp))
                if (away != null) Text(away, style = text(13.5f, FontWeight.Normal, c.ink2), modifier = Modifier.padding(top = 4.dp))
            }
            SheetCloseButton(onClose)
        }
        PrimaryButton("Walk there", onWalk, Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), icon = RoutePreviewIcons.Walk)
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedAction(if (photo != null) "Retake" else "Photo", MoreIcons.Camera, onPhoto, Modifier.weight(1f))
            OutlinedAction("Share", CalmIcons.Share, onShare, Modifier.weight(1f))
            OutlinedAction("Clear", CalmIcons.Close, onClear, Modifier.weight(1f))
        }
        // The note: `Level 3, bay 35`.
        NoteField(note, { note = it; onNote(it) }, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp))
        if (photo != null) {
            Image(
                photo, "Photo of where the car is parked",
                contentScale = ContentScale.Crop,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp).fillMaxWidth().height(140.dp)
                    .clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpenPhoto),
            )
        }
        Hairline(Modifier.padding(top = 16.dp))
        // `.lrow` with a toggle, as on the layers sheet: the optional Bluetooth save.
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Tile(BluetoothIcon)
            Column(Modifier.weight(1f).clickable(enabled = bluetooth.enabled, onClick = onPickCar)) {
                Text("Save when the phone leaves my car\u2019s Bluetooth", style = text(14.5f, FontWeight.SemiBold, c.ink))
                val line = when {
                    bluetooth.enabled && bluetooth.deviceName != null -> "${bluetooth.deviceName} \u00B7 tap to change"
                    bluetooth.enabled -> "Pick your car"
                    else -> "Off"
                }
                Text(line, style = text(12.5f, FontWeight.Normal, c.ink2), modifier = Modifier.padding(top = 2.dp))
            }
            Toggle(bluetooth.enabled, onBluetooth)
        }
    }
}

@Composable
private fun NoteField(value: String, onValue: (String) -> Unit, modifier: Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(14.dp)
    val style = text(14.5f, FontWeight.Normal, c.ink)
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp).background(c.surface2, shape).border(1.dp, c.hairline, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(CalmIcons.Note, null, tint = c.ink2, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = onValue,
                maxLines = 3,
                textStyle = style,
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            if (value.isEmpty()) Text("Add a note: Level 3, bay 35", style = style.copy(color = c.ink2), maxLines = 1)
        }
    }
}

/** "Which is your car?": the phone's paired Bluetooth devices, by name. */
@Composable
private fun CarPicker(devices: List<Pair<String, String>>, onPick: (Pair<String, String>) -> Unit, onDismiss: () -> Unit) {
    val c = M.colors
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(22.dp)).padding(vertical = 14.dp)) {
            Text("Which is your car?", style = M.type.title.copy(fontSize = 20.sp), modifier = Modifier.padding(horizontal = 22.dp))
            Text(
                "When the phone leaves it, Calm Maps saves where you parked.",
                style = text(13f, FontWeight.Normal, c.ink2),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 8.dp),
            )
            if (devices.isEmpty()) {
                Text(
                    "No paired devices. Pair your car in the phone\u2019s Bluetooth settings first.",
                    style = text(14.5f, FontWeight.Normal, c.ink),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                )
            }
            for (device in devices) {
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(device) }.padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Tile(RoutePreviewIcons.Car)
                    Text(device.second, style = text(15f, FontWeight.SemiBold, c.ink), maxLines = 1)
                }
            }
            Text(
                "Cancel",
                style = text(14f, FontWeight.Bold, c.accent),
                modifier = Modifier.padding(start = 22.dp, top = 8.dp).clickable(onClick = onDismiss).padding(vertical = 6.dp),
            )
        }
    }
}

private fun text(size: Float, weight: FontWeight, color: androidx.compose.ui.graphics.Color) =
    TextStyle(fontFamily = Inter.text, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.25f).sp, color = color)

/** Bluetooth's rune, drawn like the other line icons. */
private val BluetoothIcon = CalmIcons.line("M7,7 L17,17 L12,22 V2 L17,7 L7,17")

private fun hasBluetoothPermission(context: Context) =
    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** The paired devices as (address, name), by name; empty with Bluetooth off or no permission. */
@SuppressLint("MissingPermission")
private fun pairedDevices(context: Context): List<Pair<String, String>> {
    if (!hasBluetoothPermission(context)) return emptyList()
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
    return runCatching { adapter.bondedDevices.orEmpty().map { it.address to (it.name ?: it.address) } }
        .getOrDefault(emptyList())
        .sortedBy { it.second.lowercase() }
}

/** The photo, scaled down to about screen width so a 12 MP picture doesn't fill memory. */
private suspend fun decodeThumbnail(file: File): ImageBitmap? = withContext(Dispatchers.IO) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0) return@withContext null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= THUMB_WIDTH) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

private const val THUMB_WIDTH = 1080

/** Opens the photo full size in the phone's viewer. */
private fun openPhoto(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    context.launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}
