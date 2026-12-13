package app.lifedata.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Raw location fix. Kept so visits can be recomputed and exported as GPX. */
@Entity(tableName = "points", indices = [Index("timeMs")])
data class PointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val speedMps: Float?,
    val source: String = "phone", // phone | import
    /** Height above sea level from the phone's GPS, when it gave one. */
    val altitudeM: Float? = null,
    /** Ground height looked up from a terrain model, kept so it's only fetched once. */
    val demM: Float? = null,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val parentId: Long?,
    val colorArgb: Long,
)

@Entity(tableName = "places", indices = [Index("googlePlaceId")])
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Double,
    val categoryId: Long?,
    val googlePlaceId: String? = null,
    /** Private zone: time is recorded here but the exact location is never exported or synced. */
    val isPrivate: Boolean = false,
    /** True once you've picked the category yourself; automatic naming then leaves it alone. */
    val categoryUserSet: Boolean = false,
    /** OpenStreetMap class/type from the reverse lookup, e.g. "shop/supermarket". */
    val osmType: String? = null,
    /** Town or city and country from the map lookup, for travel stats. */
    val city: String? = null,
    val country: String? = null,
    /** A border you drew around the place ("lat,lon;lat,lon;…"). Anywhere inside counts as here. */
    val area: String? = null,
    /** Named zones inside the border, e.g. a desk ("Desk=lat,lon;…|…"). */
    val zones: String? = null,
)

@Entity(tableName = "visits", indices = [Index("startMs"), Index("placeId")])
data class VisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val placeId: Long,
    /** Set when the user reclassifies just this one visit. */
    val categoryOverrideId: Long? = null,
    val source: String = "auto", // auto | import | manual
    /** Manual edits are never overwritten when the day is re-processed. */
    val locked: Boolean = false,
    /** Your own note about this visit. */
    val note: String? = null,
)

@Entity(tableName = "trips", indices = [Index("startMs")])
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val mode: String,
    val source: String = "auto", // auto | manual | mileagelog
    /** For trips imported from another app: its id, the revision we read, and a short label. */
    val externalId: String? = null,
    val revision: String? = null,
    val title: String? = null,
    /** The imported trip's details (without its GPS track), shown on the trip screen. */
    val extJson: String? = null,
)

/** Android activity-recognition transitions, used to label trips (walk, car, bike). */
@Entity(tableName = "activities", indices = [Index("timeMs")])
data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timeMs: Long,
    val type: String,
    val entering: Boolean,
)

/** A weekly goal. See app.lifedata.core.Goal for the meaning of the fields. */
@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,          // TIME | VISITS | DISTANCE
    val target: Double,        // hours, visits or km
    val categoryId: Long? = null,
    val mode: String? = null,  // travel mode for DISTANCE; null = any
    val atMost: Boolean = false,
)
