package ru.keegoo.companion.data.prefs

import java.time.LocalTime
import java.time.LocalDateTime
import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import ru.keegoo.companion.domain.model.DayFeel
import ru.keegoo.companion.domain.profile.GenQuestionPrefix
import ru.keegoo.companion.domain.profile.GenQuestionTextPrefix
import ru.keegoo.companion.domain.profile.genQuestionId
import ru.keegoo.companion.domain.profile.ReminderDayPeaks
import ru.keegoo.companion.domain.profile.ReminderPeriod
import ru.keegoo.companion.domain.profile.ReminderPreference
import ru.keegoo.companion.domain.profile.legacyReminderMode
import java.time.format.DateTimeFormatter
import java.time.LocalDate

private val Context.appPrefs by preferencesDataStore(name = "companion_prefs")
private val KEY_ONBOARDED = booleanPreferencesKey("onboarded")
// History (last 7 days) was sent once with usage access — day-0 forecast has something to work with
private val KEY_BACKFILLED = booleanPreferencesKey("history_backfilled")

// Today's check-in, kept locally so Home knows it's done (also when answered from the notification)
private val KEY_CHECKIN_DATE = stringPreferencesKey("checkin_date")
private val KEY_CHECKIN_FEEL = stringPreferencesKey("checkin_feel")
private val KEY_CHECKIN_TAGS = stringSetPreferencesKey("checkin_tags")
private val KEY_CHECKIN_NOTE = stringPreferencesKey("checkin_note")

private const val PROFILE_PREFIX = "profile_"

// The morning forecast reached the person today (notification or opened in the app)
private val KEY_MORNING_DELIVERED = stringPreferencesKey("morning_delivered_date")

// «Меня можно обновить» closed for this version on this date — asked again after a few days
private val KEY_UPDATE_DISMISSED_VERSION = stringPreferencesKey("update_dismissed_version")
private val KEY_UPDATE_DISMISSED_DATE = stringPreferencesKey("update_dismissed_date")

/** The update toast was closed for [version] less than [days] days ago. */
suspend fun Context.isUpdateDismissed(version: String, days: Long): Boolean {
    val p = appPrefs.data.first()
    if (p[KEY_UPDATE_DISMISSED_VERSION] != version) return false
    val date = p[KEY_UPDATE_DISMISSED_DATE]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
    return date.plusDays(days).isAfter(LocalDate.now())
}

suspend fun Context.dismissUpdate(version: String) {
    appPrefs.edit {
        it[KEY_UPDATE_DISMISSED_VERSION] = version
        it[KEY_UPDATE_DISMISSED_DATE] = LocalDate.now().toString()
    }
}

// The update notification already went out for this version — the background check runs twice
// a day, and the same version must not be announced again and again.
private val KEY_UPDATE_NOTIFIED_VERSION = stringPreferencesKey("update_notified_version")

suspend fun Context.wasUpdateNotified(version: String): Boolean =
    appPrefs.data.first()[KEY_UPDATE_NOTIFIED_VERSION] == version

suspend fun Context.markUpdateNotified(version: String) {
    appPrefs.edit { it[KEY_UPDATE_NOTIFIED_VERSION] = version }
}

// The first forecast this install ever showed — reported to analytics once, never again.
private val KEY_FIRST_FORECAST_REPORTED = stringPreferencesKey("first_forecast_reported")

/** True the first time it is called for this install; false ever after. */
suspend fun Context.claimFirstForecast(): Boolean {
    if (appPrefs.data.first()[KEY_FIRST_FORECAST_REPORTED] != null) return false
    appPrefs.edit { it[KEY_FIRST_FORECAST_REPORTED] = LocalDate.now().toString() }
    return true
}

/**
 * True the first time it is called for [name] today, false for the rest of the day. For analytics
 * events that mean «happened today», not «happened again» (Home refreshes on every return).
 */
suspend fun Context.claimDailyEvent(name: String): Boolean {
    val key = stringPreferencesKey("event_day_$name")
    val today = LocalDate.now().toString()
    var claimed = false
    appPrefs.edit { prefs ->
        if (prefs[key] != today) {
            prefs[key] = today
            claimed = true
        }
    }
    return claimed
}

