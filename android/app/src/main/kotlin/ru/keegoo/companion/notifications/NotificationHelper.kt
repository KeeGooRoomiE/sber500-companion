package ru.keegoo.companion.notifications

import ru.keegoo.companion.data.api.model.FollowupQuestionDto
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import ru.keegoo.companion.analytics.Events
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ru.keegoo.companion.ui.MainActivity
import java.time.LocalDate

const val CHANNEL_MORNING  = "ch_morning"
const val CHANNEL_CHECKIN  = "ch_checkin"
const val CHANNEL_REVIEW   = "ch_review"
const val CHANNEL_UPDATE   = "ch_update"
const val CHANNEL_MIDDAY   = "ch_midday"

const val EXTRA_FEEL = "feel"
const val EXTRA_NOTIF_SOURCE = "notif_source"
const val ACTION_CHECKIN = "ru.keegoo.companion.ACTION_CHECKIN"
const val ACTION_RATE_MORNING = "ru.keegoo.companion.ACTION_RATE_MORNING"
const val EXTRA_HIT = "hit"
const val EXTRA_FORECAST_DATE = "forecast_date"
const val ACTION_SHADE_FOLLOWUP = "ru.keegoo.companion.ACTION_SHADE_FOLLOWUP"
const val EXTRA_FU_DATE = "fu_date"
const val EXTRA_FU_ID = "fu_id"
const val EXTRA_FU_LABEL = "fu_label"
const val EXTRA_FU_TITLE = "fu_title"
const val EXTRA_FU_TEXT = "fu_text"
const val EXTRA_FU_REST_IDS = "fu_rest_ids"
const val EXTRA_FU_REST_LABELS = "fu_rest_labels"
/** Android shows at most three actions and long labels get cut, so two chips ride along. */
const val SHADE_FOLLOWUP_MAX = 2

const val NOTIF_ID_MORNING = 1001
const val NOTIF_ID_CHECKIN = 1002
const val NOTIF_ID_UPDATE  = 1003
const val NOTIF_ID_REVIEW  = 1004
const val NOTIF_ID_MIDDAY  = 1005

data class NotificationCopy(val title: String, val body: String)

// Morning mockups until the LLM forecast is wired: no invented numbers, only tone and one idea.
val MorningCopies = listOf(
    NotificationCopy("Доброе утро", "Прогноз на сегодня готов. Загляни — там пара цифр про вчера и одна мысль на день."),
    NotificationCopy("Новый день", "Самые сложные задачи лучше ставить на первые 2–3 часа, пока внимание свежее."),
    NotificationCopy("Утро без спешки", "Попробуй первые 30 минут не брать телефон — день начнётся спокойнее."),
    NotificationCopy("Как спалось?", "Посмотри, сколько получилось сна и во сколько ты отложил телефон вчера."),
    NotificationCopy("Прогноз на сегодня", "Если вчера было тяжело — сегодня хватит одной большой задачи. Остальное подождёт."),
    NotificationCopy("Доброе утро", "Стакан воды до кофе — самый простой способ проснуться чуть бодрее."),
    NotificationCopy("План на день", "Запиши три дела, которые зависят только от тебя. С ними проще начать."),
    NotificationCopy("Утро", "Короткая прогулка днём снижает стресс сильнее, чем кажется. 15 минут достаточно."),
    NotificationCopy("Новый день", "Переключение между задачами съедает много времени — старайся закрывать блоки целиком."),
    NotificationCopy("Доброе утро", "Вчерашний день уже в цифрах. Посмотри, что получилось, и сравни со своей обычной неделей."),
    NotificationCopy("Прогноз готов", "Телефон экраном вниз на столе заметно снижает желание проверять его без причины."),
    NotificationCopy("Утро", "Хорошее начало — это не про продуктивность. Начни с чего-то приятного и простого."),
)

// Evening check-in: answered right from the notification with three buttons.
val EveningCopies = listOf(
    NotificationCopy("Как прошёл день?", "Нажми — и готово"),
    NotificationCopy("Вечер", "Одно касание: как сегодня?"),
    NotificationCopy("День подходит к концу", "Каким он был? Это поможет завтрашнему прогнозу"),
    NotificationCopy("Пара секунд на себя", "Как ты сегодня? Ответ прямо из уведомления"),
    NotificationCopy("Подведём итог", "Отлично, нормально или тяжело — выбери, и всё"),
)

