package ru.keegoo.companion.domain.profile

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.math.roundToInt

enum class ReminderMode(val label: String) {
    Habit("По привычке"),
    Exact("Точное время"),
    Off("Выключено"),
}

enum class ReminderPeriod(val timeKey: String, val modeKey: String, val defaultTime: LocalTime) {
    Morning(ProfileIds.MORNING_TIME, ProfileIds.MORNING_REMINDER_MODE, DefaultMorningTime),
    Evening(ProfileIds.EVENING_TIME, ProfileIds.EVENING_REMINDER_MODE, DefaultEveningTime),
}

data class ReminderPreference(val mode: ReminderMode, val anchor: LocalTime) {
    val windowStart: LocalTime get() = anchor.minusMinutes(30)
    val windowEnd: LocalTime get() = anchor.plusMinutes(30)
}

internal data class ReminderDayPeaks(val date: LocalDate, val morning: Int?, val evening: Int?) {
    fun minute(period: ReminderPeriod): Int? = when (period) {
        ReminderPeriod.Morning -> morning
        ReminderPeriod.Evening -> evening
    }
}

internal const val HABIT_HISTORY_DAYS = 30L
private const val MIN_HABIT_DAYS = 7
private const val MINUTES_PER_DAY = 1440
private const val WINDOW_RADIUS = 30

fun ReminderPeriod.preference(answers: Map<String, String>, fallback: LocalTime = defaultTime): ReminderPreference {
    val time = answers[timeKey]
    val legacy = legacyReminderMode(time)
    val mode = if (legacy == ReminderMode.Off) legacy
        else ReminderMode.entries.firstOrNull { it.name == answers[modeKey] } ?: legacy
    return ReminderPreference(mode, parseTime(time) ?: fallback)
}

internal fun legacyReminderMode(answer: String?): ReminderMode =
    when (answer?.trim()?.lowercase()) {
        "выключено", "не присылать", "отключено", "off", "disabled" -> ReminderMode.Off
        else -> ReminderMode.Habit
    }

internal fun ReminderPreference.timeFor(
    period: ReminderPeriod,
    date: LocalDate,
    peaks: List<ReminderDayPeaks>,
): LocalTime? {
    if (mode == ReminderMode.Off) return null
    if (mode == ReminderMode.Exact) return anchor
    val center = anchor.hour * 60 + anchor.minute
    val oldest = date.minusDays(HABIT_HISTORY_DAYS)
    val daily = peaks.asSequence()
        .filter { it.date >= oldest && it.date < date }
        .distinctBy { it.date }
        .mapNotNull { it.minute(period) }
        .map { center + Math.floorMod(it - center + 720, MINUTES_PER_DAY) - 720 }
        .sorted()
        .toList()
    if (daily.size < MIN_HABIT_DAYS) return anchor
    val median = (daily[daily.size / 2] + daily[(daily.size - 1) / 2]) / 2.0
    val from = center - WINDOW_RADIUS
    val until = center + WINDOW_RADIUS
    val rounded = (median.coerceIn(from.toDouble(), until.toDouble()) / 5).roundToInt() * 5
    // Both endpoints can be off the five-minute grid when the person chose a custom minute.
    val first = -Math.floorDiv(-from, 5) * 5
    val last = Math.floorDiv(until, 5) * 5
    val minute = Math.floorMod(rounded.coerceIn(first, last), MINUTES_PER_DAY)
    return LocalTime.of(minute / 60, minute % 60)
}

internal fun dailyReminderPeaks(unlocks: Sequence<ZonedDateTime>): List<ReminderDayPeaks> {
    val bucketsByDay = mutableMapOf<LocalDate, IntArray>()
    for (unlock in unlocks) {
        val buckets = bucketsByDay.getOrPut(unlock.toLocalDate()) { IntArray(96) }
        buckets[unlock.hour * 4 + unlock.minute / 15]++
    }
    return bucketsByDay.map { (date, buckets) ->
        fun peak(hours: IntRange): Int? {
            val bucket = (hours.first * 4 until (hours.last + 1) * 4).maxByOrNull { buckets[it] }
            return bucket?.takeIf { buckets[it] > 0 }?.let { it * 15 + 7 }
        }
        ReminderDayPeaks(date, morning = peak(5..11), evening = peak(17..23))
    }
}
