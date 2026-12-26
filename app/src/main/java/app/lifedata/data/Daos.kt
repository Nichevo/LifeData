package app.lifedata.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PointDao {
    @Query("DELETE FROM points WHERE source = :source AND timeMs >= :from AND timeMs <= :to") suspend fun deleteSourceBetween(source: String, from: Long, to: Long)
    @Query("UPDATE points SET demM = :dem WHERE id = :id") suspend fun setDem(id: Long, dem: Float)
    @Insert suspend fun insertAll(points: List<PointEntity>)
    @Query("SELECT * FROM points WHERE timeMs >= :from AND timeMs < :to ORDER BY timeMs")
    suspend fun between(from: Long, to: Long): List<PointEntity>
    @Query("SELECT * FROM points WHERE timeMs >= :from AND timeMs < :to ORDER BY timeMs")
    fun betweenFlow(from: Long, to: Long): Flow<List<PointEntity>>
    /** The phone's own latest fix. Points that came with a car trip say nothing about the recorder. */
    @Query("SELECT * FROM points WHERE source = 'phone' ORDER BY timeMs DESC LIMIT 1")
    fun latest(): Flow<PointEntity?>
    @Query("SELECT timeMs FROM points WHERE source = 'phone' AND timeMs >= :from AND timeMs < :to ORDER BY timeMs")
    suspend fun phoneTimes(from: Long, to: Long): List<Long>
    @Query("SELECT COUNT(*) FROM points WHERE source = 'phone' AND timeMs >= :from")
    fun countSince(from: Long): Flow<Int>
    @Query("SELECT MIN(timeMs) FROM points") suspend fun firstMs(): Long?
    @Query("DELETE FROM points WHERE timeMs >= :from AND timeMs < :to")
    suspend fun deleteBetween(from: Long, to: Long)
    @Query("DELETE FROM points WHERE timeMs < :before AND source = 'phone'")
    suspend fun deleteOlderThan(before: Long)
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE gone = 0 ORDER BY id") fun all(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories WHERE gone = 0 ORDER BY id") suspend fun allNow(): List<CategoryEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAll(c: List<CategoryEntity>)
    @Insert suspend fun insert(c: CategoryEntity): Long
    @Update suspend fun update(c: CategoryEntity)
    @Query("SELECT * FROM categories WHERE id = :id AND gone = 0") suspend fun byIdNow(id: Long): CategoryEntity?
    @Query("SELECT COUNT(*) FROM categories") suspend fun count(): Int
    /** By the name it has, or had before you renamed or moved it. One you deleted is only found if nothing else is. */
    @Query("SELECT * FROM categories WHERE autoName = :name OR (name = :name AND parentId IS :parentId) ORDER BY gone, parentId IS :parentId DESC, id LIMIT 1")
    suspend fun find(name: String, parentId: Long?): CategoryEntity?
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places") fun all(): Flow<List<PlaceEntity>>
    @Query("SELECT * FROM places") suspend fun allNow(): List<PlaceEntity>
    @Query("SELECT * FROM places WHERE id = :id") fun byId(id: Long): Flow<PlaceEntity?>
    @Query("SELECT * FROM places WHERE id = :id") suspend fun byIdNow(id: Long): PlaceEntity?
    /** Never a private place: looking one up would send where it is to the map service. */
    @Query("SELECT * FROM places WHERE isPrivate = 0 AND (name LIKE 'Place near %' OR osmType IS NULL OR country IS NULL) ORDER BY id DESC LIMIT 200") suspend fun needingNames(): List<PlaceEntity>
    @Query("SELECT * FROM places WHERE zone IS NULL ORDER BY isPrivate LIMIT 500") suspend fun needingZones(): List<PlaceEntity>
    @Query("UPDATE places SET zone = :zone WHERE id = :id") suspend fun setZone(id: Long, zone: String)
    @Insert suspend fun insert(p: PlaceEntity): Long
    @Update suspend fun update(p: PlaceEntity)
    @Query("DELETE FROM places WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE places SET categoryId = :into WHERE categoryId = :from") suspend fun moveCategory(from: Long, into: Long)
}

