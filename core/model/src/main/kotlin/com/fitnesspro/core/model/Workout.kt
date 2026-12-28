package com.fitnesspro.core.model

import kotlinx.serialization.Serializable

/** 休息计时状态 —— 唯一真理是 endAtEpochMs，其余都是它的视图 */
@Serializable
sealed interface RestState {
    @Serializable
    data object Idle : RestState

    /** 计时进行中或已暂停。pausedRemainingMs 非空表示已暂停 */
    @Serializable
    data class Running(
        val endsAtEpochMs: Long,
        val plannedSeconds: Int,
        val pausedRemainingMs: Long? = null,
        /** 触发本次休息的动作名，用于通知与 TTS 播报 */
        val exerciseName: String = "",
        /** 下一组的简短描述，如 "60kg × 8" */
        val nextSetHint: String = "",
    ) : RestState {

        fun remainingMs(nowEpochMs: Long): Long =
            pausedRemainingMs ?: (endsAtEpochMs - nowEpochMs).coerceAtLeast(0L)

        val isPaused: Boolean get() = pausedRemainingMs != null
    }

    /** 已结束但用户尚未回到训练页 —— 需要显式提示"休息已结束"，而不是静默回到 Idle */
    @Serializable
    data object Finished : RestState
}

/** 训练中一组的状态视图 */
@Serializable
data class ActiveSet(
    val id: Long,
    val setIndex: Int,
    val setType: SetType,
    val status: SetStatus,
    val targetReps: String? = null,
    val targetWeightKg: Double? = null,
    val targetDurationSeconds: Int? = null,
    /** 实际成绩 */
    val weightKg: Double? = null,
    val reps: Int? = null,
    val durationSeconds: Int? = null,
    val distanceMeters: Double? = null,
    val leftReps: Int? = null,
    val rightReps: Int? = null,
    val rpe: Double? = null,
    val isPersonalRecord: Boolean = false,
    val prType: PrType? = null,
) {
    fun toRecord(exerciseType: ExerciseType): SetRecord = SetRecord(
        exerciseType = exerciseType,
        setType = setType,
        status = status,
        weightKg = weightKg,
        reps = reps,
        durationSeconds = durationSeconds,
        distanceMeters = distanceMeters,
        leftReps = leftReps,
        rightReps = rightReps,
        rpe = rpe,
    )
}

/** 训练中一个动作的状态视图 */
@Serializable
data class ActiveExercise(
    val id: Long,
    val exercise: ExerciseSnapshot,
    val orderIndex: Double,
    val supersetTag: Int? = null,
    /** 从计划快照下来的角色（主攻/复习/顺带）；训练中临时加的动作默认主攻 */
    val role: ExerciseRole = ExerciseRole.MAIN,
    val restSeconds: Int,
    /**
     * 本次训练里这个动作单独指定的重量单位。
     * null = 跟随全局 `UserSettings.weightUnit`；非 null 时该动作的所有历史成绩、
     * 最佳成绩、输入值都按它换算展示，但 DB 里的 kg 真值不变。
     */
    val weightUnit: WeightUnit? = null,
    val notes: String? = null,
    val status: ExerciseStatus = ExerciseStatus.PENDING,
    val media: MediaRef? = null,
    val isAdhoc: Boolean = false,
    val sets: List<ActiveSet> = emptyList(),
    /** 上次训练该动作的成绩，用于"上次：60kg × 8, 8, 7"回显 */
    val lastSessionSets: List<SetRecord> = emptyList(),
    /** 历史最佳单组：不同项目类型的"最佳"口径不同（重量 / 距离 / 时长） */
    val bestWeightKg: Double? = null,
    val bestReps: Int? = null,
    val bestDistanceMeters: Double? = null,
    val bestDurationSeconds: Int? = null,
) {
    val completedSetCount: Int get() = sets.count { it.status == SetStatus.COMPLETED }
    val skippedSetCount: Int get() = sets.count { it.status == SetStatus.SKIPPED }
    val totalSetCount: Int get() = sets.size
    /** 还需要完成的组数：跳过组不再计入，否则进度条永远到不了 100% */
    val plannedSetCount: Int get() = (sets.size - skippedSetCount).coerceAtLeast(0)
    /** 全部组已有结论（完成或跳过）——用于"已完成目标"徽标 */
    val isResolved: Boolean get() = sets.isNotEmpty() && sets.none { it.status == SetStatus.PENDING }
    val nextPendingSetIndex: Int? get() = sets.firstOrNull { it.status == SetStatus.PENDING }?.setIndex
}

