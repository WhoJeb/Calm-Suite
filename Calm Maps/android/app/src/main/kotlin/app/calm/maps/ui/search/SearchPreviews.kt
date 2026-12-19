package app.calm.maps.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.calm.maps.core.search.Search
import app.calm.maps.data.search.FakeCandidateSource
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import kotlinx.coroutines.runBlocking

/** Mockup 02 as the app draws it: the real engine over the fake source, from Newtown at the previews' clock. */
internal fun previewSearchUi(text: String, filter: SearchFilter = SearchFilter.ALL): SearchUi {
    val engine = PlaceSearch(Search(), FakeCandidateSource())
    val outcome = runBlocking { engine.search(text, FakeCandidateSource.NEWTOWN, PREVIEW_NOW) }
    return SearchUi.of(outcome, SearchUi.rows(outcome, FakeCandidateSource.NEWTOWN, PREVIEW_NOW), filter, fromMapCentre = false)
}

/** The mockup's keyboard: 262dp, drawn over the sheet. */
private val KEYBOARD = 262.dp

@Composable
private fun SearchPreview(dark: Boolean, text: String) {
    PreviewPhone(dark) {
        SearchSheet(
            ui = previewSearchUi(text),
            field = TextFieldValue(text, TextRange(text.length)),
            onFieldChange = {}, onFilter = {}, onOpen = {}, onFill = {}, onShowAll = {}, onBack = {}, onClear = {}, onDropPin = {},
            sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL)),
            keyboardPadding = Modifier.padding(bottom = KEYBOARD),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(KEYBOARD)
                .background(if (dark) Color(0xFF0E1824) else Color(0xFFDDD6C8)),
        )
    }
}

@Preview(name = "02 Search · dark", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun SearchDarkPreview() = SearchPreview(dark = true, text = FakeCandidateSource.DEMO_QUERY)

@Preview(name = "02 Search · light", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun SearchLightPreview() = SearchPreview(dark = false, text = FakeCandidateSource.DEMO_QUERY)

@Preview(name = "02 Search · no match", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun SearchNoMatchPreview() = SearchPreview(dark = true, text = "12 smth st zzz")
