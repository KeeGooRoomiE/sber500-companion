package ru.keegoo.companion.ui.chat

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.keegoo.companion.analytics.Events
import ru.keegoo.companion.data.api.ChatRequest
import ru.keegoo.companion.data.api.ChatResponse
import ru.keegoo.companion.data.api.ChatTurn
import ru.keegoo.companion.data.auth.DeviceCredentials
import ru.keegoo.companion.data.local.chat.ChatHistory
import ru.keegoo.companion.data.local.chat.ChatMessage
import ru.keegoo.companion.data.prefs.profileAnswersNow
import ru.keegoo.companion.data.prefs.saveGeneratedProfileAnswer
import ru.keegoo.companion.data.repository.CompanionRepository
import ru.keegoo.companion.domain.profile.composeProfileForServer
import ru.keegoo.companion.work.DailyCollectWorker
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

private const val PAGE = 32
private const val WINDOW = PAGE * 5
private const val STARTER = "Расскажи подробнее про сегодняшний день"
const val CHAT_INPUT_MAX = 1000
private const val CONTEXT_QUESTION_PREFIX = "context:"

enum class ChatPill(val id: String, val label: String, val prompt: String) {
    Today("today", "Сегодня", "Что у меня происходило сегодня?"),
    Week("week", "За неделю", "Что можешь рассказать за неделю?"),
    Habits("habits", "Мои привычки", "Какие привычки у меня видишь?"),
}

