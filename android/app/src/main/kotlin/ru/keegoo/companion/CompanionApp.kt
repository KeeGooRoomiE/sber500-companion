package ru.keegoo.companion

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.HiltAndroidApp
import io.appmetrica.analytics.AppMetrica
import io.appmetrica.analytics.AppMetricaConfig
import ru.keegoo.companion.notifications.createNotificationChannels
import ru.rustore.sdk.pushclient.common.logger.DefaultLogger
import ru.rustore.sdk.pushclient.RuStorePushClient
import ru.keegoo.companion.work.DailyCollectWorker
import ru.keegoo.companion.work.UpdateCheckWorker
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import ru.keegoo.companion.notifications.NotificationScheduler

@HiltAndroidApp
class CompanionApp : Application(), Configuration.Provider {

    // DailyCollectWorker is a @HiltWorker: WorkManager's default factory can't build it.
    @Inject lateinit var workerFactory: HiltWorkerFactory

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.APPMETRICA_KEY.isNotEmpty()) {
            // Location tracking is off on purpose: the privacy policy promises that no
            // geolocation is collected in any form, and AppMetrica would otherwise do it by
            // default. Turning it on again means changing that promise first.
            AppMetrica.activate(
                this,
                AppMetricaConfig.newConfigBuilder(BuildConfig.APPMETRICA_KEY)
                    .withLocationTracking(false)
                    .build(),
            )
        }
        createNotificationChannels(this)
        if (BuildConfig.RUSTORE_PUSH_PROJECT_ID.isNotEmpty()) {
            RuStorePushClient.init(this, BuildConfig.RUSTORE_PUSH_PROJECT_ID, DefaultLogger())
        }
        DailyCollectWorker.schedule(this)
        if (BuildConfig.BUILD_TYPE != "chatPreview") UpdateCheckWorker.schedule(this)
        appScope.launch { NotificationScheduler.ensureScheduled(this@CompanionApp) }
        if (BuildConfig.DEBUG) {
            // Debug: collect once on launch so /data/passive can be checked without waiting 12 h.
            WorkManager.getInstance(this).enqueue(OneTimeWorkRequestBuilder<DailyCollectWorker>().build())
        }
    }
}
