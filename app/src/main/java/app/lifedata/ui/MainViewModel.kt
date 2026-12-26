package app.lifedata.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lifedata.data.tagTime
import app.lifedata.data.TagEntity
import app.lifedata.core.TagTime
import app.lifedata.core.TagIds
import app.lifedata.LifeDataApp
import app.lifedata.connect.SleepSync
import app.lifedata.core.Asleep
import app.lifedata.core.CategoryTree
import app.lifedata.core.Journey
import app.lifedata.core.Journeys
import app.lifedata.core.LocalDays
import app.lifedata.core.Rollups
import app.lifedata.core.Span
import app.lifedata.core.TimeEntry
import app.lifedata.core.TripAway
import app.lifedata.core.TripsAway
import app.lifedata.core.HomeWorkDay
import app.lifedata.core.WorkHours
import app.lifedata.data.AwayEditEntity
import app.lifedata.data.HomeWorkEntity
import app.lifedata.data.TrackedEntity
import app.lifedata.data.forgetHomeWork
import app.lifedata.data.workedFrom
import app.lifedata.core.Worked
import app.lifedata.connect.EarlySync
import app.lifedata.data.workedFromHome
import app.lifedata.data.notFromHome
import app.lifedata.data.changeUsualHours
import app.lifedata.data.Derived
import app.lifedata.data.Gap
import app.lifedata.data.LookList
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.ShownTime
import app.lifedata.data.TimeSpent
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.delay
import androidx.work.ExistingWorkPolicy
import app.lifedata.tracking.HomeWorkAsk
import app.lifedata.tracking.HomeWorkPrefs
import app.lifedata.tracking.Pausing
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import app.lifedata.widget.WidgetUpdater
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Long enough for flights with a night between them. */
private const val LONG_JOURNEY_MS = 2 * 86_400_000L