suspend fun Context.isMorningDeliveredToday(): Boolean =
    appPrefs.data.first()[KEY_MORNING_DELIVERED] == LocalDate.now().toString()

suspend fun Context.markMorningDelivered() {
    appPrefs.edit { it[KEY_MORNING_DELIVERED] = LocalDate.now().toString() }
}

private val KEY_REVIEW_NOTIFIED = stringPreferencesKey("review_notified_date")

suspend fun Context.wasReviewNotifiedToday(): Boolean =
    appPrefs.data.first()[KEY_REVIEW_NOTIFIED] == LocalDate.now().toString()

suspend fun Context.markReviewNotified() {
    appPrefs.edit { it[KEY_REVIEW_NOTIFIED] = LocalDate.now().toString() }
}

/**
 * «Уточнить» under «Твой профиль» — answering it once a day regenerates the profile text with
 * the new fact folded in. Resets at midnight like the other day-scoped flags here.
 */
private val KEY_PROFILE_CLARIFIED = stringPreferencesKey("profile_clarified_date")

suspend fun Context.wasProfileClarifiedToday(): Boolean =
    appPrefs.data.first()[KEY_PROFILE_CLARIFIED] == LocalDate.now().toString()

suspend fun Context.markProfileClarified() {
    appPrefs.edit { it[KEY_PROFILE_CLARIFIED] = LocalDate.now().toString() }
}

/** Fresh generated questions in one day — tied to actually answering one, not to how many
 *  times the screen is opened. The server mirrors the same number (3 cache slots a day). */
const val MaxGenQuestionSlotsPerDay = 3

private val KEY_GEN_SLOT_DATE = stringPreferencesKey("gen_question_slot_date")
private val KEY_GEN_SLOT = androidx.datastore.preferences.core.intPreferencesKey("gen_question_slot")

/** Which slot (1..3) to ask the server for today. Resets to 1 on a new day. */
suspend fun Context.genQuestionSlotToday(): Int {
    val p = appPrefs.data.first()
    return if (p[KEY_GEN_SLOT_DATE] == LocalDate.now().toString()) (p[KEY_GEN_SLOT] ?: 1) else 1
}

/** Stores the answer and advances the slot together, once even when a message is retried. */
suspend fun Context.saveGeneratedProfileAnswer(question: String, answer: String, date: LocalDate) {
    val id = genQuestionId(question)
    val key = stringPreferencesKey(PROFILE_PREFIX + id)
    val textKey = stringPreferencesKey(PROFILE_PREFIX + GenQuestionTextPrefix + id.removePrefix(GenQuestionPrefix))
    val today = LocalDate.now().toString()
    appPrefs.edit { preferences ->
        val isFirstAnswer = preferences[key] == null
        preferences[key] = answer
        preferences[textKey] = question
        if (isFirstAnswer && date.toString() == today) {
            val currentSlot = if (preferences[KEY_GEN_SLOT_DATE] == today) preferences[KEY_GEN_SLOT] ?: 1 else 1
            preferences[KEY_GEN_SLOT_DATE] = today
            preferences[KEY_GEN_SLOT] = (currentSlot + 1).coerceAtMost(MaxGenQuestionSlotsPerDay + 1)
        }
    }
}

/**
 * Fresh orb-tap reactions in one day — each slot is tied to a different fact on the server, so
 * this only ever advances on an actual tap flurry, never just because the screen opened.
 */
const val MaxOrbTapSlotsPerDay = 5

private val KEY_ORB_SLOT_DATE = stringPreferencesKey("orb_tap_slot_date")
private val KEY_ORB_SLOT = androidx.datastore.preferences.core.intPreferencesKey("orb_tap_slot")

/** Which slot (1..5) to ask the server for next. Resets to 1 on a new day. */
suspend fun Context.orbTapSlotToday(): Int {
    val p = appPrefs.data.first()
    return if (p[KEY_ORB_SLOT_DATE] == LocalDate.now().toString()) (p[KEY_ORB_SLOT] ?: 1) else 1
}

