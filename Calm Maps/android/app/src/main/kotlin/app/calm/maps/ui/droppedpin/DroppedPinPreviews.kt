package app.calm.maps.ui.droppedpin

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.calm.maps.core.search.Search
import app.calm.maps.data.search.FakeCandidateSource
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.ui.components.SheetDefaults
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.search.PreviewPhone
import kotlinx.coroutines.runBlocking

/** Mockup 04's "you": 1.1 km west of the pin, so the card reads "1.1 km E". */
private val PREVIEW_YOU = FakeCandidateSource.offset(FakeCandidateSource.DROPPED_PIN, 0.0, -1100.0)

@Composable
private fun DroppedPinPreview(dark: Boolean) {
    val pin = FakeCandidateSource.DROPPED_PIN
    val nearest = runBlocking { PlaceSearch(Search(), FakeCandidateSource()).nearestAddress(pin) }
    PreviewPhone(dark) {
        DroppedPin(
            ui = DroppedPinUi.of(pin, nearest, PREVIEW_YOU),
            sheet = rememberSheetState(SheetHeight.PEEK, setOf(SheetHeight.PEEK, SheetHeight.HALF)),
            // The map centres the pin above the card: half of 892 − 260.
            pinAt = DpOffset(206.dp, (892.dp - SheetDefaults.PeekHeight) / 2),
            showHint = true,
            onBack = {}, onClose = {}, onDirections = {}, onSave = {}, onShare = {}, onCopy = {},
        )
    }
}

@Preview(name = "04 Dropped pin · dark", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun DroppedPinDarkPreview() = DroppedPinPreview(dark = true)

@Preview(name = "04 Dropped pin · light", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun DroppedPinLightPreview() = DroppedPinPreview(dark = false)
