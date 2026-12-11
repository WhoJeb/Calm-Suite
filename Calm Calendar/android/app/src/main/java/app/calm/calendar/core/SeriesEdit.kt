package app.calm.calendar.core

import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID

enum class Scope { THIS, FOLLOWING, ALL }

class EditError(val kind: String, msg: String) : IllegalArgumentException(msg) {
    companion object {
        fun invalid(msg: String) = EditError("invalid", msg)
        fun notFound(msg: String) = EditError("not_found", msg)
    }
}

/** A change of the repeat rule; `value` null = "does not repeat". */
data class RuleChange(val value: String?)

/** Fields the user changed in the editor (null = untouched). */
data class EventChanges(
    val title: String? = null,
    val description: String? = null,
    val location: String? = null,
    val calendarId: String? = null,
    val allDay: Boolean? = null,
    val start: String? = null,
    val end: String? = null,
    val timezone: String? = null,
    val rrule: RuleChange? = null,
    val labelIds: List<String>? = null,
    val attendees: List<Attendee>? = null,
    val reminders: List<Reminder>? = null,
) {
    fun isEmpty() = this == EventChanges()
}

/** The effective values of one occurrence (series + its override). */
data class OccurrenceDetail(
    val eventId: String,
    val recurrenceId: String?,
    val calendarId: String,
    val title: String,
    val description: String,
    val location: String,
    val allDay: Boolean,
    val start: String,
    val end: String,
    val timezone: String?,
    val rrule: String?,
    val labelIds: List<String>,
    val attendees: List<Attendee>,
    val reminders: List<Reminder>,
    val isRecurring: Boolean,
    val isFirst: Boolean,
    val overridden: Boolean,
)

/**
 * Series edit: what "edit / delete this occurrence with scope this, following
 * or all" means, as writer ops. Pure: input is the series, its live overrides
 * and the request. Mirrors the Mac app's series_edit.rs and is checked against
 * shared/test-vectors/series-edits.json.
 */
object SeriesEdit {
    data class Plan(val ops: List<Writer.Op>, val eventId: String)

    private data class Target(val rid: String, val x: LocalDateTime, val ov: Override?)

    var newId: () -> String = { UUID.randomUUID().toString() }

    private fun p(s: String) = Time.parseLocal(s)
    private fun fmt(n: LocalDateTime, allDay: Boolean) = Time.formatNaive(n, allDay)

    fun generator(e: Event): Recurrence.Generator? =
        e.rrule?.let { Recurrence.Generator(it, e.start, e.timezone, e.allDay) }

    fun seriesDuration(e: Event): Duration = Recurrence.seriesDuration(e.start, e.end, e.allDay)

    private fun live(series: Event, overrides: List<Override>) =
        overrides.filter { it.isLive() && it.eventId == series.id }

    private fun findTarget(series: Event, overrides: List<Override>, rid: String?, scope: Scope): Target? {
        if (rid == null) {
            if (scope != Scope.ALL) throw EditError.invalid("scope needs the occurrence's recurrence id")
            return null
        }
        if (series.rrule == null) throw EditError.invalid("event does not repeat")
        val canon = runCatching { Time.canonical(rid, series.allDay) }.getOrElse { throw EditError.invalid("'$rid' is not a recurrence id") }
        val x = p(canon)
        val ov = live(series, overrides).firstOrNull { it.recurrenceId == canon }
        val generated = generator(series)?.generates(x) ?: false
        val exdated = series.exdates.any { runCatching { Time.canonical(it, series.allDay) }.getOrNull() == canon }
        if (!generated || exdated) throw EditError.notFound("event ${series.id} has no occurrence at $canon")
        return Target(canon, x, ov)
    }

    // -----------------------------------------------------------------------
    // Effective values
    // -----------------------------------------------------------------------

