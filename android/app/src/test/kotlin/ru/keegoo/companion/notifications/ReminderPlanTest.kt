package ru.keegoo.companion.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.keegoo.companion.domain.profile.ReminderDayPeaks
import ru.keegoo.companion.domain.profile.MorningOnWake
import ru.keegoo.companion.domain.profile.ReminderMode
import ru.keegoo.companion.domain.profile.ReminderPeriod
import ru.keegoo.companion.domain.profile.ReminderPreference
import ru.keegoo.companion.domain.profile.dailyReminderPeaks
import ru.keegoo.companion.domain.profile.preference
import ru.keegoo.companion.domain.profile.timeFor
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ReminderPlanTest {
    private val date = LocalDate.of(2026, 12, 21)
    private val evening = ReminderPeriod.Evening
    private val anchor = LocalTime.of(21, 15)
    private val habit = ReminderPreference(ReminderMode.Habit, anchor)

    @Test
    fun migrationUsesExistingTimeAndRespectsOffAndExactModes() {
        val morning = ReminderPeriod.Morning
        assertEquals(
            ReminderPreference(ReminderMode.Habit, LocalTime.of(7, 40)),
            morning.preference(mapOf(morning.timeKey to MorningOnWake)),
        )
        assertEquals(habit, evening.preference(mapOf(evening.timeKey to "21:15")))
        assertEquals(ReminderMode.Off, evening.preference(mapOf(evening.timeKey to "Выключено")).mode)
        assertEquals(
            ReminderMode.Off,
            evening.preference(mapOf(evening.timeKey to "Выключено", evening.modeKey to "Habit")).mode,
        )
        val saved = mapOf(evening.timeKey to "21:15", evening.modeKey to "Exact")
        val exact = evening.preference(saved)
        assertEquals(ReminderMode.Exact, exact.mode)
        assertEquals(anchor, exact.timeFor(evening, date, days(7, 22 * 60)))
        assertEquals(LocalTime.of(20, 45), habit.windowStart)
        assertEquals(LocalTime.of(21, 45), habit.windowEnd)
    }

    @Test
    fun adaptsOnlyWithSevenCoveredCompletedDaysAndKeepsAnchor() {
        val six = days(6, 20 * 60 + 52)
        val outOfRange = listOf(
            ReminderDayPeaks(date, null, 20 * 60),
            ReminderDayPeaks(date.minusDays(31), null, 20 * 60),
            six.first(),
        )
        assertEquals(anchor, habit.timeFor(evening, date, six + outOfRange))
        val withSeven = six + ReminderDayPeaks(date.minusDays(7), null, 22 * 60)
        assertEquals(LocalTime.of(20, 50), habit.timeFor(evening, date, withSeven))
        assertEquals(LocalTime.of(21, 45), habit.timeFor(evening, date, days(7, 22 * 60)))
        assertEquals(anchor, habit.anchor)
    }

    @Test
    fun roundsInsideCustomAndOvernightWindows() {
        val custom = habit.copy(anchor = LocalTime.of(21, 17))
        assertEquals(LocalTime.of(21, 45), custom.timeFor(evening, date, days(7, 22 * 60)))
        val overnight = habit.copy(anchor = LocalTime.of(0, 10))
        assertEquals(LocalTime.of(23, 40), overnight.timeFor(evening, date, days(7, 22 * 60)))
    }

    @Test
    fun selectsOnePeakPerPartOfTheDay() {
        val zone = ZoneId.of("Asia/Novokuznetsk")
        val events = sequenceOf(
            date.atTime(7, 9), date.atTime(8, 1), date.atTime(8, 7),
            date.atTime(12, 1), date.atTime(12, 4), date.atTime(20, 18),
        ).map { it.atZone(zone) }
        assertEquals(listOf(ReminderDayPeaks(date, 8 * 60 + 7, 20 * 60 + 22)), dailyReminderPeaks(events))
    }

    @Test
    fun alarmSchedulesNextDayAndSuppressesCompletedOrDisabledReminder() {
        val before = planReminder(date.atTime(21, 14), evening, habit, emptyList(), delivered = false, fromAlarm = true)
        assertEquals(date.atTime(anchor), before.next)
        assertFalse(before.post)
        val due = planReminder(date.atTime(anchor), evening, habit, emptyList(), delivered = false, fromAlarm = true)
        assertEquals(date.plusDays(1).atTime(anchor), due.next)
        assertTrue(due.post)
        val answered = planReminder(date.atTime(anchor), evening, habit, emptyList(), delivered = true, fromAlarm = true)
        assertFalse(answered.post)
        val off = planReminder(date.atTime(anchor), evening, habit.copy(mode = ReminderMode.Off), emptyList(), false, true)
        assertNull(off.next)
        assertFalse(off.post)
    }

    @Test
    fun lateHabitRefreshKeepsThePendingReminderForToday() {
        val now = date.atTime(21, 0)
        val learned = days(7, 20 * 60 + 50)
        val plan = planReminder(now, evening, habit, learned, delivered = false, fromAlarm = false, previousPeaks = emptyList())
        assertEquals(date.atTime(anchor), plan.next)
        assertFalse(plan.post)
        assertTrue(planReminder(date.atTime(anchor), evening, habit, learned, delivered = false, fromAlarm = true).post)
    }

    private fun days(count: Int, minute: Int): List<ReminderDayPeaks> =
        (1..count).map { ReminderDayPeaks(date.minusDays(it.toLong()), null, minute) }
}