data class DayRecord(val visits: List<VisitEntity>, val trips: List<TripEntity>, val points: List<app.lifedata.data.PointEntity>)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LifeDataApp
    val repo = app.repo
    /** The phone's time zone now. It can change while the app is open, on a trip overseas. */
    val zone: ZoneId get() = ZoneId.systemDefault()

    val tree: StateFlow<CategoryTree> = repo.tree.stateIn(viewModelScope, SharingStarted.Eagerly, CategoryTree(CategoryTree.DEFAULTS))
    /** Ticks once a minute so the visit you're in right now keeps counting up on screen. */
    private val clock = flow { while (true) { emit(System.currentTimeMillis()); delay(60_000) } }

    private fun stillNow() = TrackingPrefs(app).stillHere

    val entries: StateFlow<List<TimeEntry>> = combine(repo.timeEntries, clock) { list, now ->
        val last = list.maxByOrNull { it.endMs }
        if (last?.placeId == null || !stillNow() || now <= last.endMs || now - last.endMs > 24 * 3_600_000L) list
        else list.map { if (it === last) it.copy(endMs = now) else it }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places: StateFlow<List<PlaceEntity>> = repo.places.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val trips: StateFlow<List<app.lifedata.core.TripInfo>> = repo.trips.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val goals: StateFlow<List<app.lifedata.core.Goal>> = repo.goals.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val latestPoint = app.db.points().latest().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Where each day begins and ends, by the clocks where you were. */
    val days: StateFlow<LocalDays> = combine(app.db.visits().all(), repo.places, clock) { v, p, _ -> TimeSpent.days(v, p, zone) }
        .distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, LocalDays(zone))
    private val today = MutableStateFlow(LocalDate.now(zone))
    @OptIn(ExperimentalCoroutinesApi::class)
    val pointsToday = combine(today, days) { d, z -> z.startOf(d) }.flatMapLatest { app.db.points().countSince(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val rollups: StateFlow<Rollups> = combine(tree, days) { t, d -> Rollups(t, d) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Rollups(CategoryTree(CategoryTree.DEFAULTS), LocalDays(zone)))

    /** Whether Today, Trends and the widgets show sleep apart from Home. */
    val sleepApart = MutableStateFlow(SleepSync.apart(app))
    val asleep: StateFlow<List<Asleep>> = app.db.sleeps().all().map { list -> list.map { it.toCore() } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun setSleepApart(on: Boolean) {
        SleepSync.setApart(app, on); sleepApart.value = on
        io { SleepSync.run(app); WidgetUpdater.updateAll(app) }
    }
    fun syncSleep() = io { if (SleepSync.run(app)) WidgetUpdater.updateAll(app) }

    /** What you've said about working from home, day by day. */
    val homeWork: StateFlow<List<HomeWorkEntity>> = app.db.homeWork().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val homeWorkPrefs = HomeWorkPrefs(app)
    val workHours = MutableStateFlow(homeWorkPrefs.hours)
    val askHomeWork = MutableStateFlow(homeWorkPrefs.ask)
    fun setAskHomeWork(on: Boolean) { homeWorkPrefs.ask = on; askHomeWork.value = on; if (!on) HomeWorkAsk.clear(app) }

    /** Your usual hours from now on, and with [past] also for the days that had the ones before. */
    fun setWorkHours(hours: WorkHours, past: Boolean) {
        val was = workHours.value
        homeWorkPrefs.hours = hours; workHours.value = hours
        HomeWorkAsk.schedule(app, ExistingWorkPolicy.REPLACE)
        if (past) io { repo.changeUsualHours(was, hours); WidgetUpdater.updateAll(app) }
    }

    /** Your entries from EARLY, once it's connected. */
    val tracked: StateFlow<List<TrackedEntity>> = app.db.tracked().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val worked: StateFlow<Worked> = combine(homeWork, tracked, ::workedFrom).stateIn(viewModelScope, SharingStarted.Eagerly, Worked.NONE)

    data class EarlyState(val connected: Boolean, val busy: Boolean, val lastMs: Long, val problem: String?, val fine: Set<String>)
    private fun earlyNow(busy: Boolean = false) = EarlyState(EarlySync.connected(app), busy, EarlySync.lastMs(app), EarlySync.problem(app), EarlySync.fine(app))
    val early = MutableStateFlow(earlyNow())
    fun syncEarly(everything: Boolean = false) = io {
        if (!EarlySync.connected(app)) return@io
        early.value = earlyNow(busy = true)
        try { if (EarlySync.run(app, everything)) WidgetUpdater.updateAll(app) } finally { early.value = earlyNow() }
    }
    fun connectEarly(key: String, secret: String, done: (String?) -> Unit) = io {
        val problem = try { EarlySync.connect(app, key, secret); null } catch (e: EarlySync.Problem) { e.message } catch (e: java.io.IOException) { "Couldn’t reach EARLY. Check your connection and try again." }
        withContext(Dispatchers.Main) { early.value = earlyNow(); done(problem) }
        if (problem == null) { HomeWorkAsk.clear(app); syncEarly() }
    }
    /** Forgets the key and the hours that came with it. Days you've given hours of your own keep them. */
    fun disconnectEarly() = io { EarlySync.forget(app); app.db.tracked().deleteAll(); early.value = earlyNow(); WidgetUpdater.updateAll(app) }
    fun setEarlyWork(activity: String, on: Boolean) = io { EarlySync.setWork(app, activity, on); app.db.tracked().setWork(activity, on); WidgetUpdater.updateAll(app) }
    fun earlyFine(id: String) { EarlySync.setFine(app, id); early.value = earlyNow() }
    fun useEarly(date: LocalDate) = io { repo.forgetHomeWork(date); WidgetUpdater.updateAll(app) }

    fun workedFromHome(list: List<HomeWorkDay>) = io { repo.workedFromHome(list); answered(list.map { it.date }) }
    fun notFromHome(date: LocalDate) = io { repo.notFromHome(date); answered(listOf(date)) }
    private suspend fun answered(dates: List<LocalDate>) { if (today.value in dates) HomeWorkAsk.clear(app); WidgetUpdater.updateAll(app) }

    /** [entries] and [rollups] with the time you worked from home as Work, for anything that adds up time by group. Sleep is part of Home. */
    val counted: StateFlow<ShownTime> = combine(entries, rollups, tree, worked, asleep) { e, r, t, w, a -> ShownTime(e, r, t, emptyList(), w, a) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, ShownTime(emptyList(), rollups.value, tree.value, emptyList()))

    /** The same, with sleep apart from Home when that's wanted, as Today and Trends show it. */
    val shownTime: StateFlow<ShownTime> = combine(combine(entries, rollups, tree, ::Triple), worked, asleep, sleepApart) { (e, r, t), w, a, apart -> ShownTime(e, r, t, if (apart) a else emptyList(), w, a) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, ShownTime(emptyList(), rollups.value, tree.value, emptyList()))

    /** App lock. Kept here, or turning the phone would lock it again. */
    val unlocked = MutableStateFlow(false)
    val everUnlocked = MutableStateFlow(false)
    /** When you last left the app, on the clock that no one can set. */
    var leftAtMs = 0L
    fun unlock() { everUnlocked.value = true; unlocked.value = true }

    /** What a widget or notification you tapped asked for, until it's shown. */
    data class Asked(val screen: String, val visitAction: String?)
    val asked = MutableStateFlow<Asked?>(null)

    /** Set by the "Now" widget's buttons: "fix" or "note" for the visit you're in. */
    val visitAction = MutableStateFlow<String?>(null)

    /** The day shown on Today and Timeline. */
    val day = MutableStateFlow(today.value)

    /** The first moment of the day shown and of the next one. */
    private val shown = combine(day, days) { d, z -> z.startOf(d) to z.startOf(d.plusDays(1)) }.distinctUntilChanged()

    init { viewModelScope.launch { clock.collect { rollDay() } } }

    /** At midnight, or when the app is opened again the next day, a screen left on today moves to the new day. */
    fun rollDay() {
        val now = LocalDate.now(zone)
        if (now == today.value) return
        if (day.value == today.value) day.value = now
        today.value = now
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayVisits: StateFlow<List<VisitEntity>> = shown.flatMapLatest { (from, to) ->
        combine(app.db.visits().between(from, to), app.db.visits().lastEnd(), app.db.trips().lastStart(), clock) { vs, lastEnd, lastTrip, now ->
            // Only the very latest visit can still be going on, whichever day it's looked at from.
            val last = vs.maxByOrNull { it.endMs }
            if (last == null || last.endMs != lastEnd || (lastTrip ?: 0) >= last.endMs || !stillNow() || now <= last.endMs || now - last.endMs > 24 * 3_600_000L) vs
            else vs.map { if (it === last) it.copy(endMs = now) else it }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayTrips: StateFlow<List<TripEntity>> = shown.flatMapLatest { (from, to) ->
        app.db.trips().between(from, to)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Off, or on the move with nothing heard for an hour: time since the last visit is then missing, not still under way. */
    private fun recordingStopped(now: Long) = TrackingPrefs(app).let { p ->
        !p.enabled || p.paused || p.locationOffMs > 0 || (p.mode == TrackingService.MODE_MOVING && now - (latestPoint.value?.timeMs ?: 0) > 3_600_000L)
    }

    /** Time on the day shown that nothing was recorded for. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dayGaps: StateFlow<List<Gap>> = shown.flatMapLatest { (from, to) ->
        combine(app.db.visits().between(from, to), app.db.trips().between(from, to), app.db.visits().lastEnd(), clock) { _, _, _, now -> now }
            .combine(Pausing.untilMs) { now, _ -> now }.mapLatest { repo.gaps(from, to, recordingStopped(it), it) }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val journeyMarks = app.db.journeyMarks().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Trips from [from] to [to], joined into journeys where you only changed how you were travelling. */
    private fun journeysBetween(from: Long, to: Long): Flow<List<Journey>> =
        combine(app.db.visits().between(from, to), app.db.trips().between(from, to), repo.places, journeyMarks) { v, t, p, m -> Derived.journeys(v, t, p, m) }
            .distinctUntilChanged().flowOn(Dispatchers.Default)

    /** The journeys of the day shown. A journey can begin the day before or end the day after. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dayJourneys: StateFlow<List<Journey>> = shown.flatMapLatest { (from, to) ->
        journeysBetween(from - LONG_JOURNEY_MS, to + LONG_JOURNEY_MS).map { list -> list.filter { it.span.endMs > from && it.span.startMs < to } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The journey that began with the trip starting at [startMs]. */
    fun journeyFrom(startMs: Long): Flow<Journey?> = journeysBetween(startMs - 86_400_000L, startMs + LONG_JOURNEY_MS)
        .map { list -> list.firstOrNull { startMs in it.span.startMs until it.span.endMs } }

    /** Every journey, for regular routes and the commute. */
    val journeys: StateFlow<List<Journey>?> = combine(app.db.visits().all(), app.db.trips().all(), repo.places, journeyMarks) { v, t, p, m -> Derived.journeys(v, t, p, m) }
        .distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Routes you've said you always travel the same way. */
    val routeRules = app.db.routeRules().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Whether you split two trips apart that end and begin around [between]. */
    fun splitAt(between: Span): Flow<Boolean> = journeyMarks.map { m -> m.any { !it.together && Journeys.about(Span(it.startMs, it.endMs), between) } }

    // ---- Trips away -----------------------------------------------------------------------------

    /** What was found, with your changes to it. [km] is how far from home a night has to be to count. */
    class Away(val finder: TripsAway, val trips: List<TripAway>, val hidden: List<AwayEditEntity>, val km: Int)

    private val awayPrefs = app.getSharedPreferences("away", android.content.Context.MODE_PRIVATE)
    private val awayKm = MutableStateFlow(awayPrefs.getInt("km", TripsAway.DEFAULT_KM))
    fun setAwayKm(km: Int) { awayPrefs.edit().putInt("km", km).apply(); awayKm.value = km }

    val away: StateFlow<Away?> = combine(repo.timeEntries, repo.places, tree, days, awayKm) { e, p, t, d, km ->
        TripsAway(e, Derived.awayPlaces(p, t), d, System.currentTimeMillis(), km * 1000.0) to km
    }.combine(app.db.awayEdits().all()) { (finder, km), edits ->
        Away(finder, finder.trips(edits.map { with(Derived) { it.toCore() } }), edits.filter { it.hidden }, km)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The last four weeks of recording, worked out afresh each time it's asked for. */
    val tags: StateFlow<List<TagEntity>> = app.db.tags().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** What each tag adds up to. Null until it's been worked out. */
    val tagTime: StateFlow<TagTime?> = combine(app.db.visits().all(), app.db.trips().all(), app.db.dayTags().all(), away, days) { v, t, d, a, l -> tagTime(v, t, d, a?.trips.orEmpty(), l) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The tags on a whole day. */
    fun dayTags(d: LocalDate): Flow<List<Long>> = app.db.dayTags().all().map { l -> l.filter { it.day == d.toEpochDay() }.flatMap { TagIds.decode(it.tags) } }

    suspend fun health(): Repository.Health? = withContext(Dispatchers.IO) {
        val p = TrackingPrefs(app)
        repo.health(days.value, recordingStopped(System.currentTimeMillis()), p.gpsOnMs.takeIf { it > 0 && TrackingService.running })
    }

    val notes: StateFlow<List<VisitEntity>> = app.db.visits().withNotes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- Needs a look ---------------------------------------------------------------------------

    fun nameIsFine(placeId: Long) = io { repo.nameIsFine(placeId) }

    val needsALook: StateFlow<LookList> = combine(repo.places, repo.timeEntries, app.db.trips().all(), tree) { p, e, t, c ->
        LookList.of(p, e, t, c, System.currentTimeMillis())
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LookList.EMPTY)

    fun visitsForPlace(placeId: Long): Flow<List<VisitEntity>> = app.db.visits().forPlace(placeId)

    /** Everything recorded on one day, read once (for looking back at another day than the one shown). */
    suspend fun dayRecord(d: LocalDate): DayRecord {
        val s = startOf(d); val t = startOf(d.plusDays(1))
        return DayRecord(app.db.visits().betweenNow(s, t), app.db.trips().betweenNow(s, t), app.db.points().between(s, t))
    }

    /** Where most of a day was spent, for its weather. Today falls back to the latest fix. */
    suspend fun whereOn(d: LocalDate): Pair<Double, Double>? {
        val s = startOf(d); val t = startOf(d.plusDays(1))
        val longest = app.db.visits().betweenNow(s, t).groupBy { it.placeId }
            .maxByOrNull { (_, v) -> v.sumOf { minOf(it.endMs, t) - maxOf(it.startMs, s) } }?.key
        app.db.places().allNow().firstOrNull { it.id == longest }?.let { return it.lat to it.lon }
        return if (d == LocalDate.now(zone)) app.db.points().latest().first()?.let { it.lat to it.lon } else null
    }

    fun startOf(d: LocalDate) = days.value.startOf(d)
    /** The clocks where you were at the time. */
    fun zoneAt(ms: Long): ZoneId = days.value.zoneAt(ms)

    fun categoryOf(v: VisitEntity): Long =
        v.categoryOverrideId ?: places.value.firstOrNull { it.id == v.placeId }?.categoryId ?: CategoryTree.OTHER_ID

    /** Something you asked for that didn't work, to be told about. */
    val problem = MutableStateFlow<String?>(null)

    /** Runs [block] off the main thread. If it fails you're told, instead of the app closing. */
    fun io(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                Log.w("LifeData", "Failed", e)
                problem.value = "That didn't work: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** Re-run detection for the shown day (e.g. after the recorder was off). */
    fun reprocessDay() = io {
        val d = day.value
        app.processor.recheck(startOf(d), minOf(startOf(d.plusDays(1)), System.currentTimeMillis()))
        app.namer.nameAll()
    }

    /** Deletes a visit. Under one you added yourself, whatever was detected there comes back. */
    fun deleteVisit(v: VisitEntity) = io {
        repo.deleteVisit(v)
        if (v.source == "manual") { app.processor.processWindow(v.startMs, minOf(v.endMs, System.currentTimeMillis())); app.namer.nameAll() }
    }

    val tripMessage = MutableStateFlow<String?>(null)

    /** Goes back to what was detected for a trip, unless its GPS points are gone. */
    fun undoTrip(t: TripEntity, onDone: () -> Unit) {
        viewModelScope.launch {
            val done = withContext(Dispatchers.IO) { app.processor.undoTrip(t) }
            if (done) onDone()
            else tripMessage.value = "This trip's GPS points are no longer on this phone, so there's nothing to detect it from. It's been left as it is."
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayPoints = shown.flatMapLatest { (from, to) -> app.db.points().betweenFlow(from, to) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val importStatus = MutableStateFlow<String?>(null)

    fun importGoogle(text: String) = io {
        importStatus.value = "Importing…"
        importStatus.value = runCatching { app.processor.importGoogle(text) }.getOrElse { "Import failed: ${it.message}" }
        app.namer.nameAll()
    }
}
