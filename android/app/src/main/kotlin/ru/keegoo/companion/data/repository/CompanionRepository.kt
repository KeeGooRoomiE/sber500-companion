package ru.keegoo.companion.data.repository

import android.util.Log
import retrofit2.HttpException
import ru.keegoo.companion.data.api.ChatRequest
import ru.keegoo.companion.data.api.ChatResponse
import ru.keegoo.companion.data.api.CompanionApi
import ru.keegoo.companion.data.api.model.AppUsageDto
import ru.keegoo.companion.data.api.model.CheckInRequest
import ru.keegoo.companion.data.api.model.EventRequest
import ru.keegoo.companion.data.api.model.MorningMessageResponse
import ru.keegoo.companion.data.api.model.ReminderSnapshot
import ru.keegoo.companion.data.api.model.ContextAnswerRequest
import ru.keegoo.companion.data.api.model.FollowupRequest
import ru.keegoo.companion.data.api.model.FollowupResponse
import ru.keegoo.companion.BuildConfig
import ru.keegoo.companion.data.api.model.PassiveDataRequest
import ru.keegoo.companion.data.api.model.PingRequest
import ru.keegoo.companion.data.api.model.PushTokenRequest
import ru.keegoo.companion.data.api.model.ProfileRequest
import ru.keegoo.companion.data.api.model.DayReviewRequest
import ru.keegoo.companion.data.api.model.ExploreRequest
import ru.keegoo.companion.data.api.model.ExploreResponse
import ru.keegoo.companion.data.api.model.FeedbackRequest
import ru.keegoo.companion.data.api.model.RemoteConfigResponse
import ru.keegoo.companion.data.api.model.VersionResponse
import ru.keegoo.companion.data.api.model.InsightRequest
import ru.keegoo.companion.data.api.model.InsightResponse
import ru.keegoo.companion.data.api.model.HistoryResponse
import ru.keegoo.companion.data.api.model.ReviewResponse
import ru.keegoo.companion.domain.model.DailySnapshot
import ru.keegoo.companion.domain.model.DayFeel
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