/** Moves to the next slot and returns it — called once per flurry, success or not: the call
 *  (or the attempt) is already spent either way. */
suspend fun Context.advanceOrbTapSlot(): Int {
    val next = orbTapSlotToday() + 1
    appPrefs.edit {
        it[KEY_ORB_SLOT_DATE] = LocalDate.now().toString()
        it[KEY_ORB_SLOT] = next
    }
    return next
}

suspend fun Context.isOnboarded(): Boolean = appPrefs.data.first()[KEY_ONBOARDED] ?: false

suspend fun Context.isBackfilled(): Boolean = appPrefs.data.first()[KEY_BACKFILLED] ?: false

suspend fun Context.setBackfilled() {
    appPrefs.edit { it[KEY_BACKFILLED] = true }
}

suspend fun Context.setOnboarded() {
    appPrefs.edit { it[KEY_ONBOARDED] = true }
}

suspend fun Context.resetOnboarded() {
    appPrefs.edit { it[KEY_ONBOARDED] = false }
}

data class LocalCheckIn(val feel: DayFeel, val tags: Set<String>, val note: String?)

/** Today's check-in or null. Yesterday's answer doesn't count. */
/**
 * The day a check-in is about — the one the person has just lived through.
 *
 * Between midnight and 05:00 that is still yesterday. Someone who opens the app at 00:01 means
 * the evening they just had, not the day that is one minute old; and without this the answer
 * given at 22:00 looked unanswered again an hour later. 05:00 is the same night/day boundary
 * the morning reminder uses, so the app draws the line in one place only.
 */
fun checkInDay(now: LocalDateTime = LocalDateTime.now()): LocalDate =
    if (now.toLocalTime() < DAY_STARTS_AT) now.toLocalDate().minusDays(1) else now.toLocalDate()

val DAY_STARTS_AT: LocalTime = LocalTime.of(5, 0)

fun Context.todayCheckIn(): Flow<LocalCheckIn?> = appPrefs.data.map { p ->
    if (p[KEY_CHECKIN_DATE] != checkInDay().toString()) return@map null
    val feel = p[KEY_CHECKIN_FEEL]?.let { runCatching { DayFeel.valueOf(it) }.getOrNull() } ?: return@map null
    LocalCheckIn(feel, p[KEY_CHECKIN_TAGS].orEmpty(), p[KEY_CHECKIN_NOTE])
}

private val KEY_CHECKIN_COUNT = androidx.datastore.preferences.core.intPreferencesKey("checkin_count")
private val KEY_CHECKIN_COUNTED = stringPreferencesKey("checkin_counted_date")

/** How many different days were marked on this phone (since the build that started counting). */
fun Context.checkInCount(): Flow<Int> = appPrefs.data.map { it[KEY_CHECKIN_COUNT] ?: 0 }

suspend fun Context.saveCheckIn(feel: DayFeel, tags: Set<String>, note: String? = null) {
    appPrefs.edit {
        // One per day: changing the answer or adding tags is the same mark.
        val day = checkInDay().toString()
        if (it[KEY_CHECKIN_COUNTED] != day) {
            it[KEY_CHECKIN_COUNTED] = day
            it[KEY_CHECKIN_COUNT] = (it[KEY_CHECKIN_COUNT] ?: 0) + 1
        }
        it[KEY_CHECKIN_DATE] = checkInDay().toString()
        it[KEY_CHECKIN_FEEL] = feel.name
        it[KEY_CHECKIN_TAGS] = tags
        if (note == null) it.remove(KEY_CHECKIN_NOTE) else it[KEY_CHECKIN_NOTE] = note
    }
}

suspend fun Context.clearCheckIn() {
    appPrefs.edit {
        it.remove(KEY_CHECKIN_DATE)
        it.remove(KEY_CHECKIN_FEEL)
        it.remove(KEY_CHECKIN_TAGS)
        it.remove(KEY_CHECKIN_NOTE)
    }
}

/** Answers from «Расскажи о себе», keyed by question id. */
fun Context.profileAnswers(): Flow<Map<String, String>> = appPrefs.data.map { p -> p.profileMap() }

