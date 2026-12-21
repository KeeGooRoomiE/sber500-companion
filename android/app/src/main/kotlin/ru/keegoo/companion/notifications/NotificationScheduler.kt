package ru.keegoo.companion.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import ru.keegoo.companion.data.api.model.ReminderSnapshot
import ru.keegoo.companion.data.collector.hasUsageAccess
import ru.keegoo.companion.data.prefs.ReminderConfig
import ru.keegoo.companion.data.prefs.claimDailyEvent
import ru.keegoo.companion.data.prefs.isMorningDeliveredToday
import ru.keegoo.companion.data.prefs.isOnboarded
import ru.keegoo.companion.data.prefs.markMorningDelivered
import ru.keegoo.companion.data.prefs.migrateReminderModes
import ru.keegoo.companion.data.prefs.profileAnswersNow
import ru.keegoo.companion.data.prefs.reminderHabitHistory
import ru.keegoo.companion.data.prefs.todayCheckIn
import ru.keegoo.companion.work.DailyCollectWorker
import ru.keegoo.companion.work.ReminderHabitWorker
import ru.keegoo.companion.domain.profile.ReminderDayPeaks
import ru.keegoo.companion.domain.profile.ReminderMode
import ru.keegoo.companion.domain.profile.ReminderPeriod
import ru.keegoo.companion.domain.profile.ReminderPreference
import ru.keegoo.companion.domain.profile.preference
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

private const val TAG = "Reminders"

/** How long the alarm path waits for the server before falling back to the local forecast. */
private const val SERVER_TEXT_BUDGET_MS = 7_000L
private const val EVENING_TEXT_BUDGET_MS = 5_000L

enum class ReminderKind { Morning, Evening, Midday }

/**
 * Daily reminders, on AlarmManager rather than WorkManager.
 *
 * WorkManager is the wrong tool for "fire at a particular time": it explicitly lets the system
 * defer work, and App Standby then defers a rarely-opened app to roughly one job a day at a
 * moment of the system's choosing. Measured on a real device: 16 hours, not a single background
 * execution — so neither the forecast nor the check-in ever arrived.
 *
 * AlarmManager's *AndAllowWhileIdle alarms are the documented exception to Doze, which is
 * exactly the guarantee this needs. Exact ones need permission from Android 12; without it the
 * inexact variant still pierces Doze, just with looser timing, so the feature degrades instead
 * of disappearing.
 *
 * The alarm only reads the cached activity peaks. WorkManager updates them outside the deadline
 * of the receiver. Exact mode and the fallback use the saved anchor.
 *
 * Alarms do not survive a reboot the way WorkManager does, so [BootReceiver] re-arms them.
 */
object NotificationScheduler {
    private val scheduling = Mutex()

    const val ACTION_REMIND = "ru.keegoo.companion.ACTION_REMIND"
    const val EXTRA_KIND = "kind"

    /** Called on app start and after boot: (re-)arms both reminders. */
    suspend fun ensureScheduled(context: Context) {
        context.migrateReminderModes()
        scheduleReminders(context)
        scheduleMidday(context)
        enqueueHabitRefresh(context)
    }

    internal suspend fun scheduleReminders(context: Context, previousPeaks: List<ReminderDayPeaks>? = null) {
        planAndSchedule(context, ReminderKind.Morning, ReminderPeriod.Morning, previousPeaks = previousPeaks)
        planAndSchedule(context, ReminderKind.Evening, ReminderPeriod.Evening, previousPeaks = previousPeaks)
    }

    internal suspend fun enqueueHabitRefresh(context: Context) {
        if (!context.hasUsageAccess()) return
        val answers = context.profileAnswersNow()
        if (ReminderPeriod.entries.any { it.preference(answers).mode == ReminderMode.Habit }) {
            ReminderHabitWorker.enqueue(context)
        }
    }

    /**
     * Arms the midday collection for its next moment, or disarms it when the config turns it
     * off. The moment is deterministic per day and install, so calling this on every app start
     * lands on the same minute instead of pushing the alarm around.
     */
    fun scheduleMidday(context: Context) {
        if (!ReminderConfig.midday(context).enabled) {
            (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)
                ?.cancel(pendingIntent(context, ReminderKind.Midday))
            return
        }
        scheduleAt(context, ReminderKind.Midday, nextMiddayAfter(context, LocalDateTime.now()))
    }

