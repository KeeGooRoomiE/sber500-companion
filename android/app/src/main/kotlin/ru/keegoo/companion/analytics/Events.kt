package ru.keegoo.companion.analytics

import io.appmetrica.analytics.AppMetrica
import ru.keegoo.companion.BuildConfig

/**
 * Product events for AppMetrica, in one place so the event names stay stable and the privacy
 * promise is checkable by reading a single file.
 *
 * What may be sent: which step was reached, how a permission request ended, that a forecast was
 * shown. What may never be sent: anything from the person's data — screen minutes, sleep, steps,
 * check-ins, profile answers, the forecast text. The privacy policy says in so many words that
 * summaries do not reach analytics, and every call below has to keep that true.
 *
 * Without a key AppMetrica is never activated, so every call here is a no-op — local and CI
 * builds without the secret behave exactly as before.
 */
object Events {

    private val enabled get() = BuildConfig.APPMETRICA_KEY.isNotEmpty()

    /** Outcome of a permission request, as the funnel sees it. */
    enum class PermissionResult {
        Granted,
        Denied,
        /** The person walked past it: «Пропустить» on a blocking step. */
        Skipped,
        /** Nothing to ask — e.g. Health Connect is not installed on this phone. */
        Unavailable,
    }

    private fun report(event: String, params: Map<String, Any> = emptyMap()) {
        if (!enabled) return
        runCatching {
            if (params.isEmpty()) AppMetrica.reportEvent(event)
            else AppMetrica.reportEvent(event, params)
        }
    }

    // ─── Onboarding funnel ───────────────────────────────────────────────────

    /** A step came on screen. [step] is the index, [name] a stable slug for readability. */
    fun onboardingStep(step: Int, name: String) =
        report("onboarding_step", mapOf("step" to step, "name" to name))

    /**
     * How one permission request ended. [permission] is a stable slug:
     * usage_access | health | notifications | battery.
     */
    fun onboardingPermission(permission: String, result: PermissionResult) =
        report(
            "onboarding_permission",
            mapOf("permission" to permission, "result" to result.name.lowercase()),
        )

    /** Onboarding is over and Home is about to appear. */
    fun onboardingFinished() = report("onboarding_finished")

    // ─── Activation ──────────────────────────────────────────────────────────

    /**
     * The first forecast this person ever saw. Reported once per install — the end of the
     * funnel, and the moment the app has delivered on what it promised.
     */
    fun firstForecastShown(local: Boolean) =
        report("first_forecast_shown", mapOf("source" to if (local) "local" else "server"))

    // ─── Daily use ───────────────────────────────────────────────────────────

    /**
     * The server's morning forecast was on screen. Callers send it once per day; carries no
     * text and nothing from the person's data.
     */
    fun morningForecastView() = report("morning_forecast_view")

    /**
     * An evening check-in was recorded. [source] is where it came from (notification | app);
     * the answer itself and the tags are never sent. Callers send it once per day.
     */
    fun checkInDone(source: String) = report("checkin_done", mapOf("source" to source))

    // ─── Opens and notifications ─────────────────────────────────────────────
    //
    // The same three signs of life that the on-device activity marker counts (open, swipe,
    // button), reported so that «DAU» can be read from the app side too. Nothing from the
    // person's data travels with them.

    /**
     * The app came to the foreground and it starts a new session (30 minutes since the last
     * open). [source] is launcher | morning | checkin | review | update | link.
     */
    fun appOpen(source: String, hasUsageStats: Boolean, hasHealthData: Boolean?) = report(
        "app_open",
        buildMap {
            put("source", source)
            put("has_usage_stats", hasUsageStats)
            // null = Health Connect could not be asked (not installed, error): say nothing rather than «no».
            if (hasHealthData != null) put("has_health_connect_data", hasHealthData)
        },
    )

    /** «Написать автору» tapped at the bottom of the questions. */
    fun contactAuthor() = report("contact_author")

    /** A screen came to the front (onboarding, home, profile). */
    fun screenView(screen: String) = report("screen_view", mapOf("screen" to screen))

    /** A notification was drawn. [kind] is morning | checkin | review | update | midday. */
    fun notificationShown(kind: String) = report("notification_shown", mapOf("kind" to kind))

    /** A notification was swiped away without opening the app. */
    fun notificationDismissed(kind: String) = report("notification_dismissed", mapOf("kind" to kind))

    /** A button inside a notification was pressed (check-in answer, «Совпало / Не совсем»). */
    fun notificationAction(kind: String) = report("notification_action", mapOf("kind" to kind))

    // ─── Engagement with the mechanics ───────────────────────────────────────
    //
    // Unlike the daily markers above these are not capped at one a day: how often a mechanic
    // is reached is the whole signal. «Спросить о себе» was opened by 5 people out of 35 in a
    // week, and the question these answer is whether that is lack of interest or of discovery.
    // Nothing from the person's data travels with them — only which mechanic, and day vs week.

    /** «Разбор дня» was opened. */
    fun dayReviewOpen() = report("day_review_open")

    /** «Итоги недели» was opened. */
    fun weeklySummaryView() = report("weekly_summary_view")

    /**
     * A follow-up chip under a review was tapped. [kind] is day | week — never the question
     * itself, which is generated from the person's own data.
     */
    /** The answer to a follow-up asked from the notification reached the shade. */
    fun shadeFollowupAnswered() = report("shade_followup_answered", emptyMap())

    fun followupClick(kind: String) = report("followup_click", mapOf("kind" to kind))

    /** «Хочу ещё» was opened — the moment the explore mechanic is discovered at all. */
    fun exploreMore() = report("explore_more")

    enum class ChatEntryPoint(val id: String) {
        HomeButton("home_button"),
        HomeDailyQuestion("home_daily_question"),
        ContextQuestionPush("context_question_push"),
        ProfileOrb("profile_orb"),
        ProfileInvitation("profile_invitation"),
    }

    fun chatOpen(entry: ChatEntryPoint) = report("chat_open", mapOf("entry_point" to entry.id))

    fun chatRequest(id: String, source: String, previous: Long, dailyId: String?, pillId: String? = null) =
        report("chat_request", buildMap {
            put("request_id", id)
            put("source", source)
            put("previous_messages", previous)
            put("daily_question", dailyId != null)
            dailyId?.let { put("question_id", it) }
            pillId?.let { put("pill_id", it) }
        })

    fun chatDailyQuestion(id: String) = report("chat_daily_question", mapOf("question_id" to id))

    fun chatRetry(id: String) = report("chat_retry", mapOf("request_id" to id))

    fun chatOutcome(id: String, outcome: String, latencyMs: Long) =
        report("chat_outcome", mapOf("request_id" to id, "outcome" to outcome, "latency_ms" to latencyMs))
}
