package ru.keegoo.companion.ui

import ru.keegoo.companion.data.collector.hasUsageAccess
import androidx.health.connect.client.HealthConnectClient
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import ru.keegoo.companion.analytics.Events
import ru.keegoo.companion.data.auth.DeviceCredentials
import ru.keegoo.companion.data.prefs.ActivityMarker
import ru.keegoo.companion.data.repository.CompanionRepository
import ru.keegoo.companion.notifications.EXTRA_NOTIF_SOURCE
import ru.keegoo.companion.ui.theme.CompanionTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var repository: CompanionRepository
    @Inject lateinit var credentials: DeviceCredentials
    private var pendingContextQuestion by mutableStateOf<String?>(null)

    override fun onStart() {
        super.onStart()
        // Every open leaves a mark; analytics hears only about a new session (30 min apart).
        if (ActivityMarker.markOpen(this)) {
            val source = intent.getStringExtra(EXTRA_NOTIF_SOURCE)
                ?: if (intent.data?.scheme == "companion") "link" else "launcher"
            val usage = hasUsageAccess()
            lifecycleScope.launch {
                // Any Health Connect read permission granted counts: the question is «is there a data source».
                val health = runCatching {
                    HealthConnectClient.getOrCreate(this@MainActivity).permissionController
                        .getGrantedPermissions().isNotEmpty()
                }.getOrNull()
                Events.appOpen(source, usage, health)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        captureInstallSource(intent)
        if (savedInstanceState == null) recordNotification(intent)
        pendingContextQuestion = if (savedInstanceState == null) intent.contextQuestionId()
            else savedInstanceState.getString("pending_context_question")

        setContent {
            CompanionTheme {
                CompanionNavHost(pendingContextQuestion, onContextQuestionOpened = { pendingContextQuestion = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureInstallSource(intent)
        recordNotification(intent)
        intent.contextQuestionId()?.let { pendingContextQuestion = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pending_context_question", pendingContextQuestion)
    }

    private fun recordNotification(intent: Intent) {
        val source = intent.getStringExtra(EXTRA_NOTIF_SOURCE)
            ?: "context_question".takeIf { intent.contextQuestionId() != null }
            ?: return
        lifecycleScope.launch { repository.postEvent("notification_opened:$source") }
    }

    private fun captureInstallSource(intent: Intent) {
        // The channel link must land before the first request registers the device.
        intent.data?.takeIf { it.scheme == "companion" && it.host == "install" }?.let {
            credentials.captureInstallSource(it.getQueryParameter("src"), it.getQueryParameter("c"))
        }
    }
}

private fun Intent.contextQuestionId(): String? {
    val uri = data
    val raw = when {
        uri?.scheme == "companion" && uri.host == "context-question" -> uri.pathSegments.singleOrNull()
        uri == null -> getStringExtra("question_id")
        else -> null
    }
    return raw?.toLongOrNull()?.takeIf { it > 0 }?.toString()
}
