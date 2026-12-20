package ru.keegoo.companion.notifications

import ru.keegoo.companion.domain.profile.ReminderDayPeaks
import ru.keegoo.companion.domain.profile.ReminderPeriod
import ru.keegoo.companion.domain.profile.ReminderPreference
import ru.keegoo.companion.domain.profile.timeFor
import java.time.LocalDateTime

internal data class ReminderPlan(val next: LocalDateTime?, val post: Boolean)

internal fun planReminder(
    now: LocalDateTime,
    period: ReminderPeriod,
    preference: ReminderPreference,
    peaks: List<ReminderDayPeaks>,
    delivered: Boolean,
    fromAlarm: Boolean,
    previousPeaks: List<ReminderDayPeaks>? = null,
): ReminderPlan {
    val today = now.toLocalDate()
    val time = preference.timeFor(period, today, peaks) ?: return ReminderPlan(null, false)
    val due = today.atTime(time)
    if (now.isBefore(due)) return ReminderPlan(due, false)
    val previousDue = previousPeaks?.let { preference.timeFor(period, today, it) }?.let(today::atTime)
    if (!delivered && previousDue != null && previousDue.isAfter(now)) {
        // A newly learned time already passed. Keep the pending reminder for today.
        return ReminderPlan(previousDue, false)
    }
    val tomorrow = today.plusDays(1)
    val next = preference.timeFor(period, tomorrow, peaks)?.let(tomorrow::atTime)
    return ReminderPlan(next, fromAlarm && !delivered)
}
