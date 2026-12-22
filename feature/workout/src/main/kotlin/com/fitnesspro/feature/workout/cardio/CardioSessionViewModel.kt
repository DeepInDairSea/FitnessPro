package com.fitnesspro.feature.workout.cardio

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fitnesspro.core.data.workout.LogSetInput
import com.fitnesspro.core.data.workout.SummaryInput
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import com.fitnesspro.core.domain.repository.ExerciseRepository
import com.fitnesspro.core.model.CardioMeasurement
import com.fitnesspro.core.model.Exercise
import com.fitnesspro.core.model.ExerciseFilter
import com.fitnesspro.core.model.MuscleGroup
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.result.Outcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 独立有氧页的 ViewModel。
 *
 * 采集本身在 [CardioTrackingService]（前台服务）里，页面只订阅 [CardioTrackerState]；
 * 因此息屏、切页面、旋转都不会丢数据，页面重建也能立刻接上正在进行的记录。
 */
@HiltViewModel
class CardioSessionViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val sessionManager: WorkoutSessionManager,
    tracker: CardioTrackerState,
    exerciseRepository: ExerciseRepository,
) : ViewModel() {

    val sessionId: Long = savedStateHandle.get<Long>("sessionId") ?: 0L

    /** 路由里传的是 CardioActivity 的枚举名，避免中文名在不同页面里对不上 */
    val initialActivityKey: String = savedStateHandle.get<String>("activity").orEmpty()

    /** 入口选中的**动作库动作名**；为空时退回采集档位自己的名字 */
    val initialName: String = savedStateHandle.get<String>("name").orEmpty()

    val snapshot: StateFlow<CardioSnapshot> = tracker.snapshot

    /**
     * 动作库里的全部有氧动作（内置 9 条 + 用户自建的）。
     *
     * 有氧清单来自动作库而不是写死的枚举：用户自建一个有氧动作后，
     * 这里立刻就能选到它，采集档位由 [resolveCardioActivity] 按名字与类型推出来。
     */
    val cardioExercises: StateFlow<List<Exercise>> = exerciseRepository
        .observeFiltered(ExerciseFilter(muscle = MuscleGroup.CARDIO))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 结束时把这次有氧写成一个动作，成绩按**运动类型的计量维度**落库：
     * 距离类写米 + 秒，跳绳写次数 + 秒，只有时长的项目只写秒。
     *
     * 两条路径共用 `addCardioExercise` + `logSet`，与训练页口径一致：
     *  - 从训练执行页进入（sessionId > 0）：写回本次训练，会话由训练页自己收尾；
     *  - 从「训练」tab 日历下方进入（sessionId = 0）：这里还没有会话，
     *    于是先建一次自由训练、写入这一组、再 `finish` 掉 —— 有氧自己成为
     *    历史里一条完整的训练记录，不会留下一个空的"进行中"会话。
     */
    suspend fun saveResult(name: String, s: CardioSnapshot): Boolean {
        val measurement = s.measurement
        val standalone = sessionId <= 0L
        val targetSessionId = if (standalone) createStandaloneSession(name) else sessionId
        if (targetSessionId <= 0L) return false

        val exerciseId = sessionManager.findCardioExercise(
            sessionId = targetSessionId,
            name = name,
            type = measurement.exerciseType,
        ) ?: when (
            val outcome = sessionManager.addCardioExercise(
                sessionId = targetSessionId,
                name = name,
                fallbackType = measurement.exerciseType,
            )
        ) {
            is Outcome.Success -> outcome.data
            else -> return false
        }
        // 追加到已有动作时要用下一个组序号：写 0 会覆盖掉已经填好的那一组
        val setIndex = sessionManager.nextSetIndex(exerciseId)
        val result = sessionManager.logSet(
            LogSetInput(
                workoutExerciseId = exerciseId,
                setIndex = setIndex,
                setType = SetType.NORMAL,
                // 跳绳落次数、距离类落米；互斥写入，避免出现"跳绳 0 米"这种脏数据
                reps = s.measuredReps?.takeIf { measurement == CardioMeasurement.REPS && it > 0 },
                durationSeconds = (s.elapsedMs / 1000L).toInt().takeIf { it > 0 },
                distanceMeters = s.distanceMeters.takeIf {
                    measurement == CardioMeasurement.DISTANCE && it > 0.0
                },
                notes = if (s.distanceIsEstimated) "室内步数估算" else null,
            ),
        )
        if (result !is Outcome.Success) return false

        if (standalone) {
            // 数据已经落库；finish 只负责把状态改成 COMPLETED 并算汇总。
            // 即使它失败也不该让页面报"保存失败"——记录本身没有丢。
            runCatching { sessionManager.finish(targetSessionId, SummaryInput()) }
        }
        return true
    }

    private suspend fun createStandaloneSession(name: String): Long =
        when (val outcome = sessionManager.startWorkout(planId = null, planNameFallback = name)) {
            is Outcome.Success -> outcome.data
            else -> 0L
        }
}