@Dao
interface VisitDao {
    @Query("SELECT * FROM visits WHERE tags IS NOT NULL ORDER BY startMs") fun tagged(): Flow<List<VisitEntity>>
    @Query("SELECT * FROM visits WHERE endMs > :from AND startMs < :to ORDER BY startMs")
    fun between(from: Long, to: Long): Flow<List<VisitEntity>>
    @Query("SELECT * FROM visits WHERE endMs > :from AND startMs < :to ORDER BY startMs")
    suspend fun betweenNow(from: Long, to: Long): List<VisitEntity>
    @Query("SELECT * FROM visits WHERE id = :id") suspend fun byIdNow(id: Long): VisitEntity?
    @Query("SELECT MAX(endMs) FROM visits") fun lastEnd(): Flow<Long?>
    @Query("SELECT MIN(startMs) FROM visits WHERE startMs >= :at") suspend fun nextStart(at: Long): Long?
    @Query("SELECT MAX(endMs) FROM visits WHERE endMs <= :at") suspend fun previousEnd(at: Long): Long?
    @Query("SELECT * FROM visits ORDER BY startMs") fun all(): Flow<List<VisitEntity>>
    @Query("SELECT * FROM visits ORDER BY startMs") suspend fun allNow(): List<VisitEntity>
    @Query("SELECT * FROM visits WHERE placeId = :placeId ORDER BY startMs DESC") fun forPlace(placeId: Long): Flow<List<VisitEntity>>
    @Query("SELECT * FROM visits WHERE note IS NOT NULL ORDER BY startMs DESC") fun withNotes(): Flow<List<VisitEntity>>
    @Insert suspend fun insertAll(v: List<VisitEntity>)
    @Update suspend fun update(v: VisitEntity)
    @Query("DELETE FROM visits WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE visits SET categoryOverrideId = :into WHERE categoryOverrideId = :from") suspend fun moveCategory(from: Long, into: Long)
    @Query("UPDATE visits SET placeId = :into WHERE placeId = :from") suspend fun movePlace(from: Long, into: Long)
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE endMs > :from AND startMs < :to ORDER BY startMs")
    fun between(from: Long, to: Long): Flow<List<TripEntity>>
    @Query("SELECT * FROM trips ORDER BY startMs") fun all(): Flow<List<TripEntity>>
    @Query("SELECT * FROM trips ORDER BY startMs") suspend fun allNow(): List<TripEntity>
    @Query("SELECT * FROM trips WHERE id = :id") suspend fun byIdNow(id: Long): TripEntity?
    @Query("SELECT MAX(startMs) FROM trips") fun lastStart(): Flow<Long?>
    @Query("SELECT MIN(startMs) FROM trips WHERE startMs >= :at") suspend fun nextStart(at: Long): Long?
    @Query("SELECT MAX(endMs) FROM trips WHERE endMs <= :at") suspend fun previousEnd(at: Long): Long?
    @Query("SELECT * FROM trips WHERE startMs = :startMs LIMIT 1") fun starting(startMs: Long): Flow<TripEntity?>
    @Query("SELECT * FROM trips WHERE endMs > :from AND startMs < :to ORDER BY startMs") suspend fun betweenNow(from: Long, to: Long): List<TripEntity>
    @Update suspend fun update(t: TripEntity)
    @Query("DELETE FROM trips WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM trips WHERE source = :source") suspend fun fromSource(source: String): List<TripEntity>
    @Insert suspend fun insertAll(t: List<TripEntity>)
    @Query("DELETE FROM trips WHERE startMs >= :from AND startMs < :to") suspend fun deleteStartingBetween(from: Long, to: Long)
}

@Dao
interface RemovedDao {
    @Insert suspend fun insertAll(r: List<RemovedEntity>)
    @Update suspend fun update(r: RemovedEntity)
    @Query("SELECT * FROM removed WHERE externalId IS NULL AND endMs > :from AND startMs < :to ORDER BY startMs")
    suspend fun spansBetween(from: Long, to: Long): List<RemovedEntity>
    @Query("DELETE FROM removed WHERE externalId IS NULL AND endMs > :from AND startMs < :to") suspend fun forgetSpans(from: Long, to: Long)
    @Query("SELECT externalId FROM removed WHERE externalId IS NOT NULL") suspend fun externalIds(): List<String>
}

@Dao
interface OutageDao {
    @Insert suspend fun insert(o: OutageEntity)
    @Query("SELECT * FROM outages WHERE endMs > :from AND startMs < :to ORDER BY startMs") suspend fun between(from: Long, to: Long): List<OutageEntity>
    /** The pause you're in, or are about to be past the end of. */
    @Query("SELECT * FROM outages WHERE paused = 1 AND endMs >= :at ORDER BY startMs DESC LIMIT 1") suspend fun pauseAt(at: Long): OutageEntity?
    @Update suspend fun update(o: OutageEntity)
}