// Midday: only for someone who has not looked at the app today, so the text must carry no
// reproach and no news that has to be read — one open question. Used when the server text is
// not there in time.
val MiddayCopies = listOf(
    NotificationCopy("Половина дня прошла", "Хочешь увидеть, что заметно по твоему дню?"),
    NotificationCopy("Как идёт день?", "Днём у тебя обычно что-то меняется. Загляни, расскажу что."),
)

/** Deterministic pick per day, so the same text doesn't repeat two days in a row. */
fun <T> List<T>.forToday(): T = this[LocalDate.now().dayOfYear % size]

fun createNotificationChannels(context: Context) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.createNotificationChannel(
        NotificationChannel(CHANNEL_MORNING, "Утренний прогноз", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Ежедневный прогноз на основе данных"
        }
    )
    nm.createNotificationChannel(
        NotificationChannel(CHANNEL_CHECKIN, "Вечерний чек-ин", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Быстрая оценка дня"
        }
    )
    nm.createNotificationChannel(
        NotificationChannel(CHANNEL_REVIEW, "Разбор дня", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Объяснение прошедшего дня сразу после чек-ина"
        }
    )
    nm.createNotificationChannel(
        NotificationChannel(CHANNEL_MIDDAY, "Дневная мысль", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Одна мысль про день, если с утра ты не заглядывал в приложение"
        }
    )
    nm.createNotificationChannel(
        // LOW: the app is distributed as an APK link, so this is the only way to tell people a
        // new build exists — but it is never urgent enough to make a sound.
        NotificationChannel(CHANNEL_UPDATE, "Обновления приложения", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Вышла новая версия"
        }
    )
}

/**
 * «Меня можно обновить» as a notification. The in-app toast only shows while the app is open;
 * with an APK link as the distribution channel that is not enough to get people onto a build
 * that fixes something.
 */
fun showUpdateNotification(context: Context, title: String, body: String, url: String? = null) {
    val intent = if (url.isNullOrBlank()) {
        openAppIntent(context, "update")
    } else {
        PendingIntent.getActivity(
            context, "update".hashCode(),
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
    val notif = NotificationCompat.Builder(context, CHANNEL_UPDATE)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(intent)
        .setAutoCancel(true)
        .build()

    runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_UPDATE, notif) }
}

private fun openAppIntent(context: Context, source: String): PendingIntent = PendingIntent.getActivity(
    context, source.hashCode(),
    Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .putExtra(EXTRA_NOTIF_SOURCE, source),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

/**
 * Local notification texts the server can replace without a build: texts.<key> in the config,
 * each «Заголовок | текст». Built-ins when the config has none or they are malformed.
 * Keys: morning, midday, evening.
 */
fun copyFor(context: Context, key: String, builtIn: List<NotificationCopy>): NotificationCopy {
    val remote = ru.keegoo.companion.data.prefs.ReminderConfig.texts(context, key).mapNotNull(::parseCopy)
    return (remote.ifEmpty { builtIn }).forToday()
}

internal fun parseCopy(line: String): NotificationCopy? {
    val parts = line.split("|", limit = 2).map(String::trim)
    if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) return null
    return NotificationCopy(parts[0], parts[1])
}

fun middayCopyFor(context: Context): NotificationCopy = copyFor(context, "midday", MiddayCopies)

fun showMiddayNotification(context: Context, copy: NotificationCopy = middayCopyFor(context)) {
    val notif = NotificationCompat.Builder(context, CHANNEL_MIDDAY)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(copy.title)
        .setContentText(copy.body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(copy.body))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(openAppIntent(context, "midday"))
        .setDeleteIntent(dismissIntent(context, "midday"))
        .setAutoCancel(true)
        .build()

    runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_MIDDAY, notif) }
    Events.notificationShown("midday")
}

