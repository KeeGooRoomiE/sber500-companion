package ru.keegoo.companion.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import ru.keegoo.companion.BuildConfig
import ru.keegoo.companion.analytics.Events
import ru.keegoo.companion.analytics.Events.ChatEntryPoint
import ru.keegoo.companion.data.prefs.isOnboarded
import ru.keegoo.companion.data.prefs.setOnboarded
import ru.keegoo.companion.ui.chat.ChatScreen
import ru.keegoo.companion.ui.motion.BackdropState
import ru.keegoo.companion.ui.motion.CompanionBackdrop
import ru.keegoo.companion.ui.motion.LocalBackdrop
import ru.keegoo.companion.ui.onboarding.OnboardingScreen
import ru.keegoo.companion.ui.profile.ProfileScreen
import ru.keegoo.companion.ui.update.UpdateToast

private const val ROUTE_ONBOARDING = "onboarding"
private const val ROUTE_HOME = "home"
private const val ROUTE_PROFILE = "profile"
private const val ROUTE_CHAT = "chat"
private const val CONTEXT_QUESTION_ARG = "questionId"
private const val ROUTE_CONTEXT_QUESTION = "chat/question/{$CONTEXT_QUESTION_ARG}"

// One backdrop and one SharedTransitionLayout above NavHost: the background never
// restarts between screens, and the orb / hero card can fly from one screen to the other.
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun CompanionNavHost(pendingContextQuestion: String? = null, onContextQuestionOpened: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backdrop = remember { BackdropState() }
    val onboarded by produceState<Boolean?>(initialValue = null) { value = context.isOnboarded() }

    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            CompanionBackdrop(Modifier.fillMaxSize())

            val start = onboarded
            if (start != null) {
                val navController = rememberNavController()
                val destination by navController.currentBackStackEntryAsState()
                val canOpenQuestion = destination?.destination?.route?.let { it != ROUTE_ONBOARDING } == true
                LaunchedEffect(canOpenQuestion, pendingContextQuestion) {
                    if (canOpenQuestion && pendingContextQuestion != null) {
                        navController.openContextQuestion(pendingContextQuestion, ChatEntryPoint.ContextQuestionPush)
                        onContextQuestionOpened()
                    }
                }
                DisposableEffect(navController) {
                    val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, dest, _ ->
                        dest.route?.let(Events::screenView)
                    }
                    navController.addOnDestinationChangedListener(listener)
                    onDispose { navController.removeOnDestinationChangedListener(listener) }
                }
                SharedTransitionLayout {
                    NavHost(
                        navController = navController,
                        startDestination = if (start) ROUTE_HOME else ROUTE_ONBOARDING,
                        // Default is a 700 ms crossfade; shared elements carry the motion instead.
                        enterTransition = { fadeIn(tween(300, delayMillis = 120)) },
                        exitTransition = { fadeOut(tween(150)) },
                        popEnterTransition = { fadeIn(tween(300, delayMillis = 120)) },
                        popExitTransition = { fadeOut(tween(150)) },
                    ) {
                        composable(ROUTE_ONBOARDING) {
                            OnboardingScreen(
                                sharedScope = this@SharedTransitionLayout,
                                animatedScope = this@composable,
                                onFinish = {
                                    scope.launch { context.setOnboarded() }
                                    navController.navigate(ROUTE_HOME) {
                                        popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                                    }
                                },
                            )
                        }
                        composable(ROUTE_HOME) { entry ->
                            HomeScreen(
                                sharedScope = this@SharedTransitionLayout,
                                animatedScope = this@composable,
                                onOpenProfile = {
                                    if (entry.settled()) {
                                        navController.navigate(ROUTE_PROFILE) { launchSingleTop = true }
                                    }
                                },
                                onOpenChat = { question ->
                                    if (question == null) navController.openChat(entry, ChatEntryPoint.HomeButton)
                                    else if (entry.settled()) navController.openContextQuestion(question, ChatEntryPoint.HomeDailyQuestion)
                                },
                            )
                        }
                        composable(ROUTE_PROFILE) { entry ->
                            ProfileScreen(
                                sharedScope = this@SharedTransitionLayout,
                                animatedScope = this@composable,
                                onBack = { if (entry.settled()) navController.popBackStack() },
                                onOpenChat = { point -> navController.openChat(entry, point) },
                            )
                        }
                        composable(ROUTE_CHAT) { entry ->
                            ChatScreen(
                                sharedScope = this@SharedTransitionLayout,
                                animatedScope = this@composable,
                                entry = "starter",
                                dailyQuestion = null,
                                onBack = { if (entry.settled()) navController.popBackStack() },
                            )
                        }
                        composable(ROUTE_CONTEXT_QUESTION) { entry ->
                            ChatScreen(
                                sharedScope = this@SharedTransitionLayout,
                                animatedScope = this@composable,
                                entry = "context_question",
                                dailyQuestion = entry.arguments?.getString(CONTEXT_QUESTION_ARG),
                                onBack = { if (entry.settled()) navController.popBackStack() },
                            )
                        }
                    }
                }
                // «Меня можно обновить» over every screen once the person is past onboarding
                if (start && BuildConfig.BUILD_TYPE != "chatPreview") {
                    UpdateToast(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

private fun NavHostController.openChat(entry: NavBackStackEntry, point: ChatEntryPoint) {
    if (!entry.settled()) return
    navigate(ROUTE_CHAT) { launchSingleTop = true }
    Events.chatOpen(point)
}

private fun NavHostController.openContextQuestion(id: String, point: ChatEntryPoint) {
    if (currentBackStackEntry?.arguments?.getString(CONTEXT_QUESTION_ARG) == id) return
    navigate("chat/question/$id")
    Events.chatOpen(point)
}

/**
 * True once this screen has finished arriving, so it is safe to leave it.
 *
 * The transitions here leave a deliberate gap: the outgoing screen fades out in 150 ms while
 * the incoming one waits 120 ms before it starts, which is what lets the shared orb carry the
 * motion. Tapping through that gap — orb, then straight back — started a second transition on
 * top of the first, and both entries were left part-way with nothing but the background drawn.
 *
 * Gating on RESUMED drops taps that land inside the window instead of acting on them.
 */
private fun NavBackStackEntry.settled(): Boolean =
    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