/** 训练会话的完整状态 —— 由 WorkoutSessionManager 重建，不缓存在内存之外的地方 */
@Serializable
data class ActiveWorkout(
    val sessionId: Long,
    val planId: Long? = null,
    val planName: String,
    val startedAt: Long,
    val status: SessionStatus = SessionStatus.IN_PROGRESS,
    val pausedTotalSeconds: Int = 0,
    val isPaused: Boolean = false,
    /**
     * 已用计时的数据库口径：暂停时 activeSegmentStartedAt 为 null、
     * totalDurationSeconds 已把当前段折算进来 —— UI 计时必须与它同源，
     * 否则暂停期间"已用时间"会继续走（此前就是 UI 用 now-startedAt 自己算导致的）。
     */
    val totalDurationSeconds: Int = 0,
    /** 当前计时段的起点；null = 暂停中（或还没有任何计时段） */
    val activeSegmentStartedAt: Long? = null,
    val bodyWeightKg: Double? = null,
    val exercises: List<ActiveExercise> = emptyList(),
    val currentExerciseIndex: Int = 0,
    val currentSetIndex: Int = 0,
    val rest: RestState = RestState.Idle,
    /** 实时估算消耗（kcal，已完成组的逐组累加值）；null 表示还没算过 */
    val estimatedCalories: Double? = null,
    /** 累计消耗对应的有效训练秒数：UI 跳字 = 累计值 + (当前有效秒数 − 基准) 的 MET 估算 */
    val caloriesAccruedAtSeconds: Int? = null,
) {
    val currentExercise: ActiveExercise? get() = exercises.getOrNull(currentExerciseIndex)
    val totalCompletedSets: Int get() = exercises.sumOf { it.completedSetCount }
    val totalSets: Int get() = exercises.sumOf { it.totalSetCount }
    /** 需要完成的组数（排除已跳过的组），进度条以它为分母 */
    val totalPlannedSets: Int get() = exercises.sumOf { it.plannedSetCount }
    val totalVolumeKg: Double
        get() = VolumePreview.totalVolume(exercises, bodyWeightKg, includeWarmup = false)
}

/** 上一次训练成绩摘要 */
data class LastPerformance(
    val sets: List<SetRecord> = emptyList(),
) {
    val isEmpty: Boolean get() = sets.isEmpty()

    /** 形如 "60 kg × 8, 8, 7"；切到磅时是 "132.28 lb × 8, 8, 7" */
    fun summaryText(weightUnit: WeightUnit): String {
        if (sets.isEmpty()) return ""
        return sets.joinToString(", ") { s ->
            val w = s.weightKg?.let { UnitConversion.formatWeightFromKg(it, weightUnit) }
            when {
                w != null && s.reps != null -> "$w × ${s.reps}"
                s.reps != null -> "${s.reps}次"
                s.durationSeconds != null -> "${s.durationSeconds}s"
                else -> "-"
            }
        }
    }
}

