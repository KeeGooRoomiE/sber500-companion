package ru.keegoo.companion.ui.home

import ru.keegoo.companion.data.prefs.checkInCount
import ru.keegoo.companion.data.prefs.checkInDay
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.keegoo.companion.analytics.Events
import ru.keegoo.companion.data.auth.DeviceCredentials
import ru.keegoo.companion.data.local.SleepSource
import ru.keegoo.companion.data.prefs.claimDailyEvent
import ru.keegoo.companion.data.prefs.claimFirstForecast
import ru.keegoo.companion.data.prefs.markMorningDelivered
import ru.keegoo.companion.data.prefs.isMorningDeliveredToday
import ru.keegoo.companion.data.api.model.ReminderSnapshot
import ru.keegoo.companion.data.prefs.profileAnswersNow
import ru.keegoo.companion.data.prefs.saveProfileAnswer
import ru.keegoo.companion.data.local.TodayData
import ru.keegoo.companion.data.local.TodayRepository
import ru.keegoo.companion.data.collector.hasUsageAccess
import ru.keegoo.companion.data.prefs.clearCheckIn
import ru.keegoo.companion.data.prefs.isBackfilled
import ru.keegoo.companion.work.DailyCollectWorker
import ru.keegoo.companion.work.ReviewNotificationWorker
import ru.keegoo.companion.data.prefs.profileAnswers
import ru.keegoo.companion.data.prefs.saveCheckIn
import ru.keegoo.companion.data.prefs.todayCheckIn
import ru.keegoo.companion.data.api.model.ExploreAnswer
import ru.keegoo.companion.data.api.model.ExploreQuestion
import ru.keegoo.companion.data.api.model.FollowupQuestionDto
import ru.keegoo.companion.data.api.model.HistoryItem
import ru.keegoo.companion.data.api.model.ReviewResponse
import ru.keegoo.companion.data.api.model.SignalDto
import retrofit2.HttpException
import ru.keegoo.companion.data.repository.CompanionRepository
import ru.keegoo.companion.domain.forecast.ForecastFact
import ru.keegoo.companion.domain.forecast.buildLocalForecast
import ru.keegoo.companion.domain.forecast.formatMinutes
import ru.keegoo.companion.domain.model.DayFeel
import ru.keegoo.companion.domain.profile.Depth
import ru.keegoo.companion.domain.profile.ProfileIds
import ru.keegoo.companion.domain.profile.LocalOnlyProfileIds
import ru.keegoo.companion.domain.profile.composeProfileForServer
import ru.keegoo.companion.domain.profile.ProfileQuestions
import kotlinx.coroutines.flow.onEach
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

enum class StatKind { Screen, Sleep, Unlocks }

/** Insight kinds, as the server names them. */
object Insights {
    const val STAT = "stat"
    const val RETRO = "retro"
    const val TAG = "tag"
    const val PROFILE = "profile"
    const val PROFILE_CLARIFY = "profile_clarify"
    const val ORBTAP = "orbtap"
}

/** The key one insight is held under, mirroring the server's cache key. */
internal fun insightKey(kind: String, arg: String = ""): String =
    if (arg.isEmpty()) kind else "$kind:$arg"

/**
 * One line about one slice of the data: waiting, written, or not available.
 *
 * [failed] covers both the error and «not enough data» — in both cases the line simply does not
 * appear. These sit inside screens that already say something without them, so a visible error
 * would be worse than silence.
 */
data class InsightUi(val text: String? = null, val failed: Boolean = false) {
    val loading: Boolean get() = text == null && !failed
}

/** 7 values, oldest first; the last one is today / last night. Null = no data that day. */
data class StatDetail(val week: List<Int?>, val note: String?)

