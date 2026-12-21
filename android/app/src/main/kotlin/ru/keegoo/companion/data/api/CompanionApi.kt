package ru.keegoo.companion.data.api

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.PUT
import retrofit2.http.Query
import ru.keegoo.companion.data.api.model.ProfileRequest
import ru.keegoo.companion.data.api.model.DayReviewRequest
import ru.keegoo.companion.data.api.model.ExploreRequest
import ru.keegoo.companion.data.api.model.ExploreResponse
import ru.keegoo.companion.data.api.model.FeedbackRequest
import ru.keegoo.companion.data.api.model.FollowupRequest
import ru.keegoo.companion.data.api.model.FollowupResponse
import ru.keegoo.companion.data.api.model.RemoteConfigResponse
import ru.keegoo.companion.data.api.model.VersionResponse
import ru.keegoo.companion.data.api.model.InsightRequest
import ru.keegoo.companion.data.api.model.InsightResponse
import ru.keegoo.companion.data.api.model.HistoryResponse
import ru.keegoo.companion.data.api.model.ReviewResponse
import ru.keegoo.companion.data.api.model.CheckInRequest
import ru.keegoo.companion.data.api.model.EventRequest
import ru.keegoo.companion.data.api.model.MorningMessageResponse
import ru.keegoo.companion.data.api.model.EveningReminderResponse
import ru.keegoo.companion.data.api.model.ReminderSnapshot
import ru.keegoo.companion.data.api.model.ContextAnswerRequest
import ru.keegoo.companion.data.api.model.ContextAnswerResponse
import ru.keegoo.companion.data.api.model.ContextQuestionResponse
import ru.keegoo.companion.data.api.model.StoriesResponse
import ru.keegoo.companion.data.api.model.StoryResponse
import ru.keegoo.companion.data.api.model.PassiveDataRequest
import ru.keegoo.companion.data.api.model.PingRequest
import ru.keegoo.companion.data.api.model.PushTokenRequest

interface CompanionApi {
    @POST("api/v1/chat")
    suspend fun postChat(@Body body: ChatRequest): ChatResponse

    @POST("api/v1/data/passive")
    suspend fun postPassiveData(@Body body: PassiveDataRequest)

    @POST("api/v1/checkin")
    suspend fun postCheckIn(@Body body: CheckInRequest)

    @PUT("api/v1/profile")
    suspend fun putProfile(@Body body: ProfileRequest)

    @GET("api/v1/profile")
    suspend fun getProfile(): ProfileRequest

    @POST("api/v1/ping")
    suspend fun ping(@Body body: PingRequest)

    @PUT("api/v1/push-token")
    suspend fun putPushToken(@Body body: PushTokenRequest)

    @POST("api/v1/followup")
    suspend fun postFollowup(@Body body: FollowupRequest): FollowupResponse

    @POST("api/v1/insight")
    suspend fun postInsight(@Body body: InsightRequest): InsightResponse

    @GET("api/v1/history")
    suspend fun getHistory(): HistoryResponse

    @GET("api/v1/stories")
    suspend fun getStories(@Query("version") version: String): StoriesResponse

    @GET("api/v1/stories/{id}")
    suspend fun getStory(@Path("id") id: String, @Query("version") version: String): StoryResponse

    @POST("api/v1/review/day")
    suspend fun postDayReview(@Body body: DayReviewRequest): ReviewResponse

    @POST("api/v1/review/week")
    suspend fun postWeekReview(): ReviewResponse

    @GET("api/v1/explore")
    suspend fun getExplore(): ExploreResponse

    @POST("api/v1/explore")
    suspend fun postExplore(@Body body: ExploreRequest): ExploreResponse

    @GET("api/v1/config")
    suspend fun getConfig(): RemoteConfigResponse

    @GET("api/v1/version")
    suspend fun getVersion(): VersionResponse

    @POST("api/v1/feedback")
    suspend fun postFeedback(@Body body: FeedbackRequest)

    @GET("api/v1/morning")
    suspend fun getMorning(): MorningMessageResponse

    @POST("api/v1/morning")
    suspend fun postMorningReminder(
        @Body snapshot: ReminderSnapshot,
        @Query("background") background: Boolean,
    ): MorningMessageResponse

    @POST("api/v1/reminder/evening")
    suspend fun postEveningReminder(@Body snapshot: ReminderSnapshot): EveningReminderResponse

    @GET("api/v1/context-question")
    suspend fun activeContextQuestion(): ContextQuestionResponse

    @GET("api/v1/context-question/{id}")
    suspend fun contextQuestion(@Path("id") id: String): ContextQuestionResponse

    @POST("api/v1/context-question/{id}/answer")
    suspend fun answerContextQuestion(@Path("id") id: String, @Body body: ContextAnswerRequest): ContextAnswerResponse

    @POST("api/v1/event")
    suspend fun postEvent(@Body body: EventRequest)
}
