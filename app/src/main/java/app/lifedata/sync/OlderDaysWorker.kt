package app.lifedata.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.lifedata.feed.FeedPrefs
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Sends the file about every older day to Dropbox, when you ask for it. Android stops a job after
 * ten minutes, and years of days take longer, so each run carries on from the day the last one reached.
 */
class OlderDaysWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val feed = FeedPrefs(applicationContext); val run = inputData.getLong(RUN, 0); val had = feed.older.sent
        return try {
            DropboxSync(applicationContext).sendOlderDays(run)
            Result.success()
        } catch (e: CancellationException) {
            throw e // Out of time or offline: Android runs it again. Or you stopped it.
        } catch (e: Throwable) {
            val now = feed.older
            when {
                now.run != run -> Result.success()
                // Dropbox asks for a pause now and then. As long as days are getting through, keep going.
                now.sent > had || runAttemptCount < 5 -> Result.retry()
                else -> { feed.older = now.copy(run = 0, problem = e.message ?: e.javaClass.simpleName); Result.failure() }
            }
        }
    }

    companion object {
        private const val NAME = "older-days"
        private const val RUN = "run"

        /** Starts from yesterday, or carries on from where a send that failed got to. */
        fun start(context: Context) {
            val feed = FeedPrefs(context); val was = feed.older; val run = System.currentTimeMillis()
            feed.older = if (was.before != null) was.copy(run = run, problem = null) else FeedPrefs.Older(run, LocalDate.now(), 0, 0, null, was.doneMs)
            val req = OneTimeWorkRequestBuilder<OlderDaysWorker>()
                .setInputData(workDataOf(RUN to run))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, req)
        }

        /** Ends a send, if one is going. The next one starts from the beginning. */
        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
            val feed = FeedPrefs(context)
            feed.older = FeedPrefs.Older(0, null, 0, 0, null, feed.older.doneMs)
        }
    }
}
