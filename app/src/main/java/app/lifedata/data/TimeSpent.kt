package app.lifedata.data

import app.lifedata.core.CategoryTree
import app.lifedata.core.Covered
import app.lifedata.core.LocalDays
import app.lifedata.core.TimeEntry
import app.lifedata.core.TravelMode
import app.lifedata.core.TripInfo
import java.time.ZoneId

/** Every visit and trip as category-tagged time, the one input for the screens, the widgets and the weekly summary. */
object TimeSpent {
    /**
     * No moment is counted twice. A car trip keeps the times its own app gave it, so a stop you
     * added during one overlaps it: the visit counts then, and the trip only for the rest.
     */
    fun entries(visits: List<VisitEntity>, trips: List<TripEntity>, places: List<PlaceEntity>): List<TimeEntry> {
        val category = places.associate { it.id to it.categoryId }
        val counted = Covered(visits.map { it.span })
        return visits.map { TimeEntry(it.startMs, it.endMs, it.categoryOverrideId ?: category[it.placeId] ?: CategoryTree.OTHER_ID, it.placeId) } +
            trips.flatMap { t -> counted.free(t.span).also { counted.add(t.span) }.map { TimeEntry(it.startMs, it.endMs, CategoryTree.TRAVEL_ID, null) } }
    }

    /** Days as they were where you were. */
    fun days(visits: List<VisitEntity>, places: List<PlaceEntity>, phone: ZoneId = ZoneId.systemDefault()): LocalDays {
        val zones = places.associate { it.id to it.zone }
        return LocalDays.of(visits.map { LocalDays.Stay(it.startMs, it.endMs, zones[it.placeId]) }, phone)
    }

    fun trips(trips: List<TripEntity>): List<TripInfo> = trips.map {
        TripInfo(it.startMs, it.endMs, it.distanceM, TravelMode.entries.firstOrNull { m -> m.name == it.mode } ?: TravelMode.UNKNOWN)
    }
}