    fun detail(e: Event, ov: Override?, recurrenceId: String?): OccurrenceDetail {
        val allDay = ov?.allDay ?: e.allDay
        val timezone = if (allDay) null else (ov?.timezone ?: e.timezone)
        val (start, end) = if (recurrenceId == null) {
            e.start to e.end
        } else {
            val dur = seriesDuration(e)
            val s = p(ov?.start ?: recurrenceId)
            var en = ov?.end?.let { p(it) } ?: s.plus(dur)
            if (allDay) en = Time.exclusiveAllDayEnd(s.toLocalDate(), en.toLocalDate()).atStartOfDay()
            fmt(s, allDay) to fmt(if (en.isBefore(s)) s else en, allDay)
        }
        val isFirst = if (recurrenceId != null) (generator(e)?.countBefore(p(recurrenceId)) ?: 0) == 0 else true
        return OccurrenceDetail(
            eventId = e.id, recurrenceId = recurrenceId,
            calendarId = ov?.calendarId ?: e.calendarId, title = ov?.title ?: e.title,
            description = ov?.description ?: e.description, location = ov?.location ?: e.location,
            allDay = allDay, start = start, end = end, timezone = timezone, rrule = e.rrule,
            labelIds = ov?.labelIds ?: e.labelIds, attendees = ov?.attendees ?: e.attendees,
            reminders = ov?.reminders ?: e.reminders, isRecurring = e.rrule != null, isFirst = isFirst,
            overridden = ov != null,
        )
    }

    // -----------------------------------------------------------------------
    // Validation and normalisation
    // -----------------------------------------------------------------------

    fun validateSeries(e: Event) {
        if (e.calendarId.isBlank()) throw EditError.invalid("calendar is missing")
        val s = p(e.start)
        val en = p(e.end)
        if (e.allDay) {
            if (e.timezone != null || e.start.length != 10 || e.end.length != 10) throw EditError.invalid("all-day events store dates only")
            if (!en.isAfter(s)) throw EditError.invalid("an all-day event's end must be after its start")
        } else {
            runCatching { Time.parseZone(e.timezone ?: "") }.getOrElse { throw EditError.invalid("unknown time zone") }
            if (en.isBefore(s)) throw EditError.invalid("event ends before it starts")
        }
        e.rrule?.let {
            try { Recurrence.validate(it, e.start, e.timezone, e.allDay) } catch (x: Exception) { throw EditError.invalid(x.message ?: "bad rule") }
        }
    }

    private fun cleanRule(r: String?): String? = r?.trim()?.removePrefix("RRULE:")?.takeIf { it.isNotEmpty() }

    /** Tidy a new event into a valid series row. */
    fun prepareNew(e: Event): Event {
        val start = p(e.start)
        var end = p(e.end)
        if (e.allDay) end = Time.exclusiveAllDayEnd(start.toLocalDate(), end.toLocalDate()).atStartOfDay()
        val title = e.title.trim()
        val out = e.copy(
            title = title.ifEmpty { "Untitled" },
            start = fmt(start, e.allDay), end = fmt(end, e.allDay),
            timezone = if (e.allDay) null else (e.timezone ?: "UTC"),
            rrule = cleanRule(e.rrule),
            reminders = e.reminders.distinct().sorted(),
            attendees = e.attendees.filter { it.name.isNotBlank() || it.email.isNotBlank() },
        )
        validateSeries(out)
        return out
    }

