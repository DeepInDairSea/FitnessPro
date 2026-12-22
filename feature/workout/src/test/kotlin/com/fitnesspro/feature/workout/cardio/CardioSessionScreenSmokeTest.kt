package com.fitnesspro.feature.workout.cardio

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import com.fitnesspro.core.data.workout.LogSetInput
import com.fitnesspro.core.data.workout.SummaryInput
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import com.fitnesspro.core.designsystem.theme.FitnessProTheme
import com.fitnesspro.core.domain.repository.ExerciseRepository
import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.core.model.ExerciseType
import com.fitnesspro.core.model.result.Outcome
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 独立有氧页首帧 + 结束时写回本次训练的回归测试。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CardioSessionScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `独立有氧页首帧不崩`() {
        val viewModel = viewModel()
        composeRule.setContent {
            FitnessProTheme {
                CardioSessionScreen(onNavigateBack = {}, viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `结束时把距离与时长写回本次训练`() = runTest {
        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        coEvery { sessionManager.findCardioExercise(any(), any(), any()) } returns null
        coEvery { sessionManager.addCardioExercise(any(), any(), any()) } returns Outcome.Success(77L)
        coEvery { sessionManager.nextSetIndex(any()) } returns 0
        coEvery { sessionManager.logSet(any()) } returns Outcome.Success(mockk(relaxed = true))
        val viewModel = viewModel(sessionManager)

        val ok = viewModel.saveResult(
            "户外跑步",
            CardioSnapshot(distanceMeters = 3210.0, elapsedMs = 960_000L),
        )

        assertTrue(ok)
        coVerify(exactly = 1) {
            sessionManager.addCardioExercise(1L, "户外跑步", ExerciseType.DISTANCE_TIME)
        }
        coVerify(exactly = 1) {
            sessionManager.logSet(
                match<LogSetInput> {
                    it.workoutExerciseId == 77L &&
                        it.setIndex == 0 &&
                        it.distanceMeters == 3210.0 &&
                        it.durationSeconds == 960 &&
                        // 距离类不写次数
                        it.reps == null
                },
            )
        }
    }

    /** 从「训练」tab 日历下方进入时没有进行中的会话，导航传的是 sessionId = 0 */
    @Test
    fun `日历下方进入时自成一条完整训练记录`() = runTest {
        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        coEvery {
            sessionManager.startWorkout(isNull(), "户外跑步", any())
        } returns Outcome.Success(88L)
        coEvery { sessionManager.findCardioExercise(any(), any(), any()) } returns null
        coEvery { sessionManager.addCardioExercise(any(), any(), any()) } returns Outcome.Success(77L)
        coEvery { sessionManager.nextSetIndex(any()) } returns 0
        coEvery { sessionManager.logSet(any()) } returns Outcome.Success(mockk(relaxed = true))
        coEvery { sessionManager.finish(any(), any()) } returns Outcome.Success(mockk(relaxed = true))
        val viewModel = viewModel(sessionManager, sessionId = 0L)

        val ok = viewModel.saveResult(
            "户外跑步",
            CardioSnapshot(distanceMeters = 3210.0, elapsedMs = 960_000L),
        )

        assertTrue(ok)
        // 先建一次自由训练，再把有氧组写进这个新会话
        coVerify(exactly = 1) {
            sessionManager.addCardioExercise(88L, "户外跑步", ExerciseType.DISTANCE_TIME)
        }
        coVerify(exactly = 1) {
            sessionManager.logSet(
                match<LogSetInput> {
                    it.workoutExerciseId == 77L &&
                        it.setIndex == 0 &&
                        it.distanceMeters == 3210.0 &&
                        it.durationSeconds == 960
                },
            )
        }
        // 关键：不能留下一个空壳「进行中」会话，否则今日页会一直挂着"继续训练"
        coVerify(exactly = 1) { sessionManager.finish(88L, SummaryInput()) }
    }

    // ---- 单位：跳绳按次数，不能按距离 ----

    @Test
    fun `跳绳落库写次数 不写距离`() = runTest {
        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        coEvery { sessionManager.findCardioExercise(any(), any(), any()) } returns null
        coEvery { sessionManager.addCardioExercise(any(), any(), any()) } returns Outcome.Success(77L)
        coEvery { sessionManager.nextSetIndex(any()) } returns 0
        coEvery { sessionManager.logSet(any()) } returns Outcome.Success(mockk(relaxed = true))
        val viewModel = viewModel(sessionManager)

        val ok = viewModel.saveResult(
            "跳绳",
            CardioSnapshot(
                activity = CardioActivity.JUMP_ROPE,
                steps = 1_200,
                elapsedMs = 600_000L,
            ),
        )

        assertTrue(ok)
        // 动作类型也必须是「次数 × 时长」，否则历史里跳绳又变回距离表单
        coVerify(exactly = 1) {
            sessionManager.addCardioExercise(1L, "跳绳", ExerciseType.REPS_TIME)
        }
        coVerify(exactly = 1) {
            sessionManager.logSet(
                match<LogSetInput> {
                    it.reps == 1_200 &&
                        it.durationSeconds == 600 &&
                        // 跳绳没有距离，不写 0 米
                        it.distanceMeters == null
                },
            )
        }
    }

    @Test
    fun `划船机只写时长 不写距离`() = runTest {
        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        coEvery { sessionManager.findCardioExercise(any(), any(), any()) } returns null
        coEvery { sessionManager.addCardioExercise(any(), any(), any()) } returns Outcome.Success(77L)
        coEvery { sessionManager.nextSetIndex(any()) } returns 0
        coEvery { sessionManager.logSet(any()) } returns Outcome.Success(mockk(relaxed = true))
        val viewModel = viewModel(sessionManager)

        val ok = viewModel.saveResult(
            "划船机",
            CardioSnapshot(
                activity = CardioActivity.ROWING,
                elapsedMs = 1_200_000L,
            ),
        )

        assertTrue(ok)
        coVerify(exactly = 1) {
            sessionManager.addCardioExercise(1L, "划船机", ExerciseType.TIME)
        }
        coVerify(exactly = 1) {
            sessionManager.logSet(
                match<LogSetInput> {
                    it.durationSeconds == 1_200 &&
                        it.distanceMeters == null &&
                        it.reps == null
                },
            )
        }
    }

    // ---- 界面：主指标跟着计量维度走 ----

    @Test
    fun `跳绳界面显示跳数 不显示距离`() {
        val tracker = CardioTrackerState()
        tracker.update(
            CardioSnapshot(
                isTracking = true,
                activity = CardioActivity.JUMP_ROPE,
                steps = 1_200,
                elapsedMs = 600_000L,
            ),
        )
        val viewModel = viewModel(tracker = tracker, activityKey = "JUMP_ROPE")
        composeRule.setContent {
            FitnessProTheme {
                CardioSessionScreen(onNavigateBack = {}, viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("跳数").assertIsDisplayed()
        composeRule.onNodeWithText("1200 次").assertIsDisplayed()
        // 跳绳不该出现距离
        composeRule.onNodeWithText("距离").assertDoesNotExist()
    }

    @Test
    fun `划船机界面主指标是时长 不是距离`() {
        val tracker = CardioTrackerState()
        tracker.update(
            CardioSnapshot(
                isTracking = true,
                activity = CardioActivity.ROWING,
                elapsedMs = 1_200_000L,
            ),
        )
        val viewModel = viewModel(tracker = tracker, activityKey = "ROWING")
        composeRule.setContent {
            FitnessProTheme {
                CardioSessionScreen(onNavigateBack = {}, viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        // 20 分钟 = 20:00（主指标与时长行各出现一次）
        composeRule.onAllNodesWithText("20:00").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("距离").assertDoesNotExist()
    }

    /**
     * 训练中加有氧、而计划里已经排了同名有氧时：结果要**追加一组**到那个动作上，
     * 不能并列出现第二个"跑步"，也不能覆盖掉已填好的组。
     */
    @Test
    fun `已有同名有氧动作时追加一组而不是新建`() = runTest {
        val sessionManager = mockk<WorkoutSessionManager>(relaxed = true)
        coEvery {
            sessionManager.findCardioExercise(1L, "户外跑步", ExerciseType.DISTANCE_TIME)
        } returns 55L
        // 该动作已经练了两组 → 这次追加第三组（setIndex 从 0 开始）
        coEvery { sessionManager.nextSetIndex(55L) } returns 2
        coEvery { sessionManager.logSet(any()) } returns Outcome.Success(mockk(relaxed = true))
        val viewModel = viewModel(sessionManager)

        val ok = viewModel.saveResult(
            "户外跑步",
            CardioSnapshot(distanceMeters = 3210.0, elapsedMs = 960_000L),
        )

        assertTrue(ok)
        // 不该再新建一个同名动作
        coVerify(exactly = 0) { sessionManager.addCardioExercise(any(), any(), any()) }
        coVerify(exactly = 1) {
            sessionManager.logSet(
                match<LogSetInput> {
                    it.workoutExerciseId == 55L &&
                        it.setIndex == 2 &&
                        it.distanceMeters == 3210.0
                },
            )
        }
    }

    private fun viewModel(
        sessionManager: WorkoutSessionManager = mockk(relaxed = true),
        sessionId: Long = 1L,
        tracker: CardioTrackerState = CardioTrackerState(),
        exerciseRepository: ExerciseRepository = mockk(relaxed = true),
        activityKey: String = "OUTDOOR_RUN",
    ) = CardioSessionViewModel(
        savedStateHandle = SavedStateHandle(
            mapOf("sessionId" to sessionId, "activity" to activityKey),
        ),
        sessionManager = sessionManager,
        tracker = tracker,
        exerciseRepository = exerciseRepository,
    )
}