data class HomeUiState(
    val isLoading: Boolean = true,
    val hasUsageAccess: Boolean = true,
    val forecast: String? = null,
    val facts: List<ForecastFact> = emptyList(),
    /** Server-computed evidence for the LLM forecast: «что было заметно вчера». */
    val signals: List<SignalDto> = emptyList(),
    /** Date of the server (LLM) forecast; null while only the local one is shown — nothing to rate. */
    val forecastDate: String? = null,
    /** «Совпало / Не совсем» for today's forecast: null, "hit" or "miss". */
    val morningFeedback: String? = null,
    val screenMin: Int? = null,
    val sleepMin: Int? = null,
    val sleepLabel: String = "Сон",
    val unlocks: Int? = null,
    val details: Map<StatKind, StatDetail> = emptyMap(),
    val checkedIn: DayFeel? = null,
    val tags: Set<String> = emptySet(),
    val checkInNote: String? = null,
    val name: String? = null,
    val unansweredQuestions: Int = 0,
    /** How much to show. Drives which blocks Home renders and whether a daily review is sent. */
    val depth: Depth = Depth.Full,
    /** Today's screen minutes per hour — the day timeline. */
    val hourlyScreen: List<Int>? = null,
    /**
     * The server is still writing today's forecast while the local one is on screen. Shown as a
     * hint so the text does not simply change under someone mid-read.
     */
    val refining: Boolean = false,
    /** Past morning forecasts, newest first (panels at the bottom). */
    val history: List<HistoryItem> = emptyList(),
    /** The open «Разбор дня» / «Итоги недели» sheet, if any. */
    val review: ReviewUi? = null,
    /** The open «Хочу ещё» sheet, if any. */
    val explore: ExploreUi? = null,
    /** Lines about single slices of the data, by [insightKey]. */
    val insights: Map<String, InsightUi> = emptyMap(),
    /**
     * Today's generated question, when it has arrived and has not been answered yet — drives
     * the banner above the forecast. Separate from [insights]: this one has to disappear the
     * moment the question is answered (anywhere — Home or the orb), not just once the call
     * that fetched it succeeds.
     */
    val contextQuestionId: String? = null,
    /** Day marks counted on this phone; with [history] decides the «День 0» lines. */
    val checkIns: Int = 0,
    /** No source writes sleep and steps (no watch, band or health app). */
    val noHealthSource: Boolean = false,
) {
    val day0: Day0 get() = day0(checkIns, history.size, noHealthSource)
}

/** One question in «Хочу ещё»: waiting for the answer, answered, or failed. */
data class ExploreItemUi(
    val id: String,
    val question: String,
    val text: String? = null,
    val facts: List<String> = emptyList(),
    val error: String? = null,
) {
    val loading: Boolean get() = text == null && error == null
}

data class ExploreUi(
    val loading: Boolean = true,
    val items: List<ExploreItemUi> = emptyList(),
    val next: List<ExploreQuestion> = emptyList(),
    val left: Int = 0,
    val error: String? = null,
)

enum class ReviewKind { Day, Week }

data class ReviewUi(
    val kind: ReviewKind,
    val title: String,
    val loading: Boolean = true,
    val text: String? = null,
    val signals: List<SignalDto> = emptyList(),
    val error: String? = null,
    /** The reviewed date from the server — needed to rate the text. */
    val date: String? = null,
    /** «Похоже на правду?»: null, "hit" or "miss". */
    val feedback: String? = null,
    /** Chips not tapped yet. The catalogue comes from the server, never from the app. */
    val followups: List<FollowupQuestionDto> = emptyList(),
    /** Answered chips, in the order they were tapped — the thread under the insight. */
    val answers: List<FollowupAnswerUi> = emptyList(),
    /** Question id currently being answered; the chip shows a spinner. */
    val followupLoading: String? = null,
)

/** One tapped chip and what came back. */
data class FollowupAnswerUi(val questionId: String, val label: String, val text: String)

/** The window «как идёт день» makes sense in: after lunch, before the evening check-in. */

