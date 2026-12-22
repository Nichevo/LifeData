package app.lifedata.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lifedata.LifeDataApp
import app.lifedata.core.CategoryTree
import app.lifedata.core.Rollups
import app.lifedata.core.TimeEntry
import app.lifedata.data.Gap
import app.lifedata.data.LookList
import app.lifedata.data.PlaceEntity
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.delay
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

data class DayRecord(val visits: List<VisitEntity>, val trips: List<TripEntity>, val points: List<app.lifedata.data.PointEntity>)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LifeDataApp
    val repo = app.repo
    val zone: ZoneId = ZoneId.systemDefault()

    val tree: StateFlow<CategoryTree> = repo.tree.stateIn(viewModelScope, SharingStarted.Eagerly, CategoryTree(CategoryTree.DEFAULTS))
    /** Ticks once a minute so the visit you're in right now keeps counting up on screen. */
    private val clock = flow { while (true) { emit(System.currentTimeMillis()); delay(60_000) } }

    private fun stillNow() = TrackingPrefs(app).let { it.enabled && it.mode == TrackingService.MODE_STILL }

    val entries: StateFlow<List<TimeEntry>> = combine(repo.timeEntries, clock) { list, now ->
        val last = list.maxByOrNull { it.endMs }
        if (last?.placeId == null || !stillNow() || now <= last.endMs || now - last.endMs > 24 * 3_600_000L) list
        else list.map { if (it === last) it.copy(endMs = now) else it }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places: StateFlow<List<PlaceEntity>> = repo.places.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val trips: StateFlow<List<app.lifedata.core.TripInfo>> = repo.trips.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val goals: StateFlow<List<app.lifedata.core.Goal>> = repo.goals.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val latestPoint = app.db.points().latest().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val today = MutableStateFlow(LocalDate.now(zone))
    @OptIn(ExperimentalCoroutinesApi::class)
    val pointsToday = today.flatMapLatest { app.db.points().countSince(startOf(it)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val rollups: StateFlow<Rollups> = tree.map { Rollups(it, zone) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Rollups(CategoryTree(CategoryTree.DEFAULTS), zone))

    /** Set by the "Now" widget's buttons: "fix" or "note" for the visit you're in. */
    val visitAction = MutableStateFlow<String?>(null)

    /** The day shown on Today and Timeline. */
    val day = MutableStateFlow(today.value)

    init { viewModelScope.launch { clock.collect { rollDay() } } }

    /** At midnight, or when the app is opened again the next day, a screen left on today moves to the new day. */
    fun rollDay() {
        val now = LocalDate.now(zone)
        if (now == today.value) return
        if (day.value == today.value) day.value = now
        today.value = now
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayVisits: StateFlow<List<VisitEntity>> = day.flatMapLatest { d ->
        combine(app.db.visits().between(startOf(d), startOf(d.plusDays(1))), app.db.visits().lastEnd(), app.db.trips().lastStart(), clock) { vs, lastEnd, lastTrip, now ->
            // Only the very latest visit can still be going on, whichever day it's looked at from.
            val last = vs.maxByOrNull { it.endMs }
            if (last == null || last.endMs != lastEnd || (lastTrip ?: 0) >= last.endMs || !stillNow() || now <= last.endMs || now - last.endMs > 24 * 3_600_000L) vs
            else vs.map { if (it === last) it.copy(endMs = now) else it }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayTrips: StateFlow<List<TripEntity>> = day.flatMapLatest { d ->
        app.db.trips().between(startOf(d), startOf(d.plusDays(1)))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Off, or on the move with nothing heard for an hour: time since the last visit is then missing, not still under way. */
    private fun recordingStopped(now: Long) = TrackingPrefs(app).let { p ->
        !p.enabled || (p.mode == TrackingService.MODE_MOVING && now - (latestPoint.value?.timeMs ?: 0) > 3_600_000L)
    }

    /** Time on the day shown that nothing was recorded for. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dayGaps: StateFlow<List<Gap>> = day.flatMapLatest { d ->
        val from = startOf(d); val to = startOf(d.plusDays(1))
        combine(app.db.visits().between(from, to), app.db.trips().between(from, to), app.db.visits().lastEnd(), clock) { _, _, _, now -> now }
            .mapLatest { repo.gaps(from, to, recordingStopped(it), it) }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val notes: StateFlow<List<VisitEntity>> = app.db.visits().withNotes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- Needs a look ---------------------------------------------------------------------------

    private val lookPrefs = app.getSharedPreferences("needsALook", android.content.Context.MODE_PRIVATE)
    private val named = MutableStateFlow(lookPrefs.getStringSet("named", null).orEmpty().mapNotNull { it.toLongOrNull() }.toSet())

    /** A place's name is fine as it is, so don't bring it up again. */
    fun nameIsFine(placeId: Long) {
        named.value += placeId
        lookPrefs.edit().putStringSet("named", named.value.map { it.toString() }.toSet()).apply()
    }

    val needsALook: StateFlow<LookList> = combine(repo.places, repo.timeEntries, app.db.trips().all(), named, tree) { p, e, t, n, c ->
        LookList.of(p, e, t, n, c, System.currentTimeMillis())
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

    fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()

    fun categoryOf(v: VisitEntity): Long =
        v.categoryOverrideId ?: places.value.firstOrNull { it.id == v.placeId }?.categoryId ?: CategoryTree.OTHER_ID

    fun io(block: suspend () -> Unit) { viewModelScope.launch(Dispatchers.IO) { block() } }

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
    val dayPoints = day.flatMapLatest { d -> app.db.points().betweenFlow(startOf(d), startOf(d.plusDays(1))) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val importStatus = MutableStateFlow<String?>(null)

    fun importGoogle(text: String) = io {
        importStatus.value = "Importing…"
        importStatus.value = runCatching { app.processor.importGoogle(text) }.getOrElse { "Import failed: ${it.message}" }
        app.namer.nameAll()
    }
}
