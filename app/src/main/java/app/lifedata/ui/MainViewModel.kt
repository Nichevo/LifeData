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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LifeDataApp
    val repo = app.repo
    val zone: ZoneId = ZoneId.systemDefault()

    val tree: StateFlow<CategoryTree> = repo.tree.stateIn(viewModelScope, SharingStarted.Eagerly, CategoryTree(CategoryTree.DEFAULTS))
    val entries: StateFlow<List<TimeEntry>> = repo.timeEntries.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places: StateFlow<List<PlaceEntity>> = repo.places.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val latestPoint = app.db.points().latest().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val pointsToday = app.db.points().countSince(LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli())
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val rollups: StateFlow<Rollups> = tree.map { Rollups(it, zone) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Rollups(CategoryTree(CategoryTree.DEFAULTS), zone))

    /** The day shown on Today and Timeline. */
    val day = MutableStateFlow(LocalDate.now(zone))

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayVisits: StateFlow<List<VisitEntity>> = day.flatMapLatest { d ->
        app.db.visits().between(startOf(d), startOf(d.plusDays(1)))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayTrips: StateFlow<List<TripEntity>> = day.flatMapLatest { d ->
        app.db.trips().between(startOf(d), startOf(d.plusDays(1)))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun visitsForPlace(placeId: Long): Flow<List<VisitEntity>> = app.db.visits().forPlace(placeId)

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