data class ChatState(
    val messages: List<ChatMessage> = emptyList(), // newest first, matching the reversed LazyColumn
    val older: Boolean = false,
    val newer: Boolean = false,
    val ready: Boolean = false,
    val openingError: Boolean = false,
    val sending: Boolean = false,
    val activeRequest: String? = null,
    val suggestions: List<ChatPill> = emptyList(),
    val notice: String? = null,
    val jump: Long? = null,
    val jumpOffset: Int = 0,
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val credentials: DeviceCredentials,
    private val history: ChatHistory,
    private val repository: CompanionRepository,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChatState())
    val state = mutable.asStateFlow()
    private var owner: String? = null
    private var opening = false
    private var loadingPage = false
    private var windowRevision = 0
    private var daily: ChatMessage? = null
    private var openedEntry: Pair<String?, String?>? = null

    fun open(entry: String?, question: String?) {
        val target = entry to question
        if (opening || openedEntry == target && mutable.value.ready) return
        opening = true
        mutable.update { it.copy(openingError = false) }
        viewModelScope.launch {
            try {
                val user = credentials.userId ?: withContext(Dispatchers.IO) {
                    credentials.token()
                    credentials.userId
                } ?: error("Registration unavailable")
                owner = user
                val day = LocalDate.now().toString()
                val previousEntry = saved.get<String>("chat_entry")
                val signature = "$entry|${question.orEmpty()}"
                val restored = saved.get<Long>("anchor")?.takeIf { previousEntry == signature }
                val contextQuestion = if (entry == "context_question" && question != null) {
                    repository.contextQuestion(question)
                } else null
                val prompt = contextQuestion?.let { current ->
                    val id = CONTEXT_QUESTION_PREFIX + current.id
                    val row = ChatMessage(
                        owner = user, messageKey = "question:$id", requestId = id,
                        role = "assistant", text = current.text, source = "context_question", date = current.date,
                        dailyId = id,
                    )
                    if (history.insert(row) > 0) Events.chatDailyQuestion(id)
                    history.byKey(user, row.messageKey)
                }
                daily = null
                val starter = if (prompt == null && entry == "starter" && previousEntry != signature) {
                    history.enqueue(user, "starter:$day", STARTER, "starter", day, null)
                } else null
                saved["chat_entry"] = signature
                val focus = restored ?: prompt?.seq
                showWindow(user, focus, if (restored != null) saved["offset"] ?: 0 else 0)
                daily = prompt?.takeIf { contextQuestion?.status == "open" }
                    ?.takeUnless { history.hasPendingOrAcceptedDailyAnswer(user, it.requestId) }
                setSuggestions()
                val notice = when {
                    entry != "context_question" || contextQuestion?.status == "open" -> null
                    contextQuestion?.status == "answered" -> "Ответ уже сохранён"
                    else -> "Этот вопрос больше не актуален"
                }
                mutable.update { it.copy(ready = true, notice = notice) }
                openedEntry = target
                if (starter != null) {
                    Events.chatRequest(starter.requestId, starter.source, starter.previousCount, null)
                    deliver(starter)
                }
                syncPendingProfile(user)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.update { it.copy(openingError = true) }
            } finally {
                opening = false
            }
        }
    }

    private suspend fun showWindow(user: String, anchor: Long?, offset: Int = 0) {
        windowRevision++
        val recent = if (anchor == null) emptyList() else history.newer(user, anchor, PAGE + 1)
        val before = history.older(user, anchor?.plus(1) ?: Long.MAX_VALUE, PAGE + 1)
        val rows = recent.take(PAGE).asReversed() + before.take(PAGE)
        mutable.update { it.copy(
            messages = rows, newer = recent.size > PAGE, older = before.size > PAGE,
            jump = anchor?.takeIf { seq -> rows.any { row -> row.seq == seq } }, jumpOffset = offset,
        ) }
    }

    fun page(older: Boolean) {
        val user = owner ?: return
        val current = mutable.value
        if (loadingPage || !current.ready || (if (older) !current.older else !current.newer)) return
        val edge = (if (older) current.messages.lastOrNull() else current.messages.firstOrNull()) ?: return
        val revision = windowRevision
        loadingPage = true
        viewModelScope.launch {
            try {
                val found = if (older) history.older(user, edge.seq, PAGE + 1)
                    else history.newer(user, edge.seq, PAGE + 1)
                if (revision != windowRevision) return@launch
                mutable.update { now ->
                    if (older) {
                        val merged = now.messages + found.take(PAGE)
                        now.copy(messages = merged.takeLast(WINDOW), older = found.size > PAGE, newer = now.newer || merged.size > WINDOW)
                    } else {
                        val merged = found.take(PAGE).asReversed() + now.messages
                        now.copy(messages = merged.take(WINDOW), newer = found.size > PAGE, older = now.older || merged.size > WINDOW)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.update { it.copy(notice = "Не удалось загрузить историю") }
            } finally {
                loadingPage = false
            }
        }
    }

    fun rememberAnchor(seq: Long, offset: Int) {
        if (mutable.value.jump != null) return
        saved["anchor"] = seq
        saved["offset"] = offset
    }

    fun jumped(seq: Long) { mutable.update { if (it.jump == seq) it.copy(jump = null) else it } }

    fun send(raw: String, onStored: () -> Unit) = sendMessage(raw, "typed", onStored = onStored)

    fun sendPill(pill: ChatPill) {
        if (daily == null) sendMessage(pill.prompt, "pill", pillId = pill.id)
    }

    private fun sendMessage(raw: String, source: String, pillId: String? = null, onStored: () -> Unit = {}) {
        val user = owner ?: return
        val text = raw.trim()
        if (user != credentials.userId || !mutable.value.ready || mutable.value.sending || text.isEmpty() ||
            text.codePointCount(0, text.length) > CHAT_INPUT_MAX) return
        val question = daily
        mutable.update { it.copy(sending = true, notice = null) }
        viewModelScope.launch {
            try {
                val id = question?.dailyId
                val key = UUID.randomUUID().toString()
                val msg = history.enqueue(user, key, text, source, LocalDate.now().toString(), id) ?: return@launch
                daily = null
                onStored()
                Events.chatRequest(msg.requestId, source, msg.previousCount, id, pillId)
                showWindow(user, null)
                mutable.update { it.copy(jump = it.messages.firstOrNull()?.seq) }
                deliver(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.update { it.copy(notice = "Не удалось открыть переписку. Попробуй ещё раз") }
            } finally {
                mutable.update { it.copy(sending = false) }
            }
        }
    }

    fun retry(message: ChatMessage) {
        if (mutable.value.sending || message.owner != owner) return
        mutable.update { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                history.sent(message.owner, message.requestId)?.let {
                    Events.chatRetry(it.requestId)
                    deliver(it)
                }
            } finally {
                mutable.update { it.copy(sending = false) }
            }
        }
    }

    private suspend fun deliver(msg: ChatMessage) {
        mutable.update { it.copy(sending = true, activeRequest = msg.requestId) }
        val started = SystemClock.elapsedRealtime()
        val key = "reply:${msg.requestId}"
        try {
            check(credentials.userId == msg.owner)
            if (msg.source == "starter" || (msg.source == "pill" && msg.text == ChatPill.Today.prompt)) {
                DailyCollectWorker.runNowAndWait(context, pastDays = 1, timeoutMs = 5_000)
            }
            val contextId = msg.dailyId?.takeIf { it.startsWith(CONTEXT_QUESTION_PREFIX) }
                ?.removePrefix(CONTEXT_QUESTION_PREFIX)
            val question = msg.dailyId?.let { history.byKey(msg.owner, "question:$it") }
            val response = if (contextId != null) {
                val saved = repository.answerContextQuestion(contextId, msg.requestId, msg.text)
                ChatResponse(
                    text = if (saved) "Добавлю это в разбор дня." else "Этот вопрос уже закрыт.",
                    pills = emptyList(),
                    kind = "answer",
                )
            } else {
                chatReply(msg, question)
            }
            check(credentials.userId == msg.owner)
            val answer = response.text.trim()
            require(answer.isNotEmpty() && answer.codePointCount(0, answer.length) <= 1_000)
            val acceptedDaily = msg.dailyId != null && response.kind == "answer"
            val needsProfileSync = acceptedDaily && contextId == null
            history.finish(msg.owner, key, response.kind, answer, answer.lowercase(), Gson().toJson(response.pills.orEmpty()), !needsProfileSync)
            if (msg.dailyId != null && !acceptedDaily) daily = question
            history.byKey(msg.owner, key)?.let { reply ->
                mutable.update { state -> state.copy(messages = state.messages.map { if (it.seq == reply.seq) reply else it }) }
            }
            setSuggestions()
            Events.chatOutcome(msg.requestId, response.kind.ifBlank { "ok" }, SystemClock.elapsedRealtime() - started)
            if (needsProfileSync) syncPendingProfile(msg.owner)
        } catch (e: CancellationException) {
            Events.chatOutcome(msg.requestId, "cancelled", SystemClock.elapsedRealtime() - started)
            throw e
        } catch (_: Exception) {
            Events.chatOutcome(msg.requestId, "error", SystemClock.elapsedRealtime() - started)
        } finally {
            mutable.update { it.copy(sending = false, activeRequest = null) }
        }
    }

    private suspend fun chatReply(msg: ChatMessage, question: ChatMessage?): ChatResponse {
        val recent = history.contextBefore(msg.owner, msg.seq, 8)
        val terms = msg.text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).distinct()
            .filter { it.length >= 4 && it !in stopWords }.sortedByDescending { it.length }.take(2)
        val matches = if (recent.size < 8) emptyList() else terms.flatMap {
            history.searchBefore(msg.owner, recent.last().seq, it)
        }
        val turns = (matches.take(if (question == null) 4 else 3) + recent + listOfNotNull(question))
            .distinctBy { it.seq }.sortedBy { it.seq }.map { ChatTurn(it.role, it.text) }
        return repository.chat(ChatRequest(
            id = msg.requestId, text = msg.text, source = msg.source, date = msg.date,
            dailyQuestionId = msg.dailyId, history = turns,
        ))
    }

    private suspend fun syncPendingProfile(user: String) {
        try {
            syncProfile(user)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The durable unsynced row is retried when chat opens again.
        }
    }

    private suspend fun syncProfile(user: String) {
        if (user != credentials.userId) return
        for (reply in history.awaitingProfile(user)) {
            val id = reply.dailyId ?: continue
            val question = history.byKey(user, "question:$id") ?: continue
            val answer = history.sent(user, reply.requestId) ?: continue
            context.saveGeneratedProfileAnswer(question.text, answer.text, LocalDate.parse(question.date))
            if (repository.putProfile(composeProfileForServer(context.profileAnswersNow())).isSuccess) {
                history.markSynced(user, reply.messageKey)
            }
        }
    }

    private fun setSuggestions() {
        val suggestions = if (daily == null) ChatPill.entries else emptyList()
        mutable.update { it.copy(suggestions = suggestions) }
    }

    private companion object {
        val stopWords = setOf("расскажи", "почему", "вчера", "сегодня", "тогда", "данные", "только", "этого", "какие", "когда", "меня")
    }
}
