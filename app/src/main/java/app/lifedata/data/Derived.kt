package app.lifedata.data

import app.lifedata.core.AwayEdit
import app.lifedata.core.AwayPlace
import app.lifedata.core.CategoryTree
import app.lifedata.core.Journey
import app.lifedata.core.JourneyLeg
import app.lifedata.core.JourneyMark
import app.lifedata.core.JourneyStay
import app.lifedata.core.Journeys
import app.lifedata.core.Span
import app.lifedata.core.TagIds
import app.lifedata.core.TravelMode

/** Hands what's saved to the parts of core that work out journeys and trips away. */
object Derived {
    private val HUBS = listOf("railway/", "aeroway/", "public_transport/", "highway/bus_stop", "amenity/bus_station", "amenity/ferry_terminal", "amenity/taxi", "amenity/parking")

    fun journeys(visits: List<VisitEntity>, trips: List<TripEntity>, places: List<PlaceEntity>, marks: List<JourneyMarkEntity>): List<Journey> {
        val byId = places.associateBy { it.id }
        return Journeys.of(
            visits.map { v ->
                val p = byId[v.placeId]
                val category = v.categoryOverrideId ?: p?.categoryId ?: CategoryTree.OTHER_ID
                JourneyStay(
                    v.id, v.span, v.placeId,
                    couldBeWait = category == CategoryTree.OTHER_ID || category == CategoryTree.TRAVEL_ID,
                    hub = category == CategoryTree.TRAVEL_ID || p?.osmType?.let { t -> HUBS.any { t.startsWith(it) } } == true,
                    yours = v.note != null || v.source == "manual",
                )
            },
            trips.map { t -> JourneyLeg(t.span, TravelMode.entries.firstOrNull { it.name == t.mode } ?: TravelMode.UNKNOWN, t.distanceM, t.id) },
            marks.map { JourneyMark(Span(it.startMs, it.endMs), it.together) },
        )
    }

    fun awayPlaces(places: List<PlaceEntity>, tree: CategoryTree): List<AwayPlace> = places.map {
        AwayPlace(it.id, it.name, it.city, it.country, it.lat, it.lon, isHome = it.categoryId?.let { c -> tree.isWithin(c, CategoryTree.HOME_ID) } == true)
    }

    fun AwayEditEntity.toCore() = AwayEdit(id, Span(startMs, endMs), name, hidden, dates, TagIds.decode(tags))
}
