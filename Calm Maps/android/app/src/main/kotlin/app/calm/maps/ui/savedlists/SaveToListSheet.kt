package app.calm.maps.ui.savedlists

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.calm.maps.core.place.Place
import app.calm.maps.data.places.withPlaces
import app.calm.maps.ui.LocalAppContainer
import kotlinx.coroutines.launch

/**
 * The [ListPickerSheet] for [place], saving through the app's repository: "Make list" adds the list and ticks the
 * place into it; Done saves the place as picked (storing it if it wasn't) and hands back the stored place. Back
 * closes the picker without saving.
 */
@Composable
fun SaveToListSheet(
    place: Place,
    title: String,
    state: ListPickerState,
    onState: (ListPickerState) -> Unit,
    onSaved: (Place) -> Unit,
    onDismiss: () -> Unit,
    focusLabel: Boolean = false,
) {
    val repository = LocalAppContainer.current.savedPlaces
    val scope = rememberCoroutineScope()
    val lists by repository.lists.collectAsState(initial = emptyList())
    val places by repository.places.collectAsState(initial = emptyList())
    val home by repository.home.collectAsState(initial = null)
    val work by repository.work.collectAsState(initial = null)
    val all = remember(lists, places) { withPlaces(lists, places) }
    val latest by rememberUpdatedState(state)
    val change by rememberUpdatedState(onState)
    BackHandler(onBack = onDismiss)

    ListPickerSheet(
        title = title,
        lists = all,
        state = state,
        onState = onState,
        onCreateList = { draft ->
            scope.launch {
                val list = repository.addList(draft.name, draft.colour, draft.icon)
                change(latest.created(list))
            }
        },
        onDone = {
            val choice = state.choice(lists)
            scope.launch { onSaved(repository.save(place, choice)) }
        },
        onDismiss = onDismiss,
        focusLabel = focusLabel,
        homeLine = roleLine(home, place),
        workLine = roleLine(work, place),
    )
}
