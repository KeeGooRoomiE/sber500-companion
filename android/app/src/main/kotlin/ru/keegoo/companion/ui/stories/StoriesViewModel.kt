package ru.keegoo.companion.ui.stories

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import ru.keegoo.companion.data.api.model.StoryCoverDto
import ru.keegoo.companion.data.api.model.StoryResponse
import ru.keegoo.companion.data.prefs.markStoryViewed
import ru.keegoo.companion.data.prefs.viewedStories
import ru.keegoo.companion.data.repository.CompanionRepository
import javax.inject.Inject

internal data class ConfirmedStory(val cover: StoryCoverDto, val expiresAt: Long)

internal data class StoriesState(
    val covers: List<ConfirmedStory> = emptyList(),
    val viewed: Set<String> = emptySet(),
    val openingId: String? = null,
    val story: StoryResponse? = null,
    val notice: String? = null,
)

@HiltViewModel
internal class StoriesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CompanionRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(StoriesState())
    val state = mutable.asStateFlow()
    private var refreshJob: Job? = null
    private var expiryJob: Job? = null

    init {
        viewModelScope.launch { context.viewedStories().collect { viewed -> mutable.update { it.copy(viewed = viewed) } } }
    }

    fun refresh() {
        pruneExpired()
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val requestedAt = SystemClock.elapsedRealtime()
            val fetched = repository.getStories().getOrNull()
            val confirmed = fetched?.filter { it.validForMs > 0 }?.map { ConfirmedStory(it, requestedAt + it.validForMs) }
            if (confirmed != null) {
                mutable.update { it.copy(covers = confirmed, notice = null) }
            }
            pruneExpired()
        }
    }

    fun open(id: String) {
        if (mutable.value.openingId != null || mutable.value.story != null) return
        pruneExpired()
        if (mutable.value.covers.none { it.cover.id == id }) {
            mutable.update { it.copy(notice = "Эта история уже недоступна") }
            return
        }
        mutable.update { it.copy(openingId = id, notice = null) }
        viewModelScope.launch {
            val requestedAt = SystemClock.elapsedRealtime()
            val result = repository.getStory(id)
            val story = result.getOrNull()?.takeIf {
                it.id == id && it.cards.isNotEmpty() && requestedAt + it.validForMs > SystemClock.elapsedRealtime()
            }
            val unavailable = story == null && (result.isSuccess ||
                (result.exceptionOrNull() as? HttpException)?.code() == 404)
            mutable.update {
                it.copy(
                    openingId = null,
                    story = story,
                    covers = if (unavailable) it.covers.filterNot { cover -> cover.cover.id == id } else it.covers,
                    notice = when {
                        story != null -> null
                        unavailable -> "Эта история уже недоступна"
                        else -> "Не удалось открыть историю. Попробуй ещё раз"
                    },
                )
            }
            pruneExpired()
        }
    }

    fun complete(id: String) {
        if (id in mutable.value.viewed) return
        mutable.update { it.copy(viewed = it.viewed + id) }
        viewModelScope.launch { context.markStoryViewed(id) }
    }

    fun close() {
        mutable.update { it.copy(story = null) }
    }

    private fun pruneExpired() {
        expiryJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        mutable.update { it.copy(covers = it.covers.filter { cover -> cover.expiresAt > now }) }
        val expiry = mutable.value.covers.minOfOrNull { it.expiresAt } ?: return
        expiryJob = viewModelScope.launch {
            delay((expiry - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
            pruneExpired()
        }
    }
}