suspend fun Context.profileAnswersNow(): Map<String, String> = appPrefs.data.first().profileMap()

suspend fun Context.saveProfileAnswer(questionId: String, answer: String) {
    appPrefs.edit { it[stringPreferencesKey(PROFILE_PREFIX + questionId)] = answer }
}

private val KEY_VIEWED_STORIES = stringSetPreferencesKey("viewed_stories")

fun Context.viewedStories(): Flow<Set<String>> = appPrefs.data.map { it[KEY_VIEWED_STORIES].orEmpty() }

suspend fun Context.markStoryViewed(id: String) {
    appPrefs.edit { prefs -> prefs[KEY_VIEWED_STORIES] = prefs[KEY_VIEWED_STORIES].orEmpty() + id }
}

suspend fun Context.migrateReminderModes() {
    val answers = profileAnswersNow()
    if (ReminderPeriod.entries.all { it.modeKey in answers }) return
    appPrefs.edit { prefs ->
        for (period in ReminderPeriod.entries) {
            val mode = stringPreferencesKey(PROFILE_PREFIX + period.modeKey)
            if (prefs[mode] == null) {
                val old = prefs[stringPreferencesKey(PROFILE_PREFIX + period.timeKey)]
                prefs[mode] = legacyReminderMode(old).name
            }
        }
    }
}

suspend fun Context.saveReminderPreference(period: ReminderPeriod, reminder: ReminderPreference) {
    appPrefs.edit { prefs ->
        prefs[stringPreferencesKey(PROFILE_PREFIX + period.modeKey)] = reminder.mode.name
        prefs[stringPreferencesKey(PROFILE_PREFIX + period.timeKey)] =
            reminder.anchor.format(DateTimeFormatter.ofPattern("HH:mm"))
    }
}

private val KEY_HABIT_ZONE = stringPreferencesKey("reminder_habit_zone")
private val KEY_HABIT_SINCE = stringPreferencesKey("reminder_habit_since")
private val KEY_HABIT_COLLECTED = stringPreferencesKey("reminder_habit_collected")
private val KEY_HABIT_PEAKS = stringSetPreferencesKey("reminder_habit_peaks")

internal data class ReminderHabitHistory(
    val zone: String?,
    val since: LocalDate?,
    val collectedOn: LocalDate?,
    val peaks: List<ReminderDayPeaks>,
)

internal suspend fun Context.reminderHabitHistory(): ReminderHabitHistory {
    val prefs = appPrefs.data.first()
    return ReminderHabitHistory(
        zone = prefs[KEY_HABIT_ZONE],
        since = prefs[KEY_HABIT_SINCE]?.let(LocalDate::parse),
        collectedOn = prefs[KEY_HABIT_COLLECTED]?.let(LocalDate::parse),
        peaks = prefs[KEY_HABIT_PEAKS].orEmpty().mapNotNull { value ->
            val fields = value.split('|')
            if (fields.size != 3) return@mapNotNull null
            val date = runCatching { LocalDate.parse(fields[0]) }.getOrNull() ?: return@mapNotNull null
            ReminderDayPeaks(date, fields[1].toIntOrNull(), fields[2].toIntOrNull())
        },
    )
}

internal suspend fun Context.saveReminderHabitHistory(
    zone: String,
    since: LocalDate,
    collectedOn: LocalDate,
    peaks: List<ReminderDayPeaks>,
) {
    appPrefs.edit { prefs ->
        prefs[KEY_HABIT_ZONE] = zone
        prefs[KEY_HABIT_SINCE] = since.toString()
        prefs[KEY_HABIT_COLLECTED] = collectedOn.toString()
        prefs[KEY_HABIT_PEAKS] = peaks.map { "${it.date}|${it.morning ?: ""}|${it.evening ?: ""}" }.toSet()
    }
}

private fun Preferences.profileMap(): Map<String, String> =
    asMap().entries
        .filter { it.key.name.startsWith(PROFILE_PREFIX) }
        .associate { it.key.name.removePrefix(PROFILE_PREFIX) to it.value.toString() }