    /** The first midday moment after [now]: today's if still ahead, otherwise tomorrow's. */
    internal fun nextMiddayAfter(context: Context, now: LocalDateTime): LocalDateTime {
        val cfg = ReminderConfig.midday(context)
        val salt = ReminderConfig.salt(context)
        val today = MiddayPlan.timeFor(now.toLocalDate(), cfg.centerMin, cfg.deltaMin, salt)
            .let { now.toLocalDate().atTime(it) }
        if (today.isAfter(now)) return today
        val tomorrow = now.toLocalDate().plusDays(1)
        return tomorrow.atTime(MiddayPlan.timeFor(tomorrow, cfg.centerMin, cfg.deltaMin, salt))
    }

    private fun pendingIntent(context: Context, kind: ReminderKind): PendingIntent =
        PendingIntent.getBroadcast(
            context, kind.ordinal,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_REMIND)
                .setPackage(context.packageName)
                .putExtra(EXTRA_KIND, kind.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun cancel(context: Context, kind: ReminderKind) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(context, kind))
    }

    internal suspend fun preference(context: Context, period: ReminderPeriod): ReminderPreference =
        period.preference(
            context.profileAnswersNow(),
            if (period == ReminderPeriod.Evening) ReminderConfig.eveningDefault(context) else period.defaultTime,
        )

    internal suspend fun planAndSchedule(
        context: Context,
        kind: ReminderKind,
        period: ReminderPeriod,
        fromAlarm: Boolean = false,
        previousPeaks: List<ReminderDayPeaks>? = null,
    ): Boolean = scheduling.withLock {
        val settings = preference(context, period)
        if (settings.mode == ReminderMode.Off) {
            cancel(context, kind)
            return@withLock false
        }
        val zone = ZoneId.systemDefault()
        val peaks = if (settings.mode == ReminderMode.Habit && context.hasUsageAccess()) {
            val stored = context.reminderHabitHistory()
            stored.peaks.takeIf { stored.zone == zone.id }.orEmpty()
        } else emptyList()
        val delivered = if (period == ReminderPeriod.Morning) context.isMorningDeliveredToday()
            else context.todayCheckIn().first() != null
        val plan = planReminder(LocalDateTime.now(zone), period, settings, peaks, delivered, fromAlarm, previousPeaks)
        plan.next?.let { scheduleAt(context, kind, it) }
        plan.post
    }

    /** Arms [kind] for an exact moment. */
    fun scheduleAt(context: Context, kind: ReminderKind, at: LocalDateTime) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = pendingIntent(context, kind)
        // Exact needs SCHEDULE_EXACT_ALARM from Android 12 and the person can revoke it.
        // The inexact variant needs nothing and still fires in Doze, so it is a real fallback
        // rather than a silent failure.
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
        }.onFailure {
            // SecurityException if the permission was revoked between the check and the call.
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent) }
        }
        Log.d(TAG, "armed $kind for $at (exact=$exact)")
    }

}

/** The morning forecast as a notification: the server text if ready, a local copy otherwise. */
suspend fun postMorningForecast(context: Context) {
    val date = LocalDate.now()
    val settings = NotificationScheduler.preference(context, ReminderPeriod.Morning)
    if (settings.mode == ReminderMode.Off) return
    val entryPoint = EntryPointAccessors
        .fromApplication(context.applicationContext, CheckInEntryPoint::class.java)
    // A BroadcastReceiver gets roughly ten seconds, while the API client allows 15 s to connect
    // and 30 s to read. Waiting the full time risks the process dying with nothing shown, so the
    // server text gets a short window and the local forecast goes out if it misses it.
    val morning = withTimeoutOrNull(SERVER_TEXT_BUDGET_MS) {
        val snapshot = entryPoint.collectReminderSnapshot(includeHourly = false)
        entryPoint.repository().getMorning(snapshot, background = true).getOrNull()?.takeIf { it.message.isNotBlank() }
    }
    if (LocalDate.now() != date || context.isMorningDeliveredToday() ||
        NotificationScheduler.preference(context, ReminderPeriod.Morning) != settings
    ) return
    if (morning == null) {
        showMorningNotification(context)
    } else {
        // Follow-up buttons only under a real server forecast: there is nothing to ask a local copy about.
        val chips = if (ReminderConfig.flag(context, "shade_followup", true)) morning.followups.orEmpty() else emptyList()
        showMorningNotification(
            context, NotificationCopy("Прогноз на сегодня", morning.message),
            date = morning.date, chips = chips,
        )
    }
    context.markMorningDelivered()
}