@Singleton
class CompanionRepository @Inject constructor(
    private val api: CompanionApi,
) {
    suspend fun postDailySnapshot(
        snapshot: DailySnapshot,
        captured: ZonedDateTime? = null,
        questionPush: Boolean = false,
    ): Result<Unit> = runCatching {
        api.postPassiveData(
            PassiveDataRequest(
                date           = snapshot.date.format(DATE_FMT),
                screen_min     = snapshot.usage?.screenMinutes,
                unlocks        = snapshot.usage?.unlocks,
                first_unlock   = snapshot.usage?.firstUnlock?.format(TIME_FMT),
                last_unlock    = snapshot.usage?.lastUnlock?.format(TIME_FMT),
                top_apps       = snapshot.usage?.topApps.orEmpty().map { AppUsageDto(it.packageName, it.minutes) },
                sleep_min      = snapshot.sleep?.durationMinutes,
                bedtime        = snapshot.sleep?.bedtime?.format(TIME_FMT),
                wakeup         = snapshot.sleep?.wakeup?.format(TIME_FMT),
                steps          = snapshot.steps,
                battery_morning = snapshot.battery?.levelPercent,
                hourly_unlocks = snapshot.usage?.unlocksByHour?.takeIf { it.size == 24 },
                hourly_screen  = snapshot.usage?.screenMinutesByHour?.takeIf { it.size == 24 },
                hourly_steps   = snapshot.stepsByHour.takeIf { it.size == 24 },
                timezone       = captured?.zone?.id ?: ZoneId.systemDefault().id,
                capturedAt     = captured?.toInstant()?.toString(),
                contextQuestion = captured != null,
                questionPush   = questionPush,
            )
        )
        Log.d("CompanionRepo", "daily snapshot posted: ${snapshot.date}")
    }

    suspend fun postCheckIn(
        date: java.time.LocalDate,
        feel: DayFeel,
        tags: List<String> = emptyList(),
        note: String? = null,
    ): Result<Unit> = runCatching {
        api.postCheckIn(
            CheckInRequest(
                date     = date.format(DATE_FMT),
                day_feel = feel.name.lowercase(),
                tags     = tags,
                note_text = note,
            )
        )
    }

    /** Profile answers → server (forecast context). The caller strips local-only answers (name). */
    suspend fun putProfile(answers: Map<String, String>): Result<Unit> = runCatching {
        api.putProfile(ProfileRequest(answers))
    }

    /** Answers the server kept (everything except the name) — restored after a reinstall. */
    suspend fun getProfile(): Result<Map<String, String>> = runCatching { api.getProfile().answers.orEmpty() }

    /** "The app is open" — counts the person as active today (DAU). Fire and forget. */
    /** Also reports which build this phone is on — nothing else tells the server. */
    suspend fun ping(): Result<Unit> = runCatching { api.ping(PingRequest(BuildConfig.VERSION_NAME)) }

    /** Tells the server where a notification can reach this phone. */
    suspend fun registerPushToken(token: String): Result<Unit> = runCatching { api.putPushToken(PushTokenRequest(token)) }

    suspend fun getHistory(): Result<HistoryResponse> = runCatching { api.getHistory() }

    suspend fun getStories() = runCatching { api.getStories(BuildConfig.VERSION_NAME).stories }

    suspend fun getStory(id: String) = runCatching { api.getStory(id, BuildConfig.VERSION_NAME) }

    suspend fun dayReview(date: java.time.LocalDate?): Result<ReviewResponse> = runCatching {
        api.postDayReview(DayReviewRequest(date?.format(DATE_FMT)))
    }

    suspend fun weekReview(): Result<ReviewResponse> = runCatching { api.postWeekReview() }

    suspend fun chat(request: ChatRequest): ChatResponse = api.postChat(request)

    /** «Хочу ещё»: today's answers + questions that can be asked now. */
    suspend fun exploreState(): Result<ExploreResponse> = runCatching { api.getExplore() }

    suspend fun exploreAsk(id: String): Result<ExploreResponse> = runCatching { api.postExplore(ExploreRequest(id)) }

    /** One follow-up chip under an insight; repeat taps are served from the server cache. */
    suspend fun followup(kind: String, date: String?, questionId: String): Result<FollowupResponse> =
        runCatching { api.postFollowup(FollowupRequest(kind, date, questionId)) }

    /**
     * One line about one slice of the data. The server caches it per (kind, argument, day), so
     * re-opening the same screen costs nothing and only a new slice costs a call.
     */
    suspend fun insight(kind: String, arg: String = "", background: Boolean = false): Result<InsightResponse> =
        runCatching { api.postInsight(InsightRequest(kind, arg, background)) }

    suspend fun remoteConfig(): Result<RemoteConfigResponse> = runCatching { api.getConfig() }

    suspend fun latestVersion(): Result<VersionResponse> = runCatching { api.getVersion() }

    /** «Совпало / Не совсем»; a second call changes the answer. */
    suspend fun feedback(kind: String, date: String, hit: Boolean): Result<Unit> = runCatching {
        api.postFeedback(FeedbackRequest(kind, date, if (hit) "hit" else "miss"))
    }

    suspend fun getMorning(snapshot: ReminderSnapshot? = null, background: Boolean = false): Result<MorningMessageResponse> = runCatching {
        if (snapshot == null) return@runCatching api.getMorning()
        try {
            api.postMorningReminder(snapshot, background)
        } catch (e: HttpException) {
            if (e.code() != 405) throw e
            api.getMorning()
        }
    }

    suspend fun eveningReminder(snapshot: ReminderSnapshot) = runCatching {
        api.postEveningReminder(snapshot)
    }

    suspend fun activeContextQuestion() = runCatching { api.activeContextQuestion().question }

    suspend fun contextQuestion(id: String) = api.contextQuestion(id).question

    suspend fun answerContextQuestion(id: String, requestId: String, text: String) =
        api.answerContextQuestion(id, ContextAnswerRequest(requestId, text)).accepted

    suspend fun postEvent(type: String): Result<Unit> = runCatching {
        api.postEvent(EventRequest(type))
    }
}
