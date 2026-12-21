package ru.keegoo.companion.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.keegoo.companion.data.collector.UsageStatsCollector
import ru.keegoo.companion.data.prefs.reminderHabitHistory
import ru.keegoo.companion.data.prefs.saveReminderHabitHistory
import ru.keegoo.companion.domain.profile.HABIT_HISTORY_DAYS
import ru.keegoo.companion.notifications.NotificationScheduler
import java.time.LocalDate
import java.time.ZoneId

@HiltWorker
class ReminderHabitWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val usage: UsageStatsCollector,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!usage.hasPermission()) return@withContext Result.success()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val old = applicationContext.reminderHabitHistory()
        val sameZone = old.zone == zone.id
        if (sameZone && old.collectedOn == today) return@withContext Result.success()

        val oldest = today.minusDays(HABIT_HISTORY_DAYS)
        // After a zone change, resume with the first full day in the new zone.
        val since = when {
            sameZone -> old.since ?: oldest
            old.zone != null -> today.plusDays(1)
            else -> oldest
        }
        val previous = old.collectedOn?.takeIf { sameZone } ?: oldest
        val from = maxOf(oldest, since, previous.minusDays(2))
        val newPeaks = if (from < today) {
            runCatching { usage.reminderPeaks(from, today, zone) }.getOrNull()
                ?: return@withContext Result.success()
        } else emptyList()
        if (ZoneId.systemDefault() != zone) return@withContext Result.success()

        val days = old.peaks.filter { sameZone && it.date >= oldest && it.date < today }
            .associateBy { it.date }.toMutableMap()
        for (peak in newPeaks) {
            val saved = days[peak.date]
            days[peak.date] = peak.copy(morning = saved?.morning ?: peak.morning, evening = saved?.evening ?: peak.evening)
        }
        applicationContext.saveReminderHabitHistory(zone.id, since, today, days.values.toList())
        NotificationScheduler.scheduleReminders(applicationContext, previousPeaks = old.peaks.takeIf { sameZone }.orEmpty())
        Result.success()
    }

    companion object {
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "reminder_habit", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ReminderHabitWorker>().build(),
            )
        }
    }
}