    private fun normalize(changes: EventChanges, eff: OccurrenceDetail): Pair<EventChanges, OccurrenceDetail> {
        var c = changes
        val allDay = c.allDay ?: eff.allDay
        c.title?.let { c = c.copy(title = it.trim().ifEmpty { "Untitled" }) }
        c.calendarId?.let { if (it.isBlank()) throw EditError.invalid("calendar is missing") }
        val start = runCatching { Time.canonical(c.start ?: eff.start, allDay) }.getOrElse { throw EditError.invalid("bad start") }
        var end = runCatching { Time.canonical(c.end ?: eff.end, allDay) }.getOrElse { throw EditError.invalid("bad end") }
        if (allDay) {
            end = Time.formatDate(Time.exclusiveAllDayEnd(Time.parseDate(start), Time.parseDate(end)))
        } else if (p(end).isBefore(p(start))) {
            throw EditError.invalid("event ends before it starts")
        }
        c = c.copy(start = start, end = end)
        c.timezone?.let { runCatching { Time.parseZone(it) }.getOrElse { throw EditError.invalid("unknown time zone") } }
        c = c.copy(timezone = if (allDay) null else (c.timezone ?: eff.timezone ?: "UTC"))
        c.rrule?.let { c = c.copy(rrule = RuleChange(cleanRule(it.value))) }
        c.reminders?.let { c = c.copy(reminders = it.distinct().sorted()) }
        c.attendees?.let { c = c.copy(attendees = it.filter { a -> a.name.isNotBlank() || a.email.isNotBlank() }) }

        // Drop what does not change.
        c = c.copy(
            title = c.title.takeIf { it != eff.title },
            description = c.description.takeIf { it != eff.description },
            location = c.location.takeIf { it != eff.location },
            calendarId = c.calendarId.takeIf { it != eff.calendarId },
            allDay = c.allDay.takeIf { it != eff.allDay },
            start = c.start.takeIf { it != eff.start },
            end = c.end.takeIf { it != eff.end },
            timezone = c.timezone.takeIf { it != eff.timezone },
            rrule = c.rrule.takeIf { it?.value != eff.rrule },
            labelIds = c.labelIds.takeIf { it != eff.labelIds },
            attendees = c.attendees.takeIf { it != eff.attendees },
            reminders = c.reminders.takeIf { it != eff.reminders },
        )
        var after = eff.copy(
            title = c.title ?: eff.title, description = c.description ?: eff.description,
            location = c.location ?: eff.location, calendarId = c.calendarId ?: eff.calendarId,
            allDay = c.allDay ?: eff.allDay, start = c.start ?: eff.start, end = c.end ?: eff.end,
            rrule = if (c.rrule != null) c.rrule!!.value else eff.rrule,
            labelIds = c.labelIds ?: eff.labelIds, attendees = c.attendees ?: eff.attendees,
            reminders = c.reminders ?: eff.reminders,
        )
        if (c.timezone != null || allDay) after = after.copy(timezone = if (allDay) null else c.timezone)
        if (!allDay && after.timezone == null) after = after.copy(timezone = "UTC")
        return c to after
    }

    private fun putChanges(o: Override, c: EventChanges, after: OccurrenceDetail): Override {
        var n = o.copy(
            title = c.title ?: o.title, description = c.description ?: o.description,
            location = c.location ?: o.location, calendarId = c.calendarId ?: o.calendarId,
            labelIds = c.labelIds ?: o.labelIds, attendees = c.attendees ?: o.attendees,
            reminders = c.reminders ?: o.reminders,
        )
        if (c.allDay != null || c.start != null || c.end != null || c.timezone != null) {
            n = n.copy(allDay = after.allDay, timezone = after.timezone, start = after.start, end = after.end)
        }
        return n
    }

    /** Clear every override field equal to what it would inherit from [series]. */
    private fun normalizeOverride(o: Override, series: Event): Override {
        var n = o.copy(
            title = o.title.takeIf { it != series.title },
            description = o.description.takeIf { it != series.description },
            location = o.location.takeIf { it != series.location },
            calendarId = o.calendarId.takeIf { it != series.calendarId },
            labelIds = o.labelIds.takeIf { it != series.labelIds },
            attendees = o.attendees.takeIf { it != series.attendees },
            reminders = o.reminders.takeIf { it != series.reminders },
            allDay = o.allDay.takeIf { it != series.allDay },
        )
        val allDay = n.allDay ?: series.allDay
        if (allDay || n.timezone == series.timezone) n = n.copy(timezone = null)
        if (n.allDay == null) {
            val start = p(n.start ?: n.recurrenceId)
            val inheritedEnd = fmt(start.plus(seriesDuration(series)), allDay)
            if (n.start == n.recurrenceId) n = n.copy(start = null)
            if (n.end == inheritedEnd) n = n.copy(end = null)
        }
        return n
    }

    // -----------------------------------------------------------------------
    // Edits
    // -----------------------------------------------------------------------