@Dao
interface RouteRuleDao {
    @Insert suspend fun insert(r: RouteRuleEntity): Long
    @Query("SELECT * FROM route_rules ORDER BY id") fun all(): Flow<List<RouteRuleEntity>>
    @Query("SELECT * FROM route_rules ORDER BY id") suspend fun allNow(): List<RouteRuleEntity>
    @Query("DELETE FROM route_rules WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface SleepDao {
    @Query("SELECT * FROM sleeps ORDER BY startMs") fun all(): Flow<List<SleepEntity>>
    @Query("SELECT * FROM sleeps ORDER BY startMs") suspend fun allNow(): List<SleepEntity>
    @Insert suspend fun insertAll(s: List<SleepEntity>)
    @Query("DELETE FROM sleeps WHERE wokeMs >= :from AND wokeMs < :to") suspend fun deleteBetween(from: Long, to: Long)
}

@Dao
interface HomeWorkDao {
    @Query("SELECT * FROM home_work ORDER BY day") fun all(): Flow<List<HomeWorkEntity>>
    @Query("SELECT * FROM home_work ORDER BY day") suspend fun allNow(): List<HomeWorkEntity>
    @Insert suspend fun insert(h: HomeWorkEntity): Long
    @Update suspend fun update(h: HomeWorkEntity)
    @Query("DELETE FROM home_work WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface GpsOnDao {
    @Insert suspend fun insert(g: GpsOnEntity)
    @Query("SELECT * FROM gps_on WHERE endMs > :from ORDER BY startMs") suspend fun since(from: Long): List<GpsOnEntity>
    @Query("SELECT MIN(startMs) FROM gps_on") suspend fun firstMs(): Long?
    @Query("DELETE FROM gps_on WHERE endMs < :before") suspend fun deleteOlderThan(before: Long)
}

@Dao
interface JourneyMarkDao {
    @Insert suspend fun insert(m: JourneyMarkEntity)
    @Query("SELECT * FROM journey_marks ORDER BY id") fun all(): Flow<List<JourneyMarkEntity>>
    @Query("SELECT * FROM journey_marks ORDER BY id") suspend fun allNow(): List<JourneyMarkEntity>
    @Query("DELETE FROM journey_marks WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface AwayEditDao {
    @Insert suspend fun insert(e: AwayEditEntity): Long
    @Update suspend fun update(e: AwayEditEntity)
    @Query("SELECT * FROM away_edits ORDER BY id") fun all(): Flow<List<AwayEditEntity>>
    @Query("SELECT * FROM away_edits WHERE id = :id") suspend fun byIdNow(id: Long): AwayEditEntity?
    @Query("DELETE FROM away_edits WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM away_edits ORDER BY id") suspend fun allNow(): List<AwayEditEntity>
}

@Dao
interface ActivityDao {
    @Insert suspend fun insert(a: ActivityEntity)
    @Query("SELECT * FROM activities WHERE timeMs >= :from AND timeMs < :to ORDER BY timeMs")
    suspend fun between(from: Long, to: Long): List<ActivityEntity>
    @Query("DELETE FROM activities WHERE timeMs >= :from AND timeMs < :to") suspend fun deleteBetween(from: Long, to: Long)
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals ORDER BY id") fun all(): Flow<List<GoalEntity>>
    @Query("SELECT * FROM goals ORDER BY id") suspend fun allNow(): List<GoalEntity>
    @Insert suspend fun insert(g: GoalEntity): Long
    @Query("DELETE FROM goals WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface TagDao {
    @Insert suspend fun insert(t: TagEntity): Long
    @Update suspend fun update(t: TagEntity)
    @Query("SELECT * FROM tags ORDER BY name") fun all(): Flow<List<TagEntity>>
    @Query("SELECT * FROM tags ORDER BY name") suspend fun allNow(): List<TagEntity>
    @Query("SELECT * FROM tags WHERE id = :id") suspend fun byIdNow(id: Long): TagEntity?
    @Query("DELETE FROM tags WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface DayTagsDao {
    @Insert suspend fun insert(t: DayTagsEntity): Long
    @Query("SELECT * FROM day_tags ORDER BY day") fun all(): Flow<List<DayTagsEntity>>
    @Query("SELECT * FROM day_tags ORDER BY day") suspend fun allNow(): List<DayTagsEntity>
    @Query("DELETE FROM day_tags WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface ChangeDao {
    @Insert suspend fun insert(c: ChangeEntity): Long
    @Update suspend fun update(c: ChangeEntity)
    @Query("SELECT * FROM changes WHERE atMs >= :fromMs ORDER BY id DESC") fun since(fromMs: Long): Flow<List<ChangeEntity>>
    @Query("SELECT * FROM changes WHERE atMs >= :fromMs ORDER BY id DESC") suspend fun sinceNow(fromMs: Long): List<ChangeEntity>
    @Query("DELETE FROM changes WHERE atMs < :ms") suspend fun deleteOlderThan(ms: Long)
}

@Dao
interface TrackedDao {
    @Query("SELECT * FROM tracked ORDER BY startMs, id") fun all(): Flow<List<TrackedEntity>>
    @Query("SELECT * FROM tracked ORDER BY startMs, id") suspend fun allNow(): List<TrackedEntity>
    @Insert suspend fun insertAll(t: List<TrackedEntity>)
    @Query("DELETE FROM tracked WHERE endMs > :from AND startMs < :to") suspend fun deleteBetween(from: Long, to: Long)
    @Query("UPDATE tracked SET work = :work WHERE activity = :activity") suspend fun setWork(activity: String, work: Boolean)
    @Query("DELETE FROM tracked") suspend fun deleteAll()
}