private fun CheckInEntryPoint.collectReminderSnapshot(includeHourly: Boolean): ReminderSnapshot? {
    val zone = ZoneId.systemDefault()
    val captured = ZonedDateTime.now(zone)
    val start = captured.toLocalDate().atStartOfDay(zone).toInstant()
    val usage = runCatching { usageStats().collect(start.toEpochMilli(), captured.toInstant().toEpochMilli()) }
        .getOrNull() ?: return null
    return ReminderSnapshot(
        captured = captured,
        firstUnlock = usage.firstUnlock,
        hourlyScreen = usage.screenMinutesByHour.takeIf { includeHourly && it.size == 24 },
    )
}

private suspend fun postEveningCheckIn(context: Context) {
    val date = LocalDate.now()
    val settings = NotificationScheduler.preference(context, ReminderPeriod.Evening)
    if (settings.mode == ReminderMode.Off || context.todayCheckIn().first() != null) return
    val entryPoint = EntryPointAccessors.fromApplication(context, CheckInEntryPoint::class.java)
    val response = withTimeoutOrNull(EVENING_TEXT_BUDGET_MS) {
        val snapshot = entryPoint.collectReminderSnapshot(includeHourly = true) ?: return@withTimeoutOrNull null
        entryPoint.repository().eveningReminder(snapshot).getOrNull()
    }
    if (LocalDate.now() != date || response?.skip == true || context.todayCheckIn().first() != null ||
        NotificationScheduler.preference(context, ReminderPeriod.Evening) != settings
    ) return
    if (context.claimDailyEvent("evening_reminder")) {
        showCheckinNotification(context, continuation = response?.text?.takeIf { it.isNotBlank() })
    }
}

/** Fires the reminder and immediately arms the next one — an alarm is a one-shot. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NotificationScheduler.ACTION_REMIND) return
        val kind = intent.getStringExtra(NotificationScheduler.EXTRA_KIND)
            ?.let { runCatching { ReminderKind.valueOf(it) }.getOrNull() } ?: return

        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Arm the next alarm BEFORE any network work. goAsync() buys a receiver only
                // about ten seconds, while fetching the forecast can take far longer than that
                // (15 s connect + 30 s read). If the process is killed mid-request, the chain
                // must already have its next link — otherwise the reminders stop for good until
                // the app is opened or the phone reboots.
                when (kind) {
                    ReminderKind.Morning -> {
                        val post = NotificationScheduler.planAndSchedule(app, kind, ReminderPeriod.Morning, fromAlarm = true)
                        NotificationScheduler.enqueueHabitRefresh(app)
                        if (post && app.claimDailyEvent("morning_reminder")) {
                            DailyCollectWorker.enqueueOnce(app)
                            postMorningForecast(app)
                        }
                    }
                    ReminderKind.Midday -> {
                        // Next link first, as for the others: the chain must survive a killed process.
                        NotificationScheduler.scheduleAt(
                            app, kind, NotificationScheduler.nextMiddayAfter(app, LocalDateTime.now()),
                        )
                        if (ReminderConfig.midday(app).enabled && app.isOnboarded()) {
                            DailyCollectWorker.enqueueOnce(app)
                        }
                    }
                    ReminderKind.Evening -> {
                        val post = NotificationScheduler.planAndSchedule(app, kind, ReminderPeriod.Evening, fromAlarm = true)
                        NotificationScheduler.enqueueHabitRefresh(app)
                        // Today's data goes up now, so tomorrow's forecast has something to be
                        // built from — the periodic collector cannot be relied on for that.
                        DailyCollectWorker.enqueueOnce(app)
                        if (post) postEveningCheckIn(app)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "reminder $kind failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Keep local wall-clock reminders after reboot, updates and clock changes. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Unit
            else -> return
        }
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                NotificationScheduler.ensureScheduled(app)
            } finally {
                pending.finish()
            }
        }
    }
}
