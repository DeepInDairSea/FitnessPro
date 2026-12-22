package com.fitnesspro.feature.workout

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import com.fitnesspro.core.common.navigation.NavResultBus
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import com.fitnesspro.core.designsystem.theme.FitnessProTheme
import com.fitnesspro.core.domain.repository.ExerciseRepository
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.repository.StatsRepository
import com.fitnesspro.core.model.ActiveExercise
import com.fitnesspro.core.model.ActiveSet
import com.fitnesspro.core.model.ActiveWorkout
import com.fitnesspro.core.model.ExerciseSnapshot
import com.fitnesspro.core.model.ExerciseType
import com.fitnesspro.core.model.SetStatus
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.UserSettings
import com.fitnesspro.feature.workout.cardio.CardioTrackerState
import com.fitnesspro.feature.workout.timer.RestAlarmRecovery
import com.fitnesspro.feature.workout.timer.RestAlertController
import com.fitnesspro.feature.workout.voice.WorkoutVoiceCoach
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 完整训练页首帧冒烟：把 ViewModel 的真实 init / uiState 组合与页面顶层组合都跑一遍。
 * 「进入训练必崩」如果不能在这里复现，就可以把嫌疑收敛到真机特有的路径
 * （Hilt 注入、权限弹窗、前台服务），而不是继续盲改 UI。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WorkoutScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `空训练首帧不崩`() {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns flowOf(UserSettings())
        coEvery { settings.current() } returns UserSettings()

        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        every { sessionManager.observeWorkout(any()) } returns flowOf(null)

        val navBus = mockk<NavResultBus>(relaxed = true)
        every { navBus.observe(any()) } returns flowOf()

        val alertController = mockk<RestAlertController>(relaxed = true)
        every { alertController.isAlerting } returns MutableStateFlow(false)

        val viewModel = WorkoutViewModel(
            savedStateHandle = SavedStateHandle(mapOf("sessionId" to 1L)),
            sessionManager = sessionManager,
            settings = settings,
            exerciseRepository = mockk<ExerciseRepository>(relaxed = true),
            statsRepository = mockk<StatsRepository>(relaxed = true),
            navResultBus = navBus,
            alertController = alertController,
            alarmRecovery = mockk<RestAlarmRecovery>(relaxed = true),
            voiceCoach = mockk<WorkoutVoiceCoach>(relaxed = true),
            cardioState = CardioTrackerState(),
        )

        composeRule.setContent {
            FitnessProTheme {
                WorkoutScreen(
                    onFinished = {},
                    onNavigateBack = {},
                    onOpenExercisePicker = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `含有氧动作且展开时首帧不崩`() {
        val workout = ActiveWorkout(
            sessionId = 1L,
            planName = "测试训练",
            startedAt = System.currentTimeMillis(),
            currentExerciseIndex = 0,
            currentSetIndex = 0,
            exercises = listOf(
                ActiveExercise(
                    id = 2L,
                    exercise = ExerciseSnapshot(
                        definitionId = null,
                        name = "户外跑步",
                        type = ExerciseType.DISTANCE_TIME,
                    ),
                    orderIndex = 0.0,
                    restSeconds = 0,
                    sets = listOf(
                        ActiveSet(
                            id = 20L,
                            setIndex = 0,
                            setType = SetType.NORMAL,
                            status = SetStatus.PENDING,
                        ),
                    ),
                ),
            ),
        )

        val viewModel = viewModelWith(workout)
        composeRule.setContent {
            FitnessProTheme {
                WorkoutScreen(
                    onFinished = {},
                    onNavigateBack = {},
                    onOpenExercisePicker = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun viewModelWith(workout: ActiveWorkout): WorkoutViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns flowOf(UserSettings())
        coEvery { settings.current() } returns UserSettings()
        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        every { sessionManager.observeWorkout(any()) } returns flowOf(workout)
        val navBus = mockk<NavResultBus>(relaxed = true)
        every { navBus.observe(any()) } returns flowOf()
        val alertController = mockk<RestAlertController>(relaxed = true)
        every { alertController.isAlerting } returns MutableStateFlow(false)
        return WorkoutViewModel(
            savedStateHandle = SavedStateHandle(mapOf("sessionId" to 1L)),
            sessionManager = sessionManager,
            settings = settings,
            exerciseRepository = mockk<ExerciseRepository>(relaxed = true),
            statsRepository = mockk<StatsRepository>(relaxed = true),
            navResultBus = navBus,
            alertController = alertController,
            alarmRecovery = mockk<RestAlarmRecovery>(relaxed = true),
            voiceCoach = mockk<WorkoutVoiceCoach>(relaxed = true),
            cardioState = CardioTrackerState(),
        )
    }
}
