package app.calm.maps.ui.savedlists

import app.calm.maps.core.place.Place
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.SaveChoice
import app.calm.maps.data.places.SavedList
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.places.StoredPlaces

/** A list being made inside the picker (or from Saved lists' "New list"), or edited: its name, colour and icon. */
data class NewListDraft(
    val name: String = "",
    val colour: ListColour = ListColour.ROSE,
    val icon: ListIcon = ListIcon.HEART,
) {
    val canCreate: Boolean get() = name.isNotBlank()

    companion object {
        /**
         * A fresh draft with the colour fewest of [existing] lists use (the first of those in the palette's order), so
         * new lists look different from the old ones on the map, and the icon fewest use.
         */
        fun next(existing: List<SavedList>): NewListDraft = NewListDraft(
            colour = ListColour.entries.minBy { c -> existing.count { it.colour == c } },
            icon = PICKABLE_ICONS.minBy { i -> existing.count { it.icon == i } },
        )

        /** [list] as it is now, to rename it or give it another colour and icon. */
        fun of(list: SavedList): NewListDraft = NewListDraft(list.name, list.colour, list.icon)

        /** The icons a list can take (Home's house belongs to Home, so it isn't offered). */
        val PICKABLE_ICONS: List<ListIcon> = ListIcon.entries - ListIcon.HOME
    }
}

/**
 * The list picker's state for one place: its label and note, the lists it is ticked into, Home and Work, and a new
 * list being made inline. Pure, so the rules are tested without a screen; [choice] is what Done saves.
 */
data class ListPickerState(
    val label: String = "",
    val note: String = "",
    val lists: Set<String> = emptySet(),
    val home: Boolean = false,
    val work: Boolean = false,
    val draft: NewListDraft? = null,
) {
    fun toggle(listId: String) = copy(lists = if (listId in lists) lists - listId else lists + listId)

    fun toggleHome() = copy(home = !home)

    fun toggleWork() = copy(work = !work)

    /** Opens the inline "New list" form. */
    fun startNewList(existing: List<SavedList>) = copy(draft = NewListDraft.next(existing))

    fun editDraft(draft: NewListDraft) = copy(draft = draft)

    fun cancelNewList() = copy(draft = null)

    /** The new list exists now: close the form and tick the place into it. */
    fun created(list: SavedList) = copy(draft = null, lists = lists + list.id)

    /** Ticked into anything, or labelled or noted: Done keeps it as a saved place. */
    val keepsPlace: Boolean
        get() = lists.isNotEmpty() || home || work || label.isNotBlank() || note.isNotBlank()

    /** What Done saves. Lists that no longer exist are dropped. */
    fun choice(existing: List<SavedList>): SaveChoice = SaveChoice(
        label = label.trim().ifEmpty { null },
        note = note.trim().ifEmpty { null },
        lists = lists intersect existing.map { it.id }.toSet(),
        home = home,
        work = work,
    )

    companion object {
        /**
         * The picker as it opens on [place]. A Home or Work place's label is the role's own name, so the field starts
         * empty rather than saying "Home" back.
         */
        fun of(place: Place, isHome: Boolean, isWork: Boolean): ListPickerState {
            val roleLabel = (isHome && place.label == SavedPlacesRepository.HOME_LABEL) ||
                (isWork && place.label == SavedPlacesRepository.WORK_LABEL)
            return ListPickerState(
                label = if (roleLabel) "" else place.label.orEmpty(),
                note = place.note.orEmpty(),
                lists = place.lists,
                home = isHome,
                work = isWork,
            )
        }
    }
}

/**
 * The subtitle under Home (or Work) in the picker for [place]: which place it would take the role from, when another
 * place holds it ([current]); else the row's usual line (ADR 0006 amendment 2026-12-20 (2)).
 */
fun roleLine(current: Place?, place: Place): String {
    if (current == null || StoredPlaces.match(listOf(current), place) != null) return ROLE_LINE
    return "Replaces " + (plainName(current) ?: "a pin")
}

internal const val ROLE_LINE = "One place, one tap from the map"

/** "Save" or "Saved" on a card's Save button. */
fun isSaved(place: Place, isHome: Boolean, isWork: Boolean): Boolean = place.isOwn || isHome || isWork
