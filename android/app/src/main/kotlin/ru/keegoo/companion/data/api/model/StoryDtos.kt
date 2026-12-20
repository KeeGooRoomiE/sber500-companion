package ru.keegoo.companion.data.api.model

import com.google.gson.annotations.SerializedName

data class StoryCoverDto(
    val id: String,
    val title: String,
    val cover: String,
    val version: String,
    @SerializedName("valid_for_ms") val validForMs: Long,
)

data class StoriesResponse(val stories: List<StoryCoverDto> = emptyList())

data class StoryResponse(
    val id: String,
    val title: String,
    val cards: List<StoryCardDto>,
    @SerializedName("valid_for_ms") val validForMs: Long,
    val exportable: Boolean = false,
)

data class StoryCardDto(
    val title: String,
    val body: String,
    val where: String,
    val theme: String? = null,
    val metric: String? = null,
    val facts: List<StoryFactDto>? = null,
)

data class StoryFactDto(val label: String, val value: String)
