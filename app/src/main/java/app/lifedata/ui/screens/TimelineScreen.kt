package app.lifedata.ui.screens

import app.lifedata.data.addTag
import app.lifedata.data.tagDay
import app.lifedata.data.tagVisit
import app.lifedata.core.TagIds
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.AddTagDialog
import app.lifedata.ui.TagChips
import app.lifedata.ui.Accent
import app.lifedata.ui.Paper
import app.lifedata.ui.Inset
import app.lifedata.ui.Soft
import app.lifedata.ui.More
import androidx.compose.foundation.background
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Journey
import app.lifedata.core.Journeys
import app.lifedata.core.Span
import app.lifedata.core.VisitTimes
import app.lifedata.data.Gap
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.processing.DayProcessor
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.DayMap
import app.lifedata.ui.MapPin
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import java.time.format.DateTimeFormatter

@Composable
fun TimelineScreen(vm: MainViewModel, onPlace: (Long) -> Unit, onTrip: (Long, Long) -> Unit = { _, _ -> }, onJourney: (Long) -> Unit = {}) {
    val day by vm.day.collectAsState()
    val visits by vm.dayVisits.collectAsState()
    val trips by vm.dayTrips.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val allTags by vm.tags.collectAsState()
    fun tagNames(ids: String?) = TagIds.decode(ids).mapNotNull { id -> allTags.firstOrNull { it.id == id }?.name }.takeIf { it.isNotEmpty() }?.joinToString(", ")
    val points by vm.dayPoints.collectAsState()
    var selected by remember { mutableStateOf<VisitEntity?>(null) }
    var picking by remember { mutableStateOf<VisitEntity?>(null) }
    var editingTimes by remember { mutableStateOf<VisitEntity?>(null) }
    var splitting by remember { mutableStateOf<VisitEntity?>(null) }
    var moving by remember { mutableStateOf<VisitEntity?>(null) }
    var mergingSpot by remember { mutableStateOf<VisitEntity?>(null) }
    var mergeInto by remember { mutableStateOf<Pair<app.lifedata.data.PlaceEntity, app.lifedata.data.PlaceEntity>?>(null) }
    var addPlace by remember { mutableStateOf(false) }
    var noting by remember { mutableStateOf<VisitEntity?>(null) }
    var addAt by remember { mutableStateOf<app.lifedata.data.PlaceEntity?>(null) }

    val visitAction by vm.visitAction.collectAsState()
    androidx.compose.runtime.LaunchedEffect(visitAction, visits) {
        val a = visitAction ?: return@LaunchedEffect
        val current = visits.maxByOrNull { it.endMs } ?: return@LaunchedEffect
        // Still showing another day while today's visits load.
        if (current.endMs < vm.startOf(java.time.LocalDate.now(vm.zone))) return@LaunchedEffect
        if (a == "note") noting = current else moving = current
        vm.visitAction.value = null
    }

    val counted by vm.counted.collectAsState()
    fun workedMs(v: VisitEntity) = if (!counted.tree.isWithin(vm.categoryOf(v), app.lifedata.core.CategoryTree.HOME_ID)) 0L
        else counted.working.sumOf { (minOf(it.endMs, v.endMs, vm.startOf(day.plusDays(1))) - maxOf(it.startMs, v.startMs, vm.startOf(day))).coerceAtLeast(0) }
    val gaps by vm.dayGaps.collectAsState()
    var filling by remember { mutableStateOf<Gap?>(null) }

    // Several ways of travelling in a row are one line, in place of the trips and waits it's made of.
    val journeys by vm.dayJourneys.collectAsState()
    val open = remember(day) { androidx.compose.runtime.mutableStateListOf<Long>() }
    val shownIds = trips.map { it.id }.toSet()
    // Its trips can be replaced a moment before it is.
    val joined = journeys.filter { j -> j.hasLegs && j.legs.any { it.tripId in shownIds } }
    val inJourney = joined.flatMap { j -> j.legs.map { it.tripId } }.toSet()
    val waits = joined.flatMap { j -> j.waits.mapNotNull { it.visitId } }.toSet()
    val items: List<Any> = (visits.filter { it.id !in waits } + trips.filter { it.id !in inJourney } + gaps + joined).sortedBy {
        when (it) { is VisitEntity -> it.startMs; is TripEntity -> it.startMs; is Journey -> it.span.startMs; else -> (it as Gap).span.startMs }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        app.lifedata.ui.DayHeader("Timeline", day, java.time.LocalDate.now(vm.zone)) { vm.day.value = it }
        if (day == java.time.LocalDate.now(vm.zone)) app.lifedata.ui.PausedBanner(vm)
        val pins = visits.filter { it.id !in waits }.mapNotNull { v ->
            places.firstOrNull { it.id == v.placeId }?.let { p -> MapPin(p.lat, p.lon, tree.byId[vm.categoryOf(v)]?.colorArgb ?: 0xFF9AA0A6) }
        }
        DayMap(
            // Only draw where you were moving: GPS wobbles while you sit still and would look like wandering.
            route = emptyList(),
            routes = trips.map { t ->
                t.track(points).filter { it.accuracyM <= 100 }.map { it.lat to it.lon } to modeColor(modeOf(t.mode))
            },
            pins = pins,
            modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)),
            fitKey = day,
        )
        val dayTags by remember(day) { vm.dayTags(day) }.collectAsState(initial = emptyList())
        var taggingDay by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (dayTags.isEmpty()) TextButton(onClick = { taggingDay = true }) { Text("Tag this day") }
            TextButton(onClick = { addPlace = true }) { Text("+ Add a missed visit") }
        }
        if (dayTags.isNotEmpty()) TagChips(vm, dayTags, modifier = Modifier.padding(bottom = 8.dp)) { id, add -> vm.repo.tagDay(day, id, add) }
        if (taggingDay) AddTagDialog(vm, allTags, onPick = { id -> taggingDay = false; vm.io { vm.repo.tagDay(day, id, true) } },
            onNew = { name, kind -> taggingDay = false; vm.io { vm.repo.tagDay(day, vm.repo.addTag(name, kind), true) } }, onDismiss = { taggingDay = false })
        if (items.isEmpty()) {
            Text("No visits yet for this day.", color = Quiet)
            TextButton(onClick = { vm.reprocessDay() }) { Text("Re-check recorded points") }
        }
        LazyColumn(Modifier.fillMaxWidth().background(Paper, RoundedCornerShape(16.dp))) {
            items(items) { item ->
                when (item) {
                    is VisitEntity -> {
                        val place = places.firstOrNull { it.id == item.placeId }
                        val color = Fmt.color(tree.byId[vm.categoryOf(item)]?.colorArgb ?: 0xFF9AA0A6)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { selected = item }.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.width(6.dp).height(36.dp).background(color, RoundedCornerShape(3.dp)))
                            Column(Modifier.weight(1f)) {
                                Text(if (place?.isPrivate == true) "${place.name} (private)" else place?.name ?: "Unknown place", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                val dayStart = vm.startOf(day); val dayEnd = vm.startOf(day.plusDays(1))
                                val away = Fmt.placeZone(place?.zone, item.startMs, vm.zone) != null || Fmt.placeZone(place?.zone, item.endMs, vm.zone) != null
                                val from = if (item.startMs < dayStart) "${Fmt.clock(item.startMs, vm.zone)} yesterday" else Fmt.clock(item.startMs, vm.zone)
                                val to = if (item.endMs > dayEnd) "${Fmt.clock(item.endMs, vm.zone)} next day" else Fmt.clock(item.endMs, vm.zone)
                                // Overseas, the clocks there are what you'll remember.
                                Text(if (away) Fmt.clocks(item.startMs, item.endMs, place?.zone, vm.zone) else "$from to $to", color = Quiet, fontSize = 12.5.sp)
                                workedMs(item).takeIf { it >= 60_000 }?.let { Text("Worked from home, ${Fmt.duration(it)}", color = Quiet, fontSize = 12.5.sp) }
                                item.note?.let { Text(it, color = Ink, fontSize = 12.5.sp, maxLines = 1) }
                                tagNames(item.tags)?.let { Text("# $it", color = Accent, fontSize = 12.5.sp, maxLines = 1) }
                                if (place?.area != null) siteOf(item, place, points)?.let { r ->
                                    val zones = app.lifedata.core.SiteBreakdown.decode(place.zones)
                                    val bits = zones.mapNotNull { z -> r.zoneMs[z.name]?.takeIf { it >= 60_000 }?.let { "${z.name} ${Fmt.duration(it)}" } } +
                                        listOfNotNull(
                                            r.elsewhereMs.takeIf { it >= 60_000 && zones.isNotEmpty() }?.let { "away ${Fmt.duration(it)}" },
                                            r.walks.takeIf { it.isNotEmpty() }?.let { "walked ${Fmt.distance(r.walkM)}" },
                                        )
                                    if (bits.isNotEmpty()) Text(bits.joinToString(" · "), color = Fmt.color(0xFF2E9E5B), fontSize = 12.5.sp, maxLines = 2)
                                }
                            }
                            // Only the part that falls on this day counts here, so the day adds up to 24h.
                            Text(Fmt.duration(minOf(item.endMs, vm.startOf(day.plusDays(1))) - maxOf(item.startMs, vm.startOf(day))), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is Journey -> JourneyRow(
                        item, places, item.span.startMs in open,
                        msOnDay = { (minOf(it.endMs, vm.startOf(day.plusDays(1))) - maxOf(it.startMs, vm.startOf(day))).coerceAtLeast(0) },
                        clocks = { Fmt.clock(it.startMs, vm.zone) + " to " + Fmt.clock(it.endMs, vm.zone) },
                        onToggle = { if (!open.remove(item.span.startMs)) open.add(item.span.startMs) },
                        onLeg = { onTrip(it.span.startMs, it.span.endMs) },
                        onWait = { w -> visits.firstOrNull { it.id == w.visitId }?.let { selected = it } },
                        onOpen = { onJourney(item.span.startMs) },
                    )
                    is Gap -> GapRow(
                        item, places, vm.startOf(day), vm.startOf(day.plusDays(1)), vm.zoneAt(item.span.startMs),
                        onStretch = { v -> vm.io { vm.repo.fillGap(item, v) } },
                        // Too long to have been one visit: add what you remember, a piece at a time.
                        onElsewhere = { if (item.isShort) filling = item else addPlace = true },
                    )
                    is TripEntity -> Row(
                        Modifier.fillMaxWidth().background(Inset).clickable { onTrip(item.startMs, item.endMs) }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.width(6.dp).height(20.dp).background(Fmt.color(modeColor(modeOf(item.mode))), RoundedCornerShape(3.dp)))
                        Text("${modeName(modeOf(item.mode))}, ${Fmt.distance(item.distanceM)}${item.title?.let { " · $it" } ?: ""}${tagNames(item.tags)?.let { " · # $it" } ?: ""}${if (item.source == "manual") " ✓" else ""}", Modifier.weight(1f), color = Soft, fontSize = 13.sp)
                        Text(Fmt.duration(minOf(item.endMs, vm.startOf(day.plusDays(1))) - maxOf(item.startMs, vm.startOf(day))) + "  ›", color = Soft, fontSize = 13.sp)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            }
        }
    }

    selected?.let { v ->
        val place = places.firstOrNull { it.id == v.placeId }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(place?.name ?: "Visit") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    place?.let { p ->
                        val site = if (p.area != null) siteOf(v, p, points) else null
                        DayMap(
                            route = emptyList(),
                            routes = site?.walks.orEmpty().map { it.route to modeColor(app.lifedata.core.TravelMode.WALKING) },
                            area = app.lifedata.core.Area.decode(p.area),
                            pins = listOf(MapPin(p.lat, p.lon, tree.byId[vm.categoryOf(v)]?.colorArgb ?: 0xFF9AA0A6, highlight = true)),
                            modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)),
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Text("${Fmt.clocks(v.startMs, v.endMs, place?.zone, vm.zone)}, ${Fmt.duration(v.endMs - v.startMs)}")
                    Text("Category: ${tree.path(vm.categoryOf(v)).joinToString(" › ") { it.name }}")
                    val before = trips.lastOrNull { it.endMs in (v.startMs - 5 * 60_000)..(v.startMs + 5 * 60_000) }
                    val after = trips.firstOrNull { it.startMs in (v.endMs - 5 * 60_000)..(v.endMs + 5 * 60_000) }
                    // Only a short stop can be a pause; joining across a longer one would lose a real visit.
                    val short = before != null && after != null && after.startMs - before.endMs <= DayProcessor.JOIN_GAP_MS
                    if (short && before != null && after != null && before.id != after.id && before.source != "mileagelog" && after.source != "mileagelog") {
                        OutlinedButton(onClick = { vm.io { vm.repo.joinTrips(before, after) }; selected = null }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Text("Just a pause? Join the ${modeName(modeOf(before.mode)).lowercase()} either side")
                        }
                    }
                    if (before != null && after != null && before.id != after.id) {
                        val between = Span(before.endMs, maxOf(before.endMs, after.startMs))
                        if (v.id in waits) OutlinedButton(onClick = { vm.io { vm.repo.markJourney(between, false) }; selected = null }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Text("More than a wait? Make it a real stop")
                        } else if (between.ms <= Journeys.MAX_WAIT_MS) OutlinedButton(onClick = { vm.io { vm.repo.markJourney(between, true) }; selected = null }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Text("Just waiting? Make it one journey")
                        }
                    }
                    if (place?.area != null) siteOf(v, place, points)?.let { r ->
                        val zones = app.lifedata.core.SiteBreakdown.decode(place.zones)
                        zones.forEach { z -> Text("${z.name}: ${Fmt.duration(r.zoneMs[z.name] ?: 0)}") }
                        Text((if (zones.isEmpty()) "On site: " else "Elsewhere on site: ") + Fmt.duration(r.elsewhereMs))
                        if (r.walks.isNotEmpty()) Text("Walking around: ${r.walks.size} walks, ${Fmt.distance(r.walkM)}, ${Fmt.duration(r.walkMs)}", color = Fmt.color(0xFF2E9E5B))
                    }
                    if (v.locked) Text("Edited by you, so automatic processing keeps your changes.", color = Quiet, fontSize = 12.sp)
                    v.note?.let { Text("“$it”", Modifier.padding(top = 6.dp), color = Ink, fontSize = 14.sp) }
                    // Its tags change while this is open, so they're read from the list behind it.
                    val on = visits.firstOrNull { it.id == v.id }?.tags ?: v.tags.takeIf { visits.none { it.id == v.id } }
                    SectionLabel("Tags")
                    TagChips(vm, TagIds.decode(on), v.placeId, hint = "A tag can be a person, a project, a holiday or anything else. You can tag trips, whole days and trips away too.") { id, add -> vm.repo.tagVisit(v, id, add) }
                    app.lifedata.connect.VisitHappenings(v.startMs, v.endMs)
                    app.lifedata.ui.VisitPhotos(v.startMs, v.endMs)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        TextButton(onClick = { editingTimes = v; selected = null }) { Text("Edit times") }
                        TextButton(onClick = { splitting = v; selected = null }) { Text("Split") }
                    }
                    Row {
                        TextButton(onClick = { moving = v; selected = null }) { Text("Wrong place?") }
                        TextButton(onClick = { selected = null; onPlace(v.placeId) }) { Text("Place details") }
                    }
                    TextButton(onClick = { mergingSpot = v; selected = null }) { Text("This spot is always…") }
                    TextButton(onClick = { noting = v; selected = null }) { Text(if (v.note == null) "Add a note" else "Edit note") }
                }
            },
            confirmButton = { TextButton(onClick = { picking = v; selected = null }) { Text("Reclassify") } },
            dismissButton = { TextButton(onClick = { vm.deleteVisit(v); selected = null }) { Text("Delete") } },
        )
    }
    picking?.let { v ->
        CategoryPickerDialog(tree, "Reclassify this visit", onPick = { vm.io { vm.repo.reclassifyVisit(v, it.id) }; picking = null }, onDismiss = { picking = null })
    }
    fun zoneAt(v: VisitEntity) = Fmt.placeZone(places.firstOrNull { it.id == v.placeId }?.zone, v.startMs, vm.zone) ?: vm.zone
    editingTimes?.let { v ->
        val zone = zoneAt(v)
        TimeRangeDialog(if (zone == vm.zone) "Edit times" else "Edit times (${Fmt.zoneName(zone)})", v.startMs, v.endMs, zone, { s, e -> VisitTimes.edited(v.startMs, v.endMs, s, e, zone) },
            onSave = { s, e -> vm.io { vm.repo.setVisitTimes(v, s, e) }; editingTimes = null },
            onDismiss = { editingTimes = null })
    }
    splitting?.let { v ->
        SplitDialog(v.startMs, v.endMs, zoneAt(v),
            onSplit = { at -> vm.io { vm.repo.splitVisit(v, at) }; splitting = null },
            onDismiss = { splitting = null })
    }
    moving?.let { v ->
        val here = places.firstOrNull { it.id == v.placeId }
        PlacePickerDialog("Where were you really?", places.filter { it.id != v.placeId }, here?.lat, here?.lon,
            onNew = { name, lat, lon -> vm.io { vm.repo.changeVisitPlace(v, vm.repo.addPlace(name, lat, lon, null)) }; moving = null },
            onPick = { p -> vm.io { vm.repo.changeVisitPlace(v, p.id) }; moving = null },
            onDismiss = { moving = null })
    }
    mergingSpot?.let { v ->
        val here = places.firstOrNull { it.id == v.placeId }
        PlacePickerDialog("This spot is really…", places.filter { it.id != v.placeId }, here?.lat, here?.lon,
            onPick = { p -> if (here != null) mergeInto = here to p; mergingSpot = null },
            onDismiss = { mergingSpot = null })
    }
    mergeInto?.let { (from, into) -> MergeDialog(vm, from, into) { mergeInto = null } }
    filling?.let { g ->
        val near = places.firstOrNull { it.id == (g.before ?: g.after)?.placeId }
        PlacePickerDialog("Where were you, ${Fmt.clock(g.span.startMs, vm.zoneAt(g.span.startMs))} to ${Fmt.clock(g.span.endMs, vm.zoneAt(g.span.startMs))}?", places, near?.lat, near?.lon,
            onNew = { name, lat, lon -> vm.io { vm.repo.addManualVisit(vm.repo.addPlace(name, lat, lon, null), g.span.startMs, g.span.endMs) }; filling = null },
            onPick = { p -> vm.io { vm.repo.addManualVisit(p.id, g.span.startMs, g.span.endMs) }; filling = null },
            onDismiss = { filling = null })
    }
    if (addPlace) {
        val last = points.lastOrNull()?.let { it.lat to it.lon } ?: places.maxByOrNull { it.id }?.let { it.lat to it.lon }
        PlacePickerDialog("Add a visit: where?", places, last?.first, last?.second,
            onNew = { name, lat, lon -> vm.io { addAt = vm.repo.db.places().byIdNow(vm.repo.addPlace(name, lat, lon, null)) }; addPlace = false },
            onPick = { p -> addAt = p; addPlace = false },
            onDismiss = { addPlace = false })
    }
    noting?.let { v ->
        var text by remember(v.id) { mutableStateOf(v.note.orEmpty()) }
        AlertDialog(
            onDismissRequest = { noting = null },
            title = { Text("Note") },
            text = { androidx.compose.material3.OutlinedTextField(text, { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth(), placeholder = { Text("What happened here?") }) },
            confirmButton = { TextButton(onClick = { vm.io { vm.repo.setNote(v, text) }; noting = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { noting = null }) { Text("Cancel") } },
        )
    }
    addAt?.let { p ->
        // Midday, or the last hour when it isn't that late yet today.
        val now = System.currentTimeMillis()
        val from = remember(p.id, day) { minOf(vm.days.value.at(day, java.time.LocalTime.NOON), maxOf(now - 3_600_000L, vm.startOf(day))) }
        // By the clocks where you were that day.
        val zone = vm.zoneAt(from)
        TimeRangeDialog("Add a visit to ${p.name}" + if (Fmt.placeZone(zone.id, from, vm.zone) != null) " (${Fmt.zoneName(zone)})" else "",
            from, from + 3_600_000L, zone, { s, e -> VisitTimes.added(day, s, e, zone) },
            onSave = { s, e -> vm.io { vm.repo.addManualVisit(p.id, s, e) }; addAt = null },
            onDismiss = { addAt = null })
    }
}


/** How a stay at a bordered site splits into zones, elsewhere and walks, from that day's points. */
internal fun siteOf(v: VisitEntity, place: app.lifedata.data.PlaceEntity, points: List<app.lifedata.data.PointEntity>): app.lifedata.core.SiteResult? {
    val end = minOf(v.endMs, System.currentTimeMillis())
    val pts = points.filter { it.timeMs in v.startMs..end }
    if (pts.isEmpty()) return null
    return app.lifedata.core.SiteBreakdown.of(
        pts.map { app.lifedata.core.TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) },
        v.startMs, end, app.lifedata.core.SiteBreakdown.decode(place.zones),
    )
}