    /** Plan an edit. [rid] null = the series itself (or a one-off event). */
    fun planEdit(series: Event, overrides: List<Override>, rid: String?, scope: Scope, changes: EventChanges): Plan {
        val t = findTarget(series, overrides, rid, scope)
        val eff = detail(series, t?.ov, t?.rid)
        val (c, after) = normalize(changes, eff)
        if (c.isEmpty()) return Plan(emptyList(), series.id)
        val ovs = live(series, overrides)
        return when {
            scope == Scope.THIS && t != null -> planThis(series, t, c, after)
            scope == Scope.FOLLOWING && t != null -> {
                val k = generator(series)?.countBefore(t.x) ?: 0
                if (k == 0) planAll(series, ovs, t, c, eff, after) else planFollowing(series, ovs, t, k, c, eff, after)
            }
            else -> planAll(series, ovs, t, c, eff, after)
        }
    }

    private fun planThis(series: Event, t: Target, c: EventChanges, after: OccurrenceDetail): Plan {
        if (c.rrule != null) throw EditError.invalid("the repeat rule can only change for following or all events")
        var o = t.ov ?: Override(id = newId(), eventId = series.id, recurrenceId = t.rid)
        o = normalizeOverride(putChanges(o, c, after), series)
        val ops = when {
            t.ov != null && o.isEmpty() -> listOf(Writer.Op.Delete(EntityKind.OVERRIDE, t.ov.id))
            t.ov == null && o.isEmpty() -> emptyList()
            else -> listOf(Writer.Op.Put(o))
        }
        return Plan(ops, series.id)
    }

    private class Rewritten(val series: Event, val overrides: List<Pair<Override, Override?>>)

    private fun rewriteSeries(series: Event, ovs: List<Override>, t: Target?, c: EventChanges, eff: OccurrenceDetail, after: OccurrenceDetail): Rewritten {
        var s = series.copy(
            title = c.title ?: series.title, description = c.description ?: series.description,
            location = c.location ?: series.location, calendarId = c.calendarId ?: series.calendarId,
            labelIds = c.labelIds ?: series.labelIds, attendees = c.attendees ?: series.attendees,
            reminders = c.reminders ?: series.reminders,
        )
        val allDay = c.allDay ?: series.allDay
        s = s.copy(allDay = allDay, timezone = if (allDay) null else (c.timezone ?: series.timezone ?: after.timezone))

        if (c.rrule != null && c.rrule.value == null) {
            s = s.copy(rrule = null, exdates = emptyList(), start = after.start, end = after.end)
            validateSeries(s)
            return Rewritten(s, ovs.map { it to null })
        }

        val oldStart = p(series.start)
        val delta = if (c.start != null) Duration.between(p(eff.start), p(c.start)) else Duration.ZERO
        var start = oldStart.plus(delta)
        if (allDay) start = start.toLocalDate().atStartOfDay()
        var duration = if (c.start != null || c.end != null || c.allDay != null) {
            Duration.between(p(after.start), p(after.end))
        } else seriesDuration(series)
        duration = if (allDay) maxOf(duration, Duration.ofDays(1)) else maxOf(duration, Duration.ZERO)

        val newRule: String? = when {
            c.rrule?.value != null -> {
                val explicit = Recurrence.explicitRule(c.rrule.value, p(after.start).toLocalDate())
                val g = Recurrence.Generator(explicit, fmt(start, allDay), s.timezone, allDay)
                start = g.firstOnOrAfter(start) ?: throw EditError.invalid("the new repeat rule has no occurrences")
                c.rrule.value
            }
            series.rrule != null -> Recurrence.shiftRule(series.rrule, oldStart, start, s.timezone, allDay)
            else -> null
        }
        s = s.copy(rrule = newRule, start = fmt(start, allDay), end = fmt(start.plus(duration), allDay))
        validateSeries(s)
        val shift = Duration.between(oldStart, start)
        val g = generator(s)
        fun generates(n: LocalDateTime) = g?.generates(n) ?: false

        val exdates = ArrayList<String>()
        for (ex in series.exdates) {
            val n = p(fmt(p(ex).plus(shift), allDay))
            val f = fmt(n, allDay)
            if (generates(n) && f !in exdates) exdates.add(f)
        }
        s = s.copy(exdates = exdates)

        val out = ovs.map { o ->
            val nRid = p(fmt(p(o.recurrenceId).plus(shift), allDay))
            var n = o.copy(eventId = s.id, recurrenceId = fmt(nRid, allDay))
            if (allDay != series.allDay) n = n.copy(start = null, end = null, allDay = null, timezone = null)
            if (t != null && t.rid == o.recurrenceId) n = putChanges(n, c, after)
            n = normalizeOverride(n, s)
            val keep = generates(nRid) && !n.isEmpty()
            o to (if (keep) n else null)
        }
        return Rewritten(s, out)
    }

