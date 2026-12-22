package app.calm.maps.ui.placecard

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.calm.maps.core.place.Place
import app.calm.maps.data.search.FakeCandidateSource
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.search.PREVIEW_NOW
import app.calm.maps.ui.search.PreviewPhone

@Composable
private fun PlaceCardPreview(dark: Boolean, place: Place = FakeCandidateSource.MARLOWE_AND_FINCH, driveTime: String? = "4 min") {
    PreviewPhone(dark) {
        PlaceCard(
            // The mockup's "4 min" stands in for the typical drive time routing will give.
            ui = PlaceCardUi.of(place, FakeCandidateSource.NEWTOWN, PREVIEW_NOW, driveTime = driveTime),
            sheet = rememberSheetState(SheetHeight.HALF, SheetHeight.entries.toSet()),
            onBack = {}, onClose = {}, onDirections = {}, onSave = {}, onShare = {}, onCall = {}, onWeb = {}, onSuggestFix = {},
        )
    }
}

@Preview(name = "03 Place card · dark", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun PlaceCardDarkPreview() = PlaceCardPreview(dark = true)

@Preview(name = "03 Place card · light", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun PlaceCardLightPreview() = PlaceCardPreview(dark = false)

@Preview(name = "03 Place card · address, no route yet", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun PlaceCardAddressPreview() =
    PlaceCardPreview(dark = true, place = FakeCandidateSource.SEEDS.first { it.address.locality == "Marrickville" }, driveTime = null)