internal val CheckInPrimaryTags = listOf("Семья", "Работа", "Учёба", "Сон", "Движение", "Общение")
internal val CheckInExtraTags = listOf("Дорога", "Отдых", "Телефон", "Прокрастинация", "Самочувствие", "Быт")
val CheckInTags = CheckInPrimaryTags + CheckInExtraTags + listOf("Люди", "Спорт")
internal const val MAX_CHECK_IN_TAGS = 6
internal const val MAX_CHECK_IN_NOTE_LENGTH = 500

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val today: TodayRepository,
    private val repository: CompanionRepository,
    private val credentials: DeviceCredentials,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state

    private var checkInJob: Job? = null
    private var refreshJob: Job? = null
    private var reminderUsageAccess = context.hasUsageAccess()
    /** Raw text of today's slot-1 question, independent of whether it is still unanswered. */

    init {
        refresh()
        viewModelScope.launch {
            context.checkInCount().collect { n -> _state.update { it.copy(checkIns = n) } }
        }
        viewModelScope.launch {
            context.todayCheckIn().collect { saved ->
                _state.update {
                    it.copy(checkedIn = saved?.feel, tags = saved?.tags.orEmpty(), checkInNote = saved?.note)
                }
            }
        }
        viewModelScope.launch {
            context.profileAnswers()
                // Send to the server (everything except the name) after the person stops tapping.
                .onEach { answers -> syncProfile(answers) }
                .collect { answers ->
                _state.update {
                    it.copy(
                        name = answers[ProfileIds.NAME]?.takeIf(String::isNotBlank),
                        unansweredQuestions = ProfileQuestions.count { q -> q.id !in answers },
                        depth = Depth.from(answers[ProfileIds.DEPTH]),
                    )
                }
            }
        }
    }

    private suspend fun loadContextQuestion(canCollect: Boolean) {
        var question = repository.activeContextQuestion().getOrElse { return }
        if (question == null && canCollect && LocalTime.now().hour in 13 until 20 &&
            context.claimDailyEvent("context_question_collection")
        ) {
            DailyCollectWorker.runNowAndWait(context, pastDays = 1, timeoutMs = 10_000)
            question = repository.activeContextQuestion().getOrNull()
        }
        _state.update { it.copy(contextQuestionId = question?.id) }
    }

    /** Re-read today's data — on start and every time Home comes back to the foreground. */
    fun refresh() {
        viewModelScope.launch { repository.ping() }
        ru.keegoo.companion.push.PushTokenSync.sync(context)
        viewModelScope.launch {
            ru.keegoo.companion.data.prefs.ReminderConfig.sync(context, repository)
            val hasAccess = context.hasUsageAccess()
            if (hasAccess != reminderUsageAccess) {
                reminderUsageAccess = hasAccess
                ru.keegoo.companion.notifications.NotificationScheduler.ensureScheduled(context)
            } else {
                ru.keegoo.companion.notifications.NotificationScheduler.enqueueHabitRefresh(context)
            }
        }
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val data = runCatching { today.load() }.getOrNull()
            _state.update { s -> if (data == null) s.copy(isLoading = false) else s.withData(data) }
            // End of the onboarding funnel: the app has delivered what it promised. Reported on
            // whichever text got there first — the local one usually wins by several seconds.
            if (_state.value.forecast != null && context.claimFirstForecast()) {
                Events.firstForecastShown(local = true)
            }
            // Fetch LLM morning forecast in parallel; local forecast is already shown as fallback.
            viewModelScope.launch {
                // Usage access granted later than onboarding (e.g. from the card's button):
                // send the week of history once before asking for the forecast.
                val needsBackfill = context.hasUsageAccess() && !context.isBackfilled()
                if (needsBackfill) {
                    DailyCollectWorker.runNowAndWait(context, pastDays = 7, timeoutMs = 15_000)
                }
                viewModelScope.launch { loadContextQuestion(!needsBackfill && data?.hasUsageAccess == true) }
                repository.getHistory().onSuccess { h -> _state.update { it.copy(history = h.items) } }
                // Reinstalled on a phone the server knows: bring back «Расскажи о себе»
                if (credentials.restorePending) restoreProfile()
                _state.update { it.copy(refining = true) }
                val captured = data?.usageCapturedAt
                val firstUnlock = data?.firstUnlock
                val snapshot = if (captured != null && captured.hour < 12 && firstUnlock != null &&
                    !context.isMorningDeliveredToday()
                ) ReminderSnapshot(captured, firstUnlock) else null
                repository.getMorning(snapshot)
                    .onSuccess { resp ->
                        // Seen in the app — the «first unlock» notification isn't needed today
                        if (resp.message.isNotBlank()) {
                            context.markMorningDelivered()
                            if (context.claimFirstForecast()) Events.firstForecastShown(local = false)
                            if (context.claimDailyEvent("morning_forecast_view")) Events.morningForecastView()
                        }
                        _state.update {
                            it.copy(
                                forecast = resp.message,
                                signals = resp.signals.orEmpty(),
                                forecastDate = resp.date,
                                morningFeedback = resp.feedback?.takeIf(String::isNotBlank),
                            )
                        }
                    }
                // Cleared either way: on failure the local forecast simply stays, and a hint
                // left hanging would promise an update that is not coming.
                _state.update { it.copy(refining = false) }
                // Silently ignore failures — local forecast stays visible.
            }
        }
    }

    /**
     * Ask for one line about one slice of the data. Idempotent per key for the lifetime of the
     * screen: the server caches it for the day anyway, and this keeps a re-composition or a
     * second tap from spending a call.
     */
    fun loadInsight(kind: String, arg: String = "") {
        val key = insightKey(kind, arg)
        if (key in _state.value.insights) return
        _state.update { it.copy(insights = it.insights + (key to InsightUi())) }
        viewModelScope.launch {
            val result = repository.insight(kind, arg)
            val ui = result.fold(
                onSuccess = { r ->
                    val text = r.text.trim()
                    if (text.isEmpty()) InsightUi(failed = true) else InsightUi(text = text)
                },
                onFailure = { InsightUi(failed = true) },
            )
            _state.update { it.copy(insights = it.insights + (key to ui)) }
        }
    }

    private suspend fun restoreProfile() {
        val remote = repository.getProfile().getOrNull() ?: return
        val local = context.profileAnswersNow()
        remote.filterKeys { it !in local && it !in LocalOnlyProfileIds }
            .forEach { (id, answer) -> context.saveProfileAnswer(id, answer) }
        ru.keegoo.companion.notifications.NotificationScheduler.ensureScheduled(context)
        credentials.restoreDone()
    }

    private var profileJob: Job? = null
    private var lastSentProfile: Map<String, String>? = null

    private fun syncProfile(answers: Map<String, String>) {
        val forServer = composeProfileForServer(answers)
        if (forServer == lastSentProfile) return
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            delay(1_000)
            if (repository.putProfile(forServer).isSuccess) lastSentProfile = forServer
        }
    }

    private var reviewJob: Job? = null

    /** «Разбор дня»: yesterday by default, or today while it's still going. */
    fun openDayReview(date: LocalDate) {
        val today = LocalDate.now()
        val title = when (date) {
            today -> "Разбор сегодняшнего дня"
            today.minusDays(1) -> "Разбор вчерашнего дня"
            else -> "Разбор дня"
        }
        Events.dayReviewOpen()
        runReview(ReviewUi(ReviewKind.Day, title)) {
            if (date == checkInDay()) checkInJob?.join()
            // Today's review is built from today's data: without a fresh snapshot the server answers
            // from the morning upload or 404s (PR-09). Past days are already there.
            if (date == today) {
                ru.keegoo.companion.work.DailyCollectWorker.runNowAndWait(context, pastDays = 1, timeoutMs = 8_000)
            }
            repository.dayReview(date)
        }
    }

    /** «Итоги недели»: the last 7 days summed up. */
    fun openWeekReview() {
        Events.weeklySummaryView()
        runReview(ReviewUi(ReviewKind.Week, "Итоги недели")) { repository.weekReview() }
    }

    fun closeReview() {
        reviewJob?.cancel()
        _state.update { it.copy(review = null) }
    }

    private fun runReview(initial: ReviewUi, call: suspend () -> Result<ReviewResponse>) {
        reviewJob?.cancel()
        _state.update { it.copy(review = initial) }
        reviewJob = viewModelScope.launch {
            val result = call()
            _state.update { s ->
                val current = s.review ?: return@update s
                s.copy(
                    review = result.fold(
                        onSuccess = { r ->
                            current.copy(
                                loading = false, text = r.text, signals = r.signals.orEmpty(),
                                date = r.date, feedback = r.feedback?.takeIf(String::isNotBlank),
                                followups = r.followups.orEmpty(),
                            )
                        },
                        onFailure = { e -> current.copy(loading = false, error = reviewErrorText(e)) },
                    )
                )
            }
        }
    }

    /**
     * A follow-up chip under the open review. One tap = one LLM call, and the server caches the
     * answer per (insight, date, question), so tapping the same chip again costs nothing.
     */
    fun askFollowup(questionId: String) {
        val review = _state.value.review ?: return
        val date = review.date ?: return
        if (review.followupLoading != null) return
        val chip = review.followups.firstOrNull { it.id == questionId } ?: return
        Events.followupClick(if (review.kind == ReviewKind.Week) "week" else "day")
        val kind = if (review.kind == ReviewKind.Week) "week" else "day"

        _state.update { it.copy(review = it.review?.copy(followupLoading = questionId)) }
        viewModelScope.launch {
            val result = repository.followup(kind, date, questionId)
            _state.update { s ->
                val cur = s.review ?: return@update s
                s.copy(
                    review = result.fold(
                        onSuccess = { r ->
                            cur.copy(
                                followupLoading = null,
                                followups = cur.followups.filterNot { it.id == questionId },
                                answers = cur.answers + FollowupAnswerUi(questionId, chip.label, r.text),
                            )
                        },
                        // Keep the chip on failure so the tap can be retried.
                        onFailure = { cur.copy(followupLoading = null) },
                    )
                )
            }
        }
    }

    /** «Совпало» / «Не совсем» under today's forecast. Optimistic: the mark shows at once. */
    fun rateMorning(hit: Boolean) {
        val date = _state.value.forecastDate ?: return
        val verdict = if (hit) "hit" else "miss"
        _state.update { s ->
            s.copy(
                morningFeedback = verdict,
                history = s.history.map { h -> if (h.date == date) h.copy(feedback = verdict) else h },
            )
        }
        viewModelScope.launch { repository.feedback("morning", date, hit) }
    }

    /** «Похоже на правду?» under a day / week review. */
    fun rateReview(hit: Boolean) {
        val review = _state.value.review ?: return
        val date = review.date ?: return
        _state.update { it.copy(review = review.copy(feedback = if (hit) "hit" else "miss")) }
        val kind = if (review.kind == ReviewKind.Week) "week" else "day"
        viewModelScope.launch { repository.feedback(kind, date, hit) }
    }

    private var exploreJob: Job? = null

    /** «Хочу ещё»: open the sheet with today's answers and the questions the data can answer. */
    fun openExplore() {
        Events.exploreMore()
        exploreJob?.cancel()
        _state.update { it.copy(explore = ExploreUi()) }
        exploreJob = viewModelScope.launch {
            val result = repository.exploreState()
            _state.update { s ->
                val cur = s.explore ?: return@update s
                s.copy(
                    explore = result.fold(
                        onSuccess = { r ->
                            cur.copy(
                                loading = false,
                                items = r.answered.orEmpty().map { it.toUi() },
                                next = r.next.orEmpty(),
                                left = r.left,
                            )
                        },
                        onFailure = { cur.copy(loading = false, error = "Не получилось связаться с сервером. Попробуй чуть позже.") },
                    )
                )
            }
        }
    }

    fun askExplore(q: ExploreQuestion) {
        val cur = _state.value.explore ?: return
        if (cur.items.any { it.loading }) return
        _state.update { it.copy(explore = cur.copy(items = cur.items + ExploreItemUi(q.id, q.text), next = emptyList())) }
        exploreJob = viewModelScope.launch {
            val result = repository.exploreAsk(q.id)
            _state.update { s ->
                val e = s.explore ?: return@update s
                s.copy(
                    explore = result.fold(
                        onSuccess = { r ->
                            val a = r.answer
                            e.copy(
                                items = e.items.map { if (it.id == q.id && a != null) a.toUi() else it },
                                next = r.next.orEmpty(),
                                left = r.left,
                            )
                        },
                        onFailure = { err ->
                            e.copy(
                                items = e.items.map { if (it.id == q.id && it.loading) it.copy(error = exploreErrorText(err)) else it },
                                // let the person try another question (or the same one again)
                                next = cur.next,
                            )
                        },
                    )
                )
            }
        }
    }

    fun closeExplore() {
        exploreJob?.cancel()
        _state.update { it.copy(explore = null) }
    }

    private fun ExploreAnswer.toUi() = ExploreItemUi(id, question, text, facts.orEmpty())

    private fun exploreErrorText(e: Throwable): String = when ((e as? HttpException)?.code()) {
        404 -> "На этот вопрос пока не хватает данных."
        429 -> "На сегодня вопросов достаточно — завтра будут новые."
        503 -> "ИИ временно недоступен — попробуй чуть позже."
        else -> "Не получилось связаться с сервером. Попробуй чуть позже."
    }

    private fun reviewErrorText(e: Throwable): String = when ((e as? HttpException)?.code()) {
        404 -> "Пока мало данных для разбора — загляни через день-другой."
        429 -> "На сегодня разборов достаточно — завтра можно снова."
        503 -> "ИИ временно недоступен — попробуй чуть позже."
        else -> "Не получилось связаться с сервером. Попробуй чуть позже."
    }

    fun onCheckIn(feel: DayFeel) {
        _state.update { it.copy(checkedIn = feel) }
        save(debounceMs = 0)
    }

    fun onToggleTag(tag: String) {
        val tags = _state.value.tags
        if (tag !in tags && tags.size >= MAX_CHECK_IN_TAGS) return
        _state.update { it.copy(tags = if (tag in tags) tags - tag else tags + tag) }
        save(debounceMs = 800)
    }

    fun onSaveCheckInNote(note: String) {
        val updated = note.trim().take(MAX_CHECK_IN_NOTE_LENGTH).takeIf(String::isNotEmpty)
        if (updated == _state.value.checkInNote) return
        _state.update { it.copy(checkInNote = updated) }
        save(debounceMs = 0)
    }

    fun resetCheckIn() {
        viewModelScope.launch { context.clearCheckIn() }
    }

    // Tags are tapped in bursts — save once after the person stops tapping.
    private fun save(debounceMs: Long) {
        val feel = _state.value.checkedIn ?: return
        checkInJob?.cancel()
        checkInJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            val state = _state.value
            val tags = CheckInTags.filter { it in state.tags }.take(MAX_CHECK_IN_TAGS)
            context.saveCheckIn(feel, tags.toSet(), state.checkInNote)
            repository.postCheckIn(checkInDay(), feel, tags.sorted(), state.checkInNote)
            if (context.claimDailyEvent("checkin_done")) Events.checkInDone("app")
            // «Что у тебя за такие дни» — about the first tag of the check-in. The server needs a
            // couple of days with the tag and a couple without, so early on this stays silent.
            CheckInTags.firstOrNull { it in tags }?.let { loadInsight(Insights.TAG, it) }
            // Same «разбор дня» push as the notification check-in; the worker dedups per day.
            ReviewNotificationWorker.enqueue(context)
        }
    }
}

