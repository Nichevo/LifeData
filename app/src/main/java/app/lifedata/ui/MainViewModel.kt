package app.lifedata.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lifedata.LifeDataApp
import app.lifedata.core.CategoryTree
import app.lifedata.core.Rollups
import app.lifedata.core.TimeEntry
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
import kotlinx.coroutines.delay
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
    val pointsToday = app.db.points().countSince(LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli())
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val rollups: StateFlow<Rollups> = tree.map { Rollups(it, zone) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Rollups(CategoryTree(CategoryTree.DEFAULTS), zone))

    /** Set by the "Now" widget's buttons: "fix" or "note" for the visit you're in. */
    val visitAction = MutableStateFlow<String?>(null)

    /** The day shown on Today and Timeline. */
    val day = MutableStateFlow(LocalDate.now(zone))

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayVisits: StateFlow<List<VisitEntity>> = day.flatMapLatest { d ->
        combine(app.db.visits().between(startOf(d), startOf(d.plusDays(1))), app.db.trips().between(startOf(d), startOf(d.plusDays(1))), clock) { vs, ts, now ->
            val last = vs.maxByOrNull { it.endMs }
            val tripAfter = ts.any { last != null && it.startMs >= last.endMs }
            if (last == null || tripAfter || !stillNow() || now <= last.endMs || now - last.endMs > 24 * 3_600_000L) vs
            else vs.map { if (it === last) it.copy(endMs = minOf(now, startOf(d.plusDays(1)))) else it }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayTrips: StateFlow<List<TripEntity>> = day.flatMapLatest { d ->
        app.db.trips().between(startOf(d), startOf(d.plusDays(1)))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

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
        app.processor.processWindow(startOf(d), minOf(startOf(d.plusDays(1)), System.currentTimeMillis()))
        app.namer.nameAll()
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
