package app.lifedata.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lifedata.core.Span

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
    /** What it was called when places were first filed in it by themselves, so they still are after you rename it. */
    val autoName: String? = null,
    /** You deleted it. The row stays, or the next new place of its kind would bring it back. */
    val gone: Boolean = false,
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
    /** Its time zone, e.g. "Asia/Tokyo", so times there can be shown as the clocks there had them. */
    val zone: String? = null,
    /** You've said its name is right as it is, so it isn't brought up again. */
    val nameOk: Boolean = false,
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
    /**
     * Which times you set yourself (see [FIXED_START] and [FIXED_END]). The others still follow
     * what is detected, so correcting the visit you're in doesn't stop it counting.
     */
    val fixed: Int = 0,
    /** The tags you put on it (see app.lifedata.core.TagIds). */
    val tags: String? = null,
) {
    /** Detection works around these instead of replacing them. */
    val isKept: Boolean get() = locked || note != null || tags != null || source != "auto"
    val span: Span get() = Span(startMs, endMs)

    companion object {
        const val FIXED_START = 1
        const val FIXED_END = 2
        const val FIXED_BOTH = 3
    }
}

/**
 * Something you deleted that would otherwise come back: a stretch of time where detection must
 * not put a visit, or (with [externalId]) a car trip not to import again.
 */
@Entity(tableName = "removed")
data class RemovedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    /**
     * As for visits: an edge not fixed follows the detected stay, so a visit deleted while you're
     * still there stays deleted until you leave.
     */
    val fixed: Int = VisitEntity.FIXED_BOTH,
    val externalId: String? = null,
)

/** Time the recorder wasn't running, so what happened then isn't guessed at. */
@Entity(tableName = "outages", indices = [Index("startMs")])
data class OutageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val startMs: Long, val endMs: Long,
    /** You paused recording, so it wasn't missed. Saved as the pause begins, with the end you picked. */
    val paused: Boolean = false,
)

/** You said you always travel this way between two places, in either direction. */
@Entity(tableName = "route_rules")
data class RouteRuleEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val placeA: Long, val placeB: Long, val mode: String)

/** Time asleep without a break, from Health Connect, which forgets it sooner than LifeData does. See app.lifedata.core.Asleep. */
@Entity(tableName = "sleeps", indices = [Index("wokeMs")])
data class SleepEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val startMs: Long, val endMs: Long, val wokeMs: Long) {
    fun toCore() = app.lifedata.core.Asleep(startMs, endMs, wokeMs)
}

/** GPS was on. Kept for a few weeks, to show how hard recording is on the battery. */
@Entity(tableName = "gps_on", indices = [Index("startMs")])
data class GpsOnEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val startMs: Long, val endMs: Long)

/** You said whether the time between two trips is part of one journey ([together]) or ends it. See app.lifedata.core.Journeys. */
@Entity(tableName = "journey_marks")
data class JourneyMarkEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val startMs: Long, val endMs: Long, val together: Boolean)

/** Your changes to a trip away. The trips themselves are worked out from visits: see app.lifedata.core.TripsAway. */
@Entity(tableName = "away_edits")
data class AwayEditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val name: String? = null,
    /** Not a trip away after all. */
    val hidden: Boolean = false,
    /** The times are ones you chose, not only where to find the trip. */
    val dates: Boolean = false,
    /** The tags you put on it (see app.lifedata.core.TagIds). */
    val tags: String? = null,
)

/** A person, a project or anything else you want time added up for. */
@Entity(tableName = "tags")
data class TagEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, /** See app.lifedata.core.TagKind. */ val kind: String, val colorArgb: Long)

/** The tags on a whole day. [day] is its epoch day. */
@Entity(tableName = "day_tags")
data class DayTagsEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val day: Long, val tags: String)

/** Whether you worked from home on a day, which is its epoch day, and between which times, in minutes from midnight. */
@Entity(tableName = "home_work")
data class HomeWorkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val day: Long, val worked: Boolean, val startMin: Int, val endMin: Int, /** When you said so. */ val atMs: Long,
) {
    val date: java.time.LocalDate get() = java.time.LocalDate.ofEpochDay(day)
    fun toCore() = app.lifedata.core.HomeWorkDay(date, startMin, endMin)
}

/** Something you changed in the last 30 days and how to put it back: [data] is a zipped app.lifedata.core.ChangeSet. */
@Entity(tableName = "changes")
data class ChangeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val atMs: Long, /** See app.lifedata.core.ChangeWhat. */ val what: String,
    val data: ByteArray, val undoneMs: Long? = null,
)

@Entity(tableName = "trips", indices = [Index("startMs")])
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val mode: String,
    val source: String = "auto", // auto | manual | import | mileagelog
    /** For trips imported from another app: its id, the revision we read, and a short label. */
    val externalId: String? = null,
    val revision: String? = null,
    val title: String? = null,
    /** The imported trip's details (without its GPS track), shown on the trip screen. */
    val extJson: String? = null,
    /** Stops you turned into pauses by joining two trips, so undoing it can put them back (see app.lifedata.core.Pauses). */
    val pauses: String? = null,
    /** The tags you put on it (see app.lifedata.core.TagIds). An automatic trip becomes yours when you tag it, so it's kept. */
    val tags: String? = null,
) {
    val span: Span get() = Span(startMs, endMs)

    /**
     * The fixes that trace this trip. The mileage app and the phone both record a car trip; joining
     * the two up would zigzag between them, so only one is used: the mileage app's own for its trips.
     */
    fun track(points: List<PointEntity>): List<PointEntity> {
        val during = points.filter { it.timeMs in startMs..endMs }
        val (car, phone) = during.partition { it.source == MILEAGE }
        return if (source == MILEAGE && car.size >= 2) car else phone
    }

    companion object { const val MILEAGE = "mileagelog" }
}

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

/** An entry from your time tracker. [work] is kept here so that everything adding up time can tell. See app.lifedata.core.Tracked. */
@Entity(tableName = "tracked", indices = [Index("startMs")])
data class TrackedEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val externalId: String, val startMs: Long, val endMs: Long, val activity: String, val work: Boolean, /** One to a line. */ val tags: String? = null, val note: String? = null, val colorArgb: Long? = null) {
    fun toCore() = app.lifedata.core.Tracked(externalId, startMs, endMs, activity, work, tags?.split("\n").orEmpty(), note, colorArgb)
}