    private fun overrideOps(r: Rewritten): List<Writer.Op> = r.overrides.map { (old, new) ->
        if (new == null) Writer.Op.Delete(EntityKind.OVERRIDE, old.id) else Writer.Op.Put(new)
    }

    private fun planAll(series: Event, ovs: List<Override>, t: Target?, c: EventChanges, eff: OccurrenceDetail, after: OccurrenceDetail): Plan {
        val r = rewriteSeries(series, ovs, t, c, eff, after)
        return Plan(listOf(Writer.Op.Put(r.series)) + overrideOps(r), series.id)
    }

    private data class Split(val old: Event, val rest: Event, val restOvs: List<Override>)

    private fun split(series: Event, ovs: List<Override>, t: Target, k: Int): Split {
        val rule = series.rrule ?: ""
        val allDay = series.allDay
        fun before(s: String) = runCatching { p(s).isBefore(t.x) }.getOrDefault(true)
        val old = series.copy(
            rrule = Recurrence.endBefore(rule, t.x, k, allDay),
            exdates = series.exdates.filter { before(it) },
        )
        validateSeries(old)
        val rest = series.copy(
            id = newId(), meta = Meta(),
            start = t.rid, end = fmt(t.x.plus(seriesDuration(series)), allDay),
            rrule = Recurrence.restFrom(rule, k),
            exdates = series.exdates.filter { !before(it) },
        )
        return Split(old, rest, ovs.filter { !before(it.recurrenceId) })
    }

    private fun planFollowing(series: Event, ovs: List<Override>, t: Target, k: Int, c: EventChanges, eff: OccurrenceDetail, after: OccurrenceDetail): Plan {
        val sp = split(series, ovs, t, k)
        val r = rewriteSeries(sp.rest, sp.restOvs, t, c, eff, after)
        val ops = listOf(Writer.Op.Put(sp.old), Writer.Op.Put(r.series)) + overrideOps(r)
        return Plan(ops, r.series.id)
    }

    // -----------------------------------------------------------------------
    // Deletes
    // -----------------------------------------------------------------------

    fun planDelete(series: Event, overrides: List<Override>, rid: String?, scope: Scope): Plan {
        val t = findTarget(series, overrides, rid, scope)
        val deleteAll = Plan(listOf(Writer.Op.Delete(EntityKind.EVENT, series.id)), series.id)
        if (t == null) return deleteAll
        return when (scope) {
            Scope.ALL -> deleteAll
            Scope.THIS -> {
                val ops = mutableListOf<Writer.Op>(Writer.Op.Put(series.copy(exdates = series.exdates + t.rid)))
                t.ov?.let { ops += Writer.Op.Delete(EntityKind.OVERRIDE, it.id) }
                Plan(ops, series.id)
            }
            Scope.FOLLOWING -> {
                val k = generator(series)?.countBefore(t.x) ?: 0
                if (k == 0) return deleteAll
                val sp = split(series, live(series, overrides), t, k)
                Plan(listOf(Writer.Op.Put(sp.old)) + sp.restOvs.map { Writer.Op.Delete(EntityKind.OVERRIDE, it.id) }, series.id)
            }
        }
    }
}