private fun HomeUiState.withData(d: TodayData): HomeUiState {
    val forecast = buildLocalForecast(d)
    val phoneFree = d.sleepSource == SleepSource.PhoneFree
    return copy(
        isLoading = false,
        hasUsageAccess = d.hasUsageAccess,
        forecast = forecast?.text,
        facts = forecast?.facts.orEmpty(),
        screenMin = d.screenMin,
        unlocks = d.unlocks,
        sleepMin = d.sleepMin,
        sleepLabel = if (phoneFree) "Без телефона" else "Сон",
        noHealthSource = phoneFree || d.sleepMin == null,
        hourlyScreen = d.hourlyScreen,
        details = mapOf(
            StatKind.Screen to StatDetail(
                d.weekScreen,
                d.weekScreen.dropLast(1).filterNotNull().takeIf { it.isNotEmpty() }
                    ?.let { "Сегодня — пока что, день ещё идёт. В среднем за день у тебя ${formatMinutes(it.average().toInt())}." },
            ),
            StatKind.Sleep to StatDetail(
                d.weekSleep,
                if (phoneFree) {
                    "Это самая длинная пауза без экрана ночью. Если носишь часы или браслет, подключи Health Connect — сон будет точнее."
                } else {
                    "Сон из Health Connect: с часов, браслета или приложения, которое его записывает."
                },
            ),
            StatKind.Unlocks to StatDetail(
                d.weekUnlocks,
                d.usualUnlocksSoFar?.let { "К этому часу ты обычно разблокируешь телефон $it раз." },
            ),
        ),
    )
}