/** 训练总结 */
@Serializable
data class WorkoutSummary(
    val sessionId: Long,
    /**
     * 来源计划。为 null 表示自由训练 —— 总结页的"与上次对比"只在同一计划内比较，
     * 拿自由训练去和历史计划比是在制造噪音。
     */
    val planId: Long? = null,
    val planName: String,
    val status: SessionStatus,
    val durationSeconds: Int,
    val pausedSeconds: Int,
    val totalVolumeKg: Double,
    val totalSets: Int,
    val totalReps: Int,
    /** 估算消耗（kcal，多因素四级降级估算）；null 表示旧数据未估算 */
    val estimatedCalories: Double? = null,
    /** 本次估算所用层级（决定精度提示文案）；null 表示旧数据 */
    val estimationLevel: EstimationLevel? = null,
    /** 本次训练使用的卡路里口径（落库值，不受事后切换设置影响） */
    val calorieMode: CalorieEstimationMode = CalorieEstimationMode.WORK,
    val prs: List<PrHit> = emptyList(),
    /** 逐动作明细：分享卡片用它列出"练了什么、练了多少" */
    val exercises: List<SummaryExercise> = emptyList(),
    val startedAt: Long = 0L,
    val completedAt: Long? = null,
)

/** 总结页/分享卡片的单动作汇总 */
@Serializable
data class SummaryExercise(
    val name: String,
    val completedSets: Int,
    /** 该动作完成的次数合计（组数 × 次数的纵向汇总） */
    val totalReps: Int = 0,
    val volumeKg: Double,
    val bestWeightKg: Double? = null,
    val bestReps: Int? = null,
    val distanceMeters: Double? = null,
)

@Serializable
data class PrHit(
    val exerciseName: String,
    val prType: PrType,
    val value: Double,
    val reps: Int? = null,
    val previousValue: Double? = null,
    /** 创造该纪录的那一组的重量；用于把「容量 1500kg」还原成「60kg × 25 次」 */
    val weightKg: Double? = null,
)

/** 历史记录列表项 */
@Serializable
data class SessionSummary(
    val id: Long,
    val planId: Long? = null,
    val planName: String,
    val startedAt: Long,
    val completedAt: Long? = null,
    val status: SessionStatus,
    val durationSeconds: Int,
    val totalVolumeKg: Double,
    val totalSets: Int,
    val totalReps: Int,
    val prCount: Int = 0,
    /** 回收站：非 null 表示已删除（仅回收站列表使用） */
    val deletedAt: Long? = null,
)

/**
 * 完成一组的结果。
 * 注意：PR 命中列表可能为空（首次训练或未破纪录），这不是失败。
 */
data class SetLogResult(
    val setId: Long,
    val prHits: List<PrHit> = emptyList(),
    val restSeconds: Int = 0,
)

/** 容量预览（供 UI 顶部实时显示用，避免跨模块依赖计算器） */
internal object VolumePreview {
    fun totalVolume(exercises: List<ActiveExercise>, bodyWeightKg: Double?, includeWarmup: Boolean): Double =
        exercises.sumOf { ex ->
            ex.sets.sumOf { s ->
                if (!includeWarmup && s.setType == SetType.WARMUP) return@sumOf 0.0
                if (s.status != SetStatus.COMPLETED) return@sumOf 0.0
                val w = s.weightKg ?: 0.0
                when (ex.exercise.type) {
                    ExerciseType.WEIGHT_REPS -> w * (s.reps ?: 0)
                    ExerciseType.REPS_ONLY -> ((bodyWeightKg ?: 0.0) + w) * (s.reps ?: 0)
                    ExerciseType.REPS_COUNT -> (s.reps ?: 0).toDouble()
                    ExerciseType.WEIGHT_TIME -> w * ((s.durationSeconds ?: 0) / 60.0)
                    ExerciseType.WEIGHT_DISTANCE_TIME -> w * (s.distanceMeters ?: 0.0)
                    // 跳绳等「次数 × 时长」没有负重，不计入重量容量
                    ExerciseType.TIME, ExerciseType.DISTANCE_TIME, ExerciseType.REPS_TIME -> 0.0
                }
            }
        }
}