/** Fires when the notification is swiped away (not when it is tapped or its buttons are used). */
private fun dismissIntent(context: Context, kind: String): PendingIntent = PendingIntent.getBroadcast(
    context,
    "dismiss_$kind".hashCode(),
    Intent(context, NotificationDismissReceiver::class.java)
        .setAction(ACTION_NOTIF_DISMISSED)
        .putExtra(EXTRA_DISMISS_KIND, kind),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

/**
 * The morning forecast. With [chips] it also carries follow-up questions as buttons: a tap asks
 * the server and the answer replaces the text right here, without opening the app (plan 1.1.0,
 * item 2). Follow-up was found by under a fifth of active people while it sat only on Home.
 *
 * [alert] is false when the same notification is being rewritten (thinking, answer, failure):
 * no second sound, and no second «shown» event.
 */
fun showMorningNotification(
    context: Context,
    copy: NotificationCopy = copyFor(context, "morning", MorningCopies),
    date: String? = null,
    chips: List<FollowupQuestionDto> = emptyList(),
    note: String? = null,
    alert: Boolean = true,
) {
    val builder = NotificationCompat.Builder(context, CHANNEL_MORNING)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(copy.title)
        .setContentText(copy.body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(copy.body))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(openAppIntent(context, "morning"))
        .setDeleteIntent(dismissIntent(context, "morning"))
        .setOnlyAlertOnce(!alert)
        .setAutoCancel(true)
    if (note != null) builder.setSubText(note)

    if (date != null) {
        chips.take(SHADE_FOLLOWUP_MAX).forEachIndexed { i, chip ->
            val rest = chips.filterNot { it.id == chip.id }
            val intent = Intent(ACTION_SHADE_FOLLOWUP).apply {
                setPackage(context.packageName)
                putExtra(EXTRA_FU_DATE, date)
                putExtra(EXTRA_FU_ID, chip.id)
                putExtra(EXTRA_FU_LABEL, chip.label)
                putExtra(EXTRA_FU_TITLE, copy.title)
                putExtra(EXTRA_FU_TEXT, copy.body)
                putExtra(EXTRA_FU_REST_IDS, rest.map { it.id }.toTypedArray())
                putExtra(EXTRA_FU_REST_LABELS, rest.map { it.label }.toTypedArray())
            }
            builder.addAction(
                0, chip.label,
                PendingIntent.getBroadcast(
                    context, 300 + i, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
    }

    runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_MORNING, builder.build()) }
    if (alert) Events.notificationShown("morning")
}

/**
 * The «разбор дня» itself, delivered right after the check-in. The full LLM text (3–4 sentences,
 * ≤500 chars) rides in BigTextStyle, so the person reads the explanation without opening the app;
 * a tap opens Home for the «Совпало / Не совсем» feedback.
 */
/**
 * «Разбор дня», and — when there is a forecast worth rating — «Совпало?» for this morning.
 *
 * The rating used to live under the forecast on Home, which meant only people who opened the
 * app in the afternoon ever saw it: fewer than half of forecasts got rated while 63% of people
 * answer the evening check-in. This notification already arrives right after that check-in,
 * while the day is still in mind, so the question rides along instead of costing a new push.
 *
 * [forecastDate] is null when there is nothing to rate — no forecast today, or already rated —
 * and then the notification is exactly what it was.
 */
fun showReviewNotification(context: Context, text: String, forecastDate: String? = null) {
    fun rateIntent(hit: Boolean): PendingIntent {
        val intent = Intent(ACTION_RATE_MORNING).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_HIT, hit)
            putExtra(EXTRA_FORECAST_DATE, forecastDate)
        }
        return PendingIntent.getBroadcast(
            context, if (hit) 201 else 202, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    val builder = NotificationCompat.Builder(context, CHANNEL_REVIEW)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Разбор дня")
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(openAppIntent(context, "review"))
        .setDeleteIntent(dismissIntent(context, "review"))
        .setAutoCancel(true)

    if (forecastDate != null) {
        builder
            .setSubText("Утром я предсказал, как пройдёт день")
            .addAction(0, "Совпало", rateIntent(hit = true))
            .addAction(0, "Не совсем", rateIntent(hit = false))
    }

    runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_REVIEW, builder.build()) }
    Events.notificationShown("review")
}

fun showCheckinNotification(
    context: Context,
    copy: NotificationCopy = copyFor(context, "evening", EveningCopies),
    continuation: String? = null,
) {
    fun actionIntent(feel: String): PendingIntent {
        val intent = Intent(ACTION_CHECKIN).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_FEEL, feel)
        }
        val reqCode = feel.hashCode() and 0xFFFF
        return PendingIntent.getBroadcast(
            context, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    val builder = NotificationCompat.Builder(context, CHANNEL_CHECKIN)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(copy.title)
        .setContentText(continuation ?: copy.body)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(openAppIntent(context, "checkin"))
        .setDeleteIntent(dismissIntent(context, "checkin"))
        .setAutoCancel(true)
        .addAction(0, "😊 Отлично",   actionIntent("OK"))
        .addAction(0, "😐 Нормально", actionIntent("MEH"))
        .addAction(0, "😮‍💨 Тяжело",   actionIntent("HARD"))
    if (continuation != null) {
        builder.setStyle(NotificationCompat.BigTextStyle().bigText("$continuation\n\n${copy.body}"))
    }

    // POST_NOTIFICATIONS may be denied — notify() then throws SecurityException on some OEMs
    runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_CHECKIN, builder.build()) }
    Events.notificationShown("checkin")
}
