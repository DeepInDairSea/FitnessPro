package com.fitnesspro.core.data.workout

import androidx.room.withTransaction
import com.fitnesspro.core.data.mapper.mediaRefOf
import com.fitnesspro.core.data.mapper.toEnum
import com.fitnesspro.core.database.FitnessDatabase
import com.fitnesspro.core.database.dao.ExerciseDao
import com.fitnesspro.core.database.dao.PersonalRecordDao
import com.fitnesspro.core.database.dao.PrSourceRow
import com.fitnesspro.core.database.dao.PlanDao
import com.fitnesspro.core.database.dao.WorkoutDao
import com.fitnesspro.core.database.entity.ExerciseDefinitionEntity
import com.fitnesspro.core.database.entity.PersonalRecordEntity
import com.fitnesspro.core.database.entity.WorkoutExerciseEntity
import com.fitnesspro.core.database.entity.WorkoutSessionEntity
import com.fitnesspro.core.database.entity.WorkoutSessionStateEntity
import com.fitnesspro.core.database.entity.WorkoutSetEntity
import com.fitnesspro.core.domain.calculator.PersonalRecordDetector
import com.fitnesspro.core.domain.calculator.TrainingAdvisor
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.calculator.AdvancedCalorieEstimator
import com.fitnesspro.core.domain.calculator.VolumeCalculator
import com.fitnesspro.core.domain.repository.BodyRepository
import com.fitnesspro.core.domain.repository.PersonalRecordRepository
import com.fitnesspro.core.domain.timer.RestTimerGateway
import com.fitnesspro.core.domain.timer.RestTimerReconciler
import com.fitnesspro.core.domain.workout.DraftRecoveryPolicy
import com.fitnesspro.core.domain.workout.WorkoutDraft
import com.fitnesspro.core.model.ActiveExercise
import com.fitnesspro.core.model.ActiveSet
import com.fitnesspro.core.model.ActiveWorkout
import com.fitnesspro.core.model.CalorieEstimationMode
import com.fitnesspro.core.model.ExerciseRole
import com.fitnesspro.core.model.ExerciseSnapshot
import com.fitnesspro.core.model.ExerciseStatus
import com.fitnesspro.core.model.ExerciseTrainingPref
import com.fitnesspro.core.model.ExerciseType
import com.fitnesspro.core.model.EstimationLevel
import com.fitnesspro.core.model.IntensityZone
import com.fitnesspro.core.model.MediaType
import com.fitnesspro.core.model.MediaRef
import com.fitnesspro.core.model.MuscleGroup
import com.fitnesspro.core.model.PrHit
import com.fitnesspro.core.model.PrType
import com.fitnesspro.core.model.RestState
import com.fitnesspro.core.model.SessionDetail
import com.fitnesspro.core.model.SessionExerciseDetail
import com.fitnesspro.core.model.SessionSetDetail
import com.fitnesspro.core.model.SessionStatus
import com.fitnesspro.core.model.SummaryExercise
import com.fitnesspro.core.model.SetLogResult
import com.fitnesspro.core.model.SetRecord
import com.fitnesspro.core.model.SetStatus
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.UnitConversion
import com.fitnesspro.core.model.WeightUnit
import com.fitnesspro.core.model.WorkoutSummary
import com.fitnesspro.core.model.result.Outcome
import com.fitnesspro.core.model.result.runCatchingOutcomeSuspend
import com.fitnesspro.core.model.time.TimeProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * 开始训练时的数据填充模式（PRD FR-10）。
 *
 * 曾有第三个值 `BLANK`（不带入任何数据），但它从未被实现：
 * 填充逻辑会直接落到"按计划处方"的分支，行为与 PLAN_TARGETS 完全相同。
 * 一个名字与行为不符的死值是埋雷 —— 谁将来传了 BLANK 都不会报错，
 * 只会得到错误的填充结果。已删除；将来需要时先实现再提供。
 */
enum class PrefillMode { LAST_SESSION, PLAN_TARGETS, BLANK }

/**
 * 「本次休息」在 DB 里的原始持久化值。
 * 闹钟重排只能读这里的 [endsAtEpochMs]，不得用当前时间加剩余秒数重新推算。
 */
data class ActiveRestSnapshot(
    val sessionId: Long,
    val endsAtEpochMs: Long?,
    val plannedSeconds: Int?,
    val pausedRemainingMs: Long?,
    val exerciseName: String,
    val nextSetHint: String,
)

data class LogSetInput(
    val workoutExerciseId: Long,
    val setIndex: Int,
    val setType: SetType = SetType.NORMAL,
    /** 用户输入的重量（原始单位）；内部统一换算为 kg 存储 */
    val weightInput: Double? = null,
    val unit: WeightUnit = WeightUnit.KG,
    val reps: Int? = null,
    val durationSeconds: Int? = null,
    val distanceMeters: Double? = null,
    val leftReps: Int? = null,
    val rightReps: Int? = null,
    val rpe: Double? = null,
    val notes: String? = null,
)

data class SummaryInput(
    val completedFully: Boolean = true,
    val notes: String? = null,
    val perceivedEffort: Int? = null,
    val mood: String? = null,
)

/**
 * 训练执行引擎 —— 全项目风险最高的模块（PRD M4-2 / 风险 R3）。
 *
 * 三条不变量：
 *  1. **完成一组 = 一次数据库事务**。不存在"训练结束才批量保存"，因此任何时刻杀进程，
 *     最多丢失"正在输入但未提交"的那一组。
 *  2. **正确性不依赖任何后台机制**。倒计时永远由持久化的 endsAtEpochMs 计算；
 *     通知丢失、闹钟延迟、进程被杀都只影响"提示"，不影响"数据"。
 *  3. **所有写操作串行化**。用户可能连点两次"完成一组"，Mutex 保证光标推进与 PR 判定无竞态。
 */
@Singleton
class WorkoutSessionManager @Inject constructor(
    private val database: FitnessDatabase,
    private val workoutDao: WorkoutDao,
    private val planDao: PlanDao,
    private val exerciseDao: ExerciseDao,
    private val prDao: PersonalRecordDao,
    private val settings: SettingsRepository,
    private val bodyRepository: BodyRepository,
    private val prDetector: PersonalRecordDetector,
    private val personalRecordRepository: PersonalRecordRepository,
    private val restTimerGateway: RestTimerGateway,
    private val time: TimeProvider,
    @Named("workoutWriteMutex") private val writeMutex: Mutex,
) {

    // ==================================================================
    // 读取
    // ==================================================================

    /**
     * 按 sessionId 观察单个训练。
     * 多个会话并行时，训练页必须只看自己的会话 —— 全局 observeActive()
     * 永远返回"最新的一条"，会导致 A 会话的页面渲染出 B 会话的数据。
     */
    fun observeWorkout(sessionId: Long): Flow<ActiveWorkout?> =
        workoutDao.observeSession(sessionId).flatMapLatest { session ->
            if (session == null) {
                flowOf(null)
            } else {
                combine(
                    workoutDao.observeExercises(sessionId),
                    workoutDao.observeState(sessionId),
                    // 第三个流只用于失效联动："加一组"只写 workout_set 表，
                    // 上面两个被观察的表都没变，不并入它 UI 就刷新不出新加的组
                    workoutDao.observeSetCount(sessionId),
                ) { exercises, state, _ -> exercises to state }
                    .flatMapLatest { (exercises, state) ->
                        // 休息是否结束取决于墙钟与 endsAtEpochMs 的比较，而不是数据库变更：
                        // 休息期间没有任何写入，没有这个节拍，"休息结束"提示条要等到
                        // 下一次数据库写入才会出现（用户感知为"倒计时结束后很久才提示"）
                        if (state?.restTimerEndsAtEpochMs != null || state?.restTimerPausedRemainingMs != null) {
                            combine(flowOf(exercises to state), restTick()) { pair, _ -> pair }
                        } else {
                            flowOf(exercises to state)
                        }
                    }
                    .map { (exercises, state) -> buildActiveWorkout(session, exercises, state) }
            }
        }

    /** 休息进行中的时钟节拍：每秒重估一次休息状态，让"休息结束"准时出现 */
    private fun restTick(intervalMs: Long = 1_000L): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(intervalMs)
        }
    }

    private suspend fun buildActiveWorkout(
        session: WorkoutSessionEntity,
        exercises: List<WorkoutExerciseEntity>,
        state: WorkoutSessionStateEntity?,
    ): ActiveWorkout {
        // 部位用于训练页"按部位分区"，自重标定用于"附加负重"输入提示：
        // 一次批量查询，避免逐条回查动作库
        val defs = exercises
            .mapNotNull { it.exerciseDefinitionId }
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.let { ids -> exerciseDao.getByIds(ids).associateBy { it.id } }
            .orEmpty()
        val muscles = defs.mapValues { (_, def) -> def.primaryMuscle.toEnum(MuscleGroup.OTHER) }

        val activeExercises = exercises.map { entity ->
            val type = entity.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS)
            val sets = workoutDao.getSets(entity.id)
            val definitionId = entity.exerciseDefinitionId

            // 「上次成绩」与「历史最佳」在整个训练过程中都要可读：
            // 之前只要有一组已记录就把 lastSets 清空，导致"继续训练"后回显与最佳记录消失，
            // 视觉上就像"跳过了某些组"。
            val lastSets = definitionId?.let { loadLastSessionRecords(it, type) }.orEmpty()
            val best = definitionId?.let {
                runCatching { workoutDao.bestSet(it) }.getOrNull()
            }

            ActiveExercise(
                id = entity.id,
                exercise = ExerciseSnapshot(
                    definitionId = definitionId,
                    name = entity.nameSnapshot,
                    type = type,
                    isUnilateral = false,
                    isBodyweight = definitionId?.let { defs[it]?.isBodyweight } ?: false,
                    selfWeightCoefficient = definitionId?.let { defs[it]?.selfWeightCoefficient } ?: 0.5,
                    primaryMuscle = definitionId?.let { muscles[it] },
                    metValue = definitionId?.let { defs[it]?.metValue },
                ),
                orderIndex = entity.orderIndex,
                supersetTag = entity.supersetTag,
                role = entity.roleSnapshot.toEnum(ExerciseRole.MAIN),
                restSeconds = entity.restSeconds,
                // null = 跟随全局；只有显式指定过才覆盖（存量训练数据全是 null）
                weightUnit = entity.weightUnit?.let { WeightUnit.fromKey(it) },
                notes = entity.notes,
                status = entity.status.toEnum(ExerciseStatus.PENDING),
                media = mediaRefOf(entity.mediaType, entity.mediaPath, entity.thumbnailPath),
                isAdhoc = entity.isAdhoc,
                sets = sets.map { it.toActiveSet() },
                lastSessionSets = lastSets,
                bestWeightKg = best?.weightKg,
                bestReps = best?.reps,
                bestDistanceMeters = best?.distanceMeters,
                bestDurationSeconds = best?.durationSeconds,
            )
        }

        return ActiveWorkout(
            sessionId = session.id,
            planId = session.planId,
            planName = session.planNameSnapshot,
            startedAt = session.startedAt,
            status = session.status.toEnum(SessionStatus.IN_PROGRESS),
            pausedTotalSeconds = session.pausedTotalSeconds,
            isPaused = session.activeSegmentStartedAt == null && session.completedAt == null,
            totalDurationSeconds = session.totalDurationSeconds,
            activeSegmentStartedAt = session.activeSegmentStartedAt,
            bodyWeightKg = session.bodyWeightKgSnapshot,
            exercises = activeExercises,
            currentExerciseIndex = state?.currentExerciseIndex ?: 0,
            currentSetIndex = state?.currentSetIndex ?: 0,
            rest = restoreRestState(state),
            estimatedCalories = session.estimatedCalories,
            caloriesAccruedAtSeconds = session.calorieElapsedBaseSeconds,
        )
    }

    // ==================================================================
    // 卡路里估算（kcal-develp.md 分组计算方案 A：逐组累加 + 实时跳字）
    // ==================================================================

    /**
     * 是否有氧动作（动作库里 primaryMuscle = CARDIO，含用户自建的）。
     *
     * 有氧的消耗口径与抗阻不同：只由 MET × 体重 × 记录时长决定
     * （[AdvancedCalorieEstimator.estimateDurationSet]），不承载重量、不参与容量。
     */
    private fun ExerciseDefinitionEntity?.isCardio(): Boolean =
        this?.primaryMuscle == MuscleGroup.CARDIO.name

    /** 有氧动作允许判定的 PR：最远距离 / 最长时长 / 最高平均速度（重量类口径一律排除） */
    private val CARDIO_PR_TYPES: Set<PrType> = setOf(
        PrType.MAX_DISTANCE,
        PrType.MAX_DURATION,
        PrType.MAX_SPEED,
    )

    /** 本次会话里属于有氧的动作 id（按动作库定义判定，用户自建的有氧也算） */
    private suspend fun cardioExerciseIds(sessionId: Long): Set<Long> {
        val exercises = workoutDao.getExercises(sessionId)
        val defIds = exercises.mapNotNull { it.exerciseDefinitionId }.distinct()
        if (defIds.isEmpty()) return emptySet()
        val cardioDefIds = exerciseDao.getByIds(defIds).filter { it.isCardio() }.map { it.id }.toSet()
        return exercises.filter { it.exerciseDefinitionId in cardioDefIds }.map { it.id }.toSet()
    }

    /**
     * 汇总会话内各动作的完成工作量（结束训练时算 EPOC 用）。
     * 结合动作字典的能耗标定（基础 MET / 自重系数 / 器械效率 / 复合度 /
     * 节奏 / 强度区）；动作定义缺失（已删除/自定义无标定）时逐字段回落保守默认值。
     *
     * 有氧动作整条排除：它既没有做功量，也不参与消耗估算。
     */
    private suspend fun buildCalorieWork(
        sessionId: Long,
        allSets: List<WorkoutSetEntity>,
    ): List<AdvancedCalorieEstimator.ExerciseWork> {
        val exercises = workoutDao.getExercises(sessionId)
        val defIds = exercises.mapNotNull { it.exerciseDefinitionId }.distinct()
        val defs = if (defIds.isEmpty()) {
            emptyMap()
        } else {
            exerciseDao.getByIds(defIds).associateBy { it.id }
        }
        return exercises.mapNotNull { ex ->
            val definition = defs[ex.exerciseDefinitionId]
            if (definition.isCardio()) return@mapNotNull null
            buildWorkForExercise(ex, definition, allSets)
        }
    }

    /** 单个动作的工作量（结束训练时汇总 EPOC 用） */
    private fun buildWorkForExercise(
        exercise: WorkoutExerciseEntity,
        definition: ExerciseDefinitionEntity?,
        allSets: List<WorkoutSetEntity>,
    ): AdvancedCalorieEstimator.ExerciseWork? {
        val completed = allSets.filter {
            it.workoutExerciseId == exercise.id && it.status == SetStatus.COMPLETED.name
        }
        if (completed.isEmpty()) return null
        val reps = completed.sumOf { (it.reps ?: 0) + (it.leftReps ?: 0) + (it.rightReps ?: 0) }
        return AdvancedCalorieEstimator.ExerciseWork.fromCalibration(
            metValue = definition?.metValue,
            isBodyweight = definition?.isBodyweight,
            selfWeightCoefficient = definition?.selfWeightCoefficient,
            equipmentEfficiency = definition?.equipmentEfficiency,
            isCompound = definition?.isCompound,
            // 单双侧：训练快照未存该标志，取动作库当前值
            isUnilateral = definition?.isUnilateral ?: false,
            tempoFactor = definition?.tempoFactor,
            intensityZone = definition?.intensityZone?.let { IntensityZone.fromNameOrNull(it) },
            averageRepDurationSeconds = definition?.averageRepDurationSeconds,
            completedSets = completed.size,
            totalReps = reps,
            externalWeightKg = completed.maxOfOrNull { it.weightKg ?: 0.0 } ?: 0.0,
        )
    }

    /**
     * 刚完成这一组的工作量（逐组累加的估算输入）。
     * 只包含本组的次数与配重——每组完成时只算这一组的消耗。
     */
    private fun buildWorkForSingleSet(
        exercise: WorkoutExerciseEntity,
        definition: ExerciseDefinitionEntity?,
        weightKg: Double?,
        reps: Int,
    ): AdvancedCalorieEstimator.ExerciseWork =
        AdvancedCalorieEstimator.ExerciseWork.fromCalibration(
            metValue = definition?.metValue,
            isBodyweight = definition?.isBodyweight,
            selfWeightCoefficient = definition?.selfWeightCoefficient,
            equipmentEfficiency = definition?.equipmentEfficiency,
            isCompound = definition?.isCompound,
            isUnilateral = definition?.isUnilateral ?: false,
            tempoFactor = definition?.tempoFactor,
            intensityZone = definition?.intensityZone?.let { IntensityZone.fromNameOrNull(it) },
            averageRepDurationSeconds = definition?.averageRepDurationSeconds,
            completedSets = 1,
            totalReps = reps,
            externalWeightKg = weightKg ?: 0.0,
        )

    /**
     * 估算用身体数据快照：体重优先取会话快照（训练后体重变化不影响本次估算），
     * 身高/体成分取最近一条身体记录，年龄取设置。
     */
    private suspend fun buildEstimatorProfile(
        session: WorkoutSessionEntity,
    ): AdvancedCalorieEstimator.EstimatorProfile {
        val latestBody = runCatching { bodyRepository.observeAll().first().firstOrNull() }.getOrNull()
        val userSettings = settings.current()
        return AdvancedCalorieEstimator.EstimatorProfile(
            weightKg = session.bodyWeightKgSnapshot ?: latestBody?.weightKg,
            heightCm = latestBody?.heightCm,
            age = userSettings.age,
            bodyFatPercent = latestBody?.bodyFatPercent,
            skeletalMuscleKg = latestBody?.muscleMassKg,
        )
    }

    private suspend fun loadLastSessionRecords(
        exerciseDefinitionId: Long,
        type: ExerciseType,
    ): List<SetRecord> = runCatching {
        workoutDao.previousSessionSets(exerciseDefinitionId).map { row ->
            SetRecord(
                exerciseType = type,
                setType = row.setType.toEnum(SetType.NORMAL),
                status = SetStatus.COMPLETED,
                weightKg = row.weightKg,
                reps = row.reps,
                durationSeconds = row.durationSeconds,
                distanceMeters = row.distanceMeters,
            )
        }
    }.getOrDefault(emptyList())

    private fun WorkoutSetEntity.toActiveSet(): ActiveSet = ActiveSet(
        id = id,
        setIndex = setIndex,
        setType = setType.toEnum(SetType.NORMAL),
        status = status.toEnum(SetStatus.PENDING),
        targetReps = targetReps,
        targetWeightKg = targetWeightKg,
        weightKg = weightKg,
        reps = reps,
        durationSeconds = durationSeconds,
        distanceMeters = distanceMeters,
        leftReps = leftReps,
        rightReps = rightReps,
        rpe = rpe,
        isPersonalRecord = isPersonalRecord,
        prType = prType?.let { raw -> PrType.entries.firstOrNull { it.name == raw } },
    )

    private fun PrSourceRow.toRecord(): SetRecord = SetRecord(
        exerciseType = exerciseType.toEnum(ExerciseType.WEIGHT_REPS),
        setType = setType.toEnum(SetType.NORMAL),
        status = status.toEnum(SetStatus.COMPLETED),
        weightKg = weightKg,
        reps = reps,
        durationSeconds = durationSeconds,
        distanceMeters = distanceMeters,
        leftReps = leftReps,
        rightReps = rightReps,
    )

    private fun WorkoutSetEntity.toRecord(type: ExerciseType): SetRecord = SetRecord(
        exerciseType = type,
        setType = setType.toEnum(SetType.NORMAL),
        status = status.toEnum(SetStatus.PENDING),
        weightKg = weightKg,
        reps = reps,
        durationSeconds = durationSeconds,
        distanceMeters = distanceMeters,
        leftReps = leftReps,
        rightReps = rightReps,
    )

    // ==================================================================
    // 开始训练
    // ==================================================================

    suspend fun startWorkout(
        planId: Long?,
        planNameFallback: String = "自由训练",
        mode: PrefillMode = PrefillMode.LAST_SESSION,
    ): Outcome<Long> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            val settingsSnapshot = settings.current()
            val bodyWeight = bodyRepository.latestWeightKg()

            restTimerGateway.cancel()

            database.withTransaction {
                // 允许同时存在多个未完成训练：不再静默放弃已有会话。
                // 旧逻辑开新训练时把旧会话直接打成"已放弃"，用户没练完的进度
                // 会从首页消失（用户以为恢复回收站记录把它弄丢了）。
                // 各会话在首页"继续训练"列表并存，互不影响。

                val plan = planId?.let { planDao.getPlan(it) }
                val sessionId = workoutDao.insertSession(
                    WorkoutSessionEntity(
                        planId = planId,
                        planNameSnapshot = plan?.name ?: planNameFallback,
                        status = SessionStatus.IN_PROGRESS.name,
                        startedAt = now,
                        bodyWeightKgSnapshot = bodyWeight,
                        activeSegmentStartedAt = now,
                        createdAt = now,
                        updatedAt = now,
                    )
                )

                if (planId != null) {
                    seedExercisesFromPlan(
                        sessionId = sessionId,
                        planId = planId,
                        mode = mode,
                        defaultGlobalRest = settingsSnapshot.defaultRestSeconds,
                        autoFill = settingsSnapshot.autoFillFromLastSession,
                    )
                }

                workoutDao.upsertState(
                    WorkoutSessionStateEntity(sessionId = sessionId, updatedAt = now)
                )
                sessionId
            }
        }
    }

    private suspend fun seedExercisesFromPlan(
        sessionId: Long,
        planId: Long,
        mode: PrefillMode,
        defaultGlobalRest: Int,
        autoFill: Boolean,
    ) {
        val planExercises = planDao.getPlanExercises(planId)
        if (planExercises.isEmpty()) return

        val planSets = planDao.getPlanSets(planExercises.map { it.id }).groupBy { it.planExerciseId }
        val listRest = planDao.getPlan(planId)?.defaultRestSeconds ?: defaultGlobalRest
        val unit = settings.current().weightUnit

        planExercises.forEach { pe ->
            val type = pe.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS)
            // 计划动作没单独设演示（mediaPath 为空）时，回退到动作定义自带的演示 ——
            // 否则用户在动作库里绑了演示图/视频，按计划开练却什么也看不到。
            val definition = pe.exerciseDefinitionId?.let { exerciseDao.getById(it) }
            val mediaPath = pe.mediaPath ?: definition?.mediaPath
            val mediaType = if (pe.mediaPath != null) {
                pe.mediaType ?: MediaType.NONE.name
            } else {
                definition?.mediaType ?: MediaType.NONE.name
            }
            val thumbnailPath = pe.thumbnailPath ?: definition?.thumbnailPath

            // 「记住的处方」优先：用户在训练中快速调整过、并勾了"以后也按这个"。
            // 只影响本次生成的 workout_* 行，plan_exercise / plan_set 一个字都不改 ——
            // 清掉预设就能回到计划原设定。
            val pref = pe.exerciseDefinitionId?.let { settings.getExerciseTrainingPref(it) }

            val exerciseId = workoutDao.insertExercise(
                WorkoutExerciseEntity(
                    sessionId = sessionId,
                    exerciseDefinitionId = pe.exerciseDefinitionId,
                    nameSnapshot = pe.nameSnapshot,
                    typeSnapshot = pe.typeSnapshot,
                    orderIndex = pe.orderIndex,
                    supersetTag = pe.supersetTag,
                    // 角色随计划快照进本次训练：训练页据此切"主攻 / 复习 / 顺带"分区
                    roleSnapshot = pe.role,
                    restSeconds = (pref?.restSeconds ?: pe.restSecondsOverride ?: listRest)
                        .coerceIn(0, 900),
                    notes = pe.notes,
                    status = ExerciseStatus.PENDING.name,
                    mediaType = mediaType,
                    mediaPath = mediaPath,
                    thumbnailPath = thumbnailPath,
                )
            )

            val prescription = planSets[pe.id].orEmpty().sortedBy { it.setIndex }
            val baseSets = if (pref != null) {
                // 预设的组数/次数直接替代计划处方；逐组处方里能对应上的
                // 仍保留 planSetId 与目标重量，供"目标 vs 实际"对比
                (0 until pref.targetSets.coerceIn(1, 30)).map { index ->
                    val ps = prescription.getOrNull(index)
                    WorkoutSetEntity(
                        workoutExerciseId = exerciseId,
                        setIndex = index,
                        setType = ps?.setType ?: SetType.NORMAL.name,
                        status = SetStatus.PENDING.name,
                        targetReps = pref.targetReps ?: ps?.targetReps ?: pe.targetReps,
                        targetWeightKg = ps?.targetWeight ?: pe.targetWeight,
                        planSetId = ps?.id,
                    )
                }
            } else if (prescription.isEmpty()) {
                (0 until pe.targetSets.coerceIn(0, 30)).map { index ->
                    WorkoutSetEntity(
                        workoutExerciseId = exerciseId,
                        setIndex = index,
                        setType = SetType.NORMAL.name,
                        status = SetStatus.PENDING.name,
                        targetReps = pe.targetReps,
                        targetWeightKg = pe.targetWeight,
                    )
                }
            } else {
                prescription.map { ps ->
                    WorkoutSetEntity(
                        workoutExerciseId = exerciseId,
                        setIndex = ps.setIndex,
                        setType = ps.setType,
                        status = SetStatus.PENDING.name,
                        targetReps = ps.targetReps,
                        targetWeightKg = ps.targetWeight,
                        planSetId = ps.id,
                    )
                }
            }

            // 预填值写入 target* 字段，实际成绩（weightKg/reps）保持为空 ——
            // 这样"计划目标"与"实际完成"在数据层是可区分的，汇总时才不会把预填当成完成。
            // 赋给局部变量：跨模块的 public 属性无法智能转换（smart cast）
            val prefillDefinitionId = pe.exerciseDefinitionId
            val prefill = if (mode == PrefillMode.LAST_SESSION && autoFill && prefillDefinitionId != null) {
                loadLastSessionRecords(prefillDefinitionId, type)
            } else {
                emptyList()
            }

            val finalSets = baseSets.mapIndexed { index, set ->
                // BLANK：只保留组数骨架，目标重量/次数留空，训练中现填。
                // 但用户"记住"的次数是明确设定，不能被 BLANK 抹掉
                if (mode == PrefillMode.BLANK) {
                    return@mapIndexed set.copy(
                        targetWeightKg = null,
                        targetReps = pref?.targetReps,
                    )
                }
                val source = prefill.getOrNull(index) ?: return@mapIndexed set
                set.copy(
                    targetWeightKg = source.weightKg ?: set.targetWeightKg,
                    // 记住的处方优先于"上次成绩预填"
                    targetReps = pref?.targetReps ?: source.reps?.toString() ?: set.targetReps,
                )
            }
            if (finalSets.isNotEmpty()) workoutDao.insertSets(finalSets)

            // 用于通知文案的单位
            @Suppress("UNUSED_EXPRESSION") unit
        }
    }

    // ==================================================================
    // 记录一组（核心路径）
    // ==================================================================

    suspend fun logSet(input: LogSetInput): Outcome<SetLogResult> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            val nowSettings = settings.current()
            // 以 DB 里这个动作的单位覆盖为准，UI 传来的 input.unit 只是兜底：
            // 用户刚把动作切到磅、界面还没刷新完就提交，也不会把 110 当成 110kg 存进去。
            val effectiveUnit = effectiveWeightUnit(input.workoutExerciseId, input.unit)
            val weightKg = input.weightInput?.let { UnitConversion.toKg(it, effectiveUnit) }

            var restSeconds = 0
            var restEndsAt = 0L
            var exerciseName = ""
            var nextSetHint = ""
            var prHits: List<PrHit> = emptyList()

            val setId = database.withTransaction {
                val exercise = workoutDao.getExercise(input.workoutExerciseId)
                    ?: error("训练动作不存在：${input.workoutExerciseId}")
                val type = exercise.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS)
                val session = workoutDao.getSession(exercise.sessionId)
                    ?: error("训练会话不存在")

                // 表单可能带着不属于本类型的字段：处方预填的目标值、切换类型前的旧值。
                // 距离 / 计时类动作不该存次数——它不参与任何统计，却会被卡路里估算
                // 当成「次数 × 单次标准时长」，10 分钟慢跑因此算出上千 kcal。
                val effectiveReps = input.reps?.takeIf { type.usesReps }
                val effectiveLeftReps = input.leftReps?.takeIf { type.usesReps }
                val effectiveRightReps = input.rightReps?.takeIf { type.usesReps }

                val existingSet = workoutDao.getSets(exercise.id)
                    .firstOrNull { it.setIndex == input.setIndex }

                // 有氧动作**无论被误标成什么类型都不承载重量**：类型标签是表单口径，
                // 肌群（CARDIO）才是统计口径。若两者不一致（自建动作选错类型、或历史
                // 遗留数据），「重量 × 时长」会被算成容量（600 秒 × 60kg = 600 kg）
                // 并弹出容量 PR，而卡路里又按肌群判定不估算 —— 用户看到的就是
                // "算了容量没算卡路里"的自相矛盾。这里按肌群兜底：有氧组的重量一律不落库，
                // 容量与重量类 PR 从数据源头归零，时长/距离/次数照常记录。
                val isCardioDefinition = exercise
                    .exerciseDefinitionId?.let { exerciseDao.getById(it) }.isCardio()
                val effectiveWeightKg = weightKg?.takeIf { !isCardioDefinition }

                val record = SetRecord(
                    exerciseType = type,
                    setType = input.setType,
                    status = SetStatus.COMPLETED,
                    weightKg = effectiveWeightKg,
                    reps = effectiveReps,
                    durationSeconds = input.durationSeconds,
                    distanceMeters = input.distanceMeters,
                    leftReps = effectiveLeftReps,
                    rightReps = effectiveRightReps,
                    rpe = input.rpe,
                )

                // PR 判定必须在写入前进行，否则会拿"自己"跟"自己"比较
                val hits = detectPrs(
                    exercise = exercise,
                    record = record,
                    session = session,
                    oneRmFormula = nowSettings.oneRmFormula,
                    type = type,
                    excludeSetIndex = input.setIndex,
                )

                val entity = (existingSet ?: WorkoutSetEntity(
                    workoutExerciseId = exercise.id,
                    setIndex = input.setIndex,
                )).copy(
                    setType = input.setType.name,
                    status = SetStatus.COMPLETED.name,
                    weightKg = effectiveWeightKg,
                    displayWeight = input.weightInput,
                    displayUnit = effectiveUnit.name,
                    reps = effectiveReps,
                    durationSeconds = input.durationSeconds,
                    distanceMeters = input.distanceMeters,
                    leftReps = effectiveLeftReps,
                    rightReps = effectiveRightReps,
                    rpe = input.rpe,
                    notes = input.notes,
                    completedAt = now,
                    // 只认"要提示"的命中：1RM 首次产生只是写基线，不该给这组打上
                    // 新纪录标记，否则用户会看到"15kg×12 次也拿了奖杯"
                    isPersonalRecord = hits.any { it.second.announce },
                    prType = hits.firstOrNull { it.second.announce }?.first?.name,
                )

                val rowId = if (existingSet != null) {
                    workoutDao.updateSet(entity)
                    existingSet.id
                } else {
                    workoutDao.insertSet(entity)
                }

                if (exercise.status != ExerciseStatus.IN_PROGRESS.name) {
                    workoutDao.setExerciseStatus(exercise.id, ExerciseStatus.IN_PROGRESS.name)
                }

                hits.forEach { (prType, hit, previous) ->
                    val definitionId = exercise.exerciseDefinitionId ?: return@forEach
                    // 即使是"只记录不提示"的项（1RM 基线）也要写库：
                    // 不写就没有基线，以后超过历史 1RM 也永远不会提示
                    writePersonalRecord(
                        definitionId = definitionId,
                        prType = prType,
                        value = hit.value,
                        reps = hit.reps,
                        weightKg = effectiveWeightKg,
                        sessionId = session.id,
                        setId = rowId,
                        now = now,
                    )
                    if (!hit.announce) return@forEach
                    prHits = prHits + PrHit(
                        exerciseName = exercise.nameSnapshot,
                        prType = prType,
                        value = hit.value,
                        reps = hit.reps,
                        previousValue = previous,
                        weightKg = effectiveWeightKg,
                    )
                }

                // 会话汇总
                val allSets = workoutDao.allSets(session.id)
                val typeByExercise = workoutDao.getExercises(session.id)
                    .associate { it.id to it.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS) }
                val volume = VolumeCalculator.totalVolume(
                    sets = allSets.map { it.toRecord(typeByExercise[it.workoutExerciseId] ?: type) },
                    bodyWeightKg = session.bodyWeightKgSnapshot,
                    includeWarmup = nowSettings.includeWarmupInVolume,
                )
                // 消耗采用分组累加（方案 A）：只在完成一组时计算该组消耗，
                // 而不是按整场重复计算——否则短时训练会被整场公式放大成荒谬数字。
                // 该组时长用"距上次落库的间隔"近似（即本组实际用时），限幅避免异常值。
                val activeSecondsNow = session.totalDurationSeconds + (session.activeSegmentStartedAt
                    ?.let { ((now - it) / 1000).toInt().coerceAtLeast(0) } ?: 0)
                val setDurationSeconds = ((now - session.updatedAt) / 1000).toInt().coerceIn(3, 600)
                val setReps = (effectiveReps ?: 0) + (effectiveLeftReps ?: 0) + (effectiveRightReps ?: 0)
                val definition = exercise.exerciseDefinitionId?.let { exerciseDao.getById(it) }
                val setResult = if (definition.isCardio()) {
                    // 有氧消耗只由「强度（MET）× 体重 × 记录时长」决定，与做了多少次无关
                    // —— 不能走抗阻那套「次数 × 单次标准时长」（跳绳 1000 次会被放大成小时级）。
                    // 时长用记录值；距离类没填时长时退回"距上次落库的间隔"。
                    AdvancedCalorieEstimator.estimateDurationSet(
                        metValue = definition?.metValue,
                        zone = definition?.intensityZone?.let { IntensityZone.fromNameOrNull(it) }
                            ?: IntensityZone.ENDURANCE,
                        profile = buildEstimatorProfile(session),
                        durationSeconds = input.durationSeconds ?: setDurationSeconds,
                    )
                } else if (type.usesDuration) {
                    // 计时类（平板支撑等）：只用记录下来的时长 × 动作自己的 MET。
                    // 不能走抗阻那套「次数 × 单次标准时长」，否则会按次数把时长放大成小时级。
                    AdvancedCalorieEstimator.estimateDurationSet(
                        metValue = definition?.metValue,
                        zone = definition?.intensityZone?.let { IntensityZone.fromNameOrNull(it) }
                            ?: IntensityZone.ENDURANCE,
                        profile = buildEstimatorProfile(session),
                        durationSeconds = input.durationSeconds ?: setDurationSeconds,
                    )
                } else {
                    buildWorkForSingleSet(
                        exercise = exercise,
                        definition = definition,
                        weightKg = weightKg,
                        reps = setReps,
                    )?.let { work ->
                        AdvancedCalorieEstimator.estimateSet(
                            work,
                            buildEstimatorProfile(session),
                            setDurationSeconds,
                        )
                    }
                }
                workoutDao.updateSession(
                    session.copy(
                        totalVolumeKg = volume,
                        totalSets = allSets.count { it.status == SetStatus.COMPLETED.name },
                        totalReps = allSets
                            .filter { it.status == SetStatus.COMPLETED.name }
                            .sumOf { (it.reps ?: 0) + (it.leftReps ?: 0) + (it.rightReps ?: 0) },
                        // 累加该组消耗；UI 实时跳字基于 calorieElapsedBaseSeconds 之后的时间
                        estimatedCalories = (session.estimatedCalories ?: 0.0) + (setResult?.calories ?: 0.0),
                        calorieEstimationLevel = (setResult?.level ?: EstimationLevel.L4_WEIGHT_ONLY).name,
                        calorieElapsedBaseSeconds = activeSecondsNow,
                        updatedAt = now,
                    )
                )

                // 推进光标
                val siblingSets = workoutDao.getSets(exercise.id)
                val nextPending = siblingSets.firstOrNull { it.status == SetStatus.PENDING.name }
                val exercises = workoutDao.getExercises(session.id)
                val currentIndex = exercises.indexOfFirst { it.id == exercise.id }.coerceAtLeast(0)
                val nextExerciseIndex = if (nextPending == null) {
                    exercises.drop(currentIndex + 1)
                        .firstOrNull {
                            it.status == ExerciseStatus.PENDING.name ||
                                it.status == ExerciseStatus.IN_PROGRESS.name
                        }
                        ?.let { exercises.indexOf(it) } ?: currentIndex
                } else {
                    currentIndex
                }

                // 热身组减半并向上取整：1 秒配置用整数除法会变成 0，
                // 于是"有时候完成一组没计时"（热身组恰好命中这个分支）
                restSeconds = if (input.setType == SetType.WARMUP) {
                    if (exercise.restSeconds > 0) (exercise.restSeconds + 1) / 2 else 0
                } else {
                    exercise.restSeconds
                }
                exerciseName = exercise.nameSnapshot
                nextSetHint = buildSetHint(nextPending, effectiveUnit)

                val shouldStartRest = restSeconds > 0 && nowSettings.autoStartRestTimer
                // 结束时刻必须以「真正落库那一刻」的时钟为基准。方法开头的 now 早于
                // DataStore 读取、PR 判定和多次 DAO 写入，最长可差数百毫秒；用它会让
                // 通知里的 Chronometer 比实际响铃早到，看起来就是"响得不及时"。
                // 这个绝对时刻之后会被写进 DB，并成为闹钟重排的唯一时间源。
                val restBase = time.nowEpochMs()
                restEndsAt = if (shouldStartRest) restBase + restSeconds * 1000L else 0L

                // 休息状态与"完成一组"写在**同一个事务**里。
                // 之前是先 upsert 一个全新的 state 行（所有 restTimer* 字段为 null），
                // 事务提交后再单独写一次 rest 状态：这中间任何一次读、以及并发的
                // cursor 写入都可能把计时抹掉，表现为"完成一组有时没有倒计时"。
                // 用 state.copy 保留其它字段，且 rest 字段一次成型，不留空窗。
                val currentState = workoutDao.getState(session.id)
                    ?: WorkoutSessionStateEntity(sessionId = session.id, updatedAt = now)
                workoutDao.upsertState(
                    currentState.copy(
                        // 跨动作推进时光标落到目标动作的第一个未完成组；
                        // 沿用刚记录那组的下标会让新动作高亮错误的一组
                        currentExerciseIndex = nextExerciseIndex,
                        currentSetIndex = nextPending?.setIndex ?: 0,
                        restTimerEndsAtEpochMs = restEndsAt.takeIf { it > 0 },
                        restTimerPlannedSeconds = restSeconds.takeIf { shouldStartRest },
                        restTimerPausedRemainingMs = null,
                        restExerciseName = exerciseName.takeIf { shouldStartRest },
                        restNextSetHint = nextSetHint.takeIf { shouldStartRest },
                        updatedAt = now,
                    )
                )
                rowId
            }

            // 事务外只做系统副作用（通知/闹钟），不应持有数据库事务
            if (restEndsAt > 0L) {
                restTimerGateway.start(
                    RestState.Running(
                        endsAtEpochMs = restEndsAt,
                        plannedSeconds = restSeconds,
                        exerciseName = exerciseName,
                        nextSetHint = nextSetHint,
                    )
                )
            } else {
                // 自动计时关闭 / 0 秒休息：显式撤掉上一轮的闹钟与常驻通知，
                // 否则旧的"组间休息"通知会一直挂在状态栏（甚至走到负数）
                restTimerGateway.cancel()
            }

            SetLogResult(setId = setId, prHits = prHits, restSeconds = restSeconds)
        }
    }

    private suspend fun writePersonalRecord(
        definitionId: Long,
        prType: PrType,
        value: Double,
        reps: Int?,
        weightKg: Double?,
        sessionId: Long,
        setId: Long,
        now: Long,
    ) {
        // 先查再写：本表主键是自增 id，@Upsert 无法命中 (exerciseDefinitionId, prType) 唯一索引
        val existing = prDao.getByType(definitionId, prType.name)
        val entity = PersonalRecordEntity(
            id = existing?.id ?: 0L,
            exerciseDefinitionId = definitionId,
            prType = prType.name,
            value = value,
            unit = unitFor(prType),
            reps = reps,
            weightKg = weightKg,
            achievedAt = now,
            sessionId = sessionId,
            setId = setId,
        )
        if (existing == null) prDao.insert(entity) else prDao.update(entity)
    }

    private fun unitFor(prType: PrType): String = when (prType) {
        PrType.MAX_REPS -> "reps"
        PrType.MAX_DISTANCE -> "m"
        PrType.MAX_DURATION -> "s"
        PrType.MAX_SPEED -> "m/s"
        else -> "kg"
    }

    private suspend fun detectPrs(
        exercise: WorkoutExerciseEntity,
        record: SetRecord,
        session: WorkoutSessionEntity,
        oneRmFormula: com.fitnesspro.core.model.OneRmFormula,
        type: ExerciseType,
        excludeSetIndex: Int?,
    ): List<Triple<PrType, PersonalRecordDetector.Result.Hit, Double?>> {
        val definitionId = exercise.exerciseDefinitionId ?: return emptyList()
        // 有氧动作只判有氧三项 PR：即使类型标签被误改成力量类（历史数据 / 自建失误），
        // 基线回放与本次判定里也不会出现重量/容量/1RM —— 与 logSet 的重量不落库守卫互为双保险
        val cardioOnly = exercise.exerciseDefinitionId?.let { exerciseDao.getById(it) }.isCardio()
        fun PersonalRecordDetector.Result.Hit.eligible() =
            !cardioOnly || prType in CARDIO_PR_TYPES
        // 基线以**历史完成组**为唯一真理源回放，不直接信 personal_record 表。
        //
        // 旧实现读 PR 表：导入历史、单条删纪录、旧版本遗留的缺行/错行都会让它失真。
        // 用户看到的就是「历史明明有 40kg×8，30kg×12 却弹新纪录」。
        val baseline = mutableMapOf<PrType, Double>()
        workoutDao.prSourceSets(definitionId).forEach { row ->
            prDetector.detect(
                set = row.toRecord(),
                bodyWeightKg = row.bodyWeightKg ?: session.bodyWeightKgSnapshot,
                existing = baseline,
                oneRmFormula = oneRmFormula,
            ).filterIsInstance<PersonalRecordDetector.Result.Hit>()
                .filter { it.eligible() }
                .forEach { hit ->
                    val current = baseline[hit.prType]
                    if (current == null || hit.value > current) {
                        baseline[hit.prType] = hit.value
                    }
                }
        }

        // **本次训练里已经完成的组同样必须进基线**。
        //
        // prSourceSets 只看已完成会话，所以正在进行的这场训练里前面几组不在基线里，
        // 结果一个新动作的每一组都被判成"历史首次"，三组全挂奖杯。
        // 排除正在写的这一组（改已完成的组时会和自己比）。
        workoutDao.getSets(exercise.id)
            .filter {
                it.status == SetStatus.COMPLETED.name &&
                    it.setType != SetType.WARMUP.name &&
                    it.setIndex != excludeSetIndex
            }
            .forEach { entity ->
                prDetector.detect(
                    set = entity.toRecord(type),
                    bodyWeightKg = session.bodyWeightKgSnapshot,
                    existing = baseline,
                    oneRmFormula = oneRmFormula,
                ).filterIsInstance<PersonalRecordDetector.Result.Hit>()
                    .filter { it.eligible() }
                    .forEach { hit ->
                        val current = baseline[hit.prType]
                        if (current == null || hit.value > current) {
                            baseline[hit.prType] = hit.value
                        }
                    }
            }

        return prDetector.detect(
            set = record,
            bodyWeightKg = session.bodyWeightKgSnapshot,
            existing = baseline,
            oneRmFormula = oneRmFormula,
        )
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
            .filter { it.eligible() }
            .map { Triple(it.prType, it, baseline[it.prType]) }
    }

    private fun buildSetHint(set: WorkoutSetEntity?, unit: WeightUnit): String {
        if (set == null) return ""
        // 通知文案必须带上单位且换算后保留两位小数：这个动作可能刚被切成磅，
        // 只写 "110.23 × 8" 用户分不清是 kg 还是 lb。
        val weight = set.targetWeightKg?.let { UnitConversion.formatWeightFromKg(it, unit) }
        val reps = set.targetReps
        return when {
            weight != null && reps != null -> "$weight × $reps"
            reps != null -> reps
            else -> ""
        }
    }

    // ==================================================================
    // 组 / 动作操作
    // ==================================================================

    suspend fun skipSet(workoutSetId: Long): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val set = workoutDao.getSet(workoutSetId) ?: error("组不存在")
            workoutDao.updateSet(set.copy(status = SetStatus.SKIPPED.name))
            advanceCursor(set.workoutExerciseId, set.setIndex)
        }
    }

    /**
     * 按正式组重量生成热身组，插在该动作的所有正式组之前。
     *
     * 热身是**同一动作较轻的组**，不是另一个动作：这样 PR、总量、历史纪录都按动作
     * 聚合时天然排除热身组（见 [SetRecord.isWorking] / `includeWarmupInVolume`），
     * 而且百分比能直接从这次的正式重量推导，不用用户另建一条动作再手动填重量。
     *
     * 已记录的组一律不动；只把待完成组往后挪，并同步光标，避免"热身后高亮错组"。
     *
     * @return 生成的热身组数量
     */
    suspend fun generateWarmupSetsForExercise(
        workoutExerciseId: Long,
        workingWeightKg: Double,
        template: List<Pair<Double, Int>> = TrainingAdvisor.DEFAULT_WARMUP_TEMPLATE,
    ): Outcome<Int> = runCatchingOutcomeSuspend {
        require(workingWeightKg > 20.0) { "正式组重量需大于 20 kg，才能按百分比生成热身组" }
        require(template.isNotEmpty() && template.size <= 6) { "热身组数量需在 1–6 之间" }
        writeMutex.withLock {
            val exercise = workoutDao.getExercise(workoutExerciseId)
                ?: error("训练动作不存在")
            val steps = TrainingAdvisor.generateWarmupSets(
                workingWeightKg = workingWeightKg,
                template = template,
            )
            require(steps.isNotEmpty()) { "这个重量还不需要单独热身" }
            val session = workoutDao.getSession(exercise.sessionId)
                ?: error("训练不存在")

            database.withTransaction {
                val sets = workoutDao.getSets(workoutExerciseId).sortedBy { it.setIndex }
                val loggedCount = sets.count { it.status != SetStatus.PENDING.name }
                // 唯一索引 (workoutExerciseId, setIndex)：从后往前挪才不会撞号
                sets.filter { it.status == SetStatus.PENDING.name }
                    .sortedByDescending { it.setIndex }
                    .forEach { workoutDao.updateSetIndex(it.id, it.setIndex + steps.size) }

                steps.forEachIndexed { offset, step ->
                    workoutDao.insertSet(
                        WorkoutSetEntity(
                            workoutExerciseId = workoutExerciseId,
                            setIndex = loggedCount + offset,
                            setType = SetType.WARMUP.name,
                            status = SetStatus.PENDING.name,
                            targetReps = step.reps.toString(),
                            targetWeightKg = step.weightKg,
                        )
                    )
                }

                // 光标原本指向的那组已经后移 n 位，跟着挪过去，否则会高亮到热身组上
                val exercisePos = workoutDao.getExercises(session.id)
                    .sortedBy { it.orderIndex }
                    .indexOfFirst { it.id == workoutExerciseId }
                workoutDao.getState(session.id)?.let { state ->
                    if (exercisePos >= 0 && state.currentExerciseIndex == exercisePos &&
                        state.currentSetIndex >= loggedCount
                    ) {
                        workoutDao.upsertState(
                            state.copy(
                                currentSetIndex = state.currentSetIndex + steps.size,
                                updatedAt = time.nowEpochMs(),
                            )
                        )
                    }
                }
            }
            steps.size
        }
    }

    suspend fun addSetToExercise(workoutExerciseId: Long): Outcome<Long> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val sets = workoutDao.getSets(workoutExerciseId)
            val last = sets.lastOrNull()
            workoutDao.insertSet(
                WorkoutSetEntity(
                    workoutExerciseId = workoutExerciseId,
                    setIndex = (sets.maxOfOrNull { it.setIndex } ?: -1) + 1,
                    setType = last?.setType ?: SetType.NORMAL.name,
                    status = SetStatus.PENDING.name,
                    targetReps = last?.targetReps,
                    targetWeightKg = last?.targetWeightKg,
                )
            )
        }
    }

    /**
     * 复制一组：把某一组**已经做出来的成绩**变成新一组的目标，追加到该动作末尾。
     *
     * 与 [addSetToExercise] 的区别很重要：
     *  - addSetToExercise 复制的是**计划处方**（targetWeight/targetReps）
     *  - 这里复制的是**用户刚才实际做出来的数值**
     *
     * "再做一组一样的"是训练中出现频率最高的操作，应该是一次点击而不是重新输入两个数字。
     * 只在末尾追加、不重排已有 setIndex：`(workoutExerciseId, setIndex)` 是唯一索引，
     * 中途插入要整段重排，收益为零而风险不小。
     *
     * 未记录的组不允许复制 —— 没有数值可复制，那是 [addSetToExercise] 的语义。
     */
    suspend fun duplicateSet(workoutSetId: Long): Outcome<Long> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val source = workoutDao.getSet(workoutSetId) ?: error("组不存在")
            // 跳过组没有数值可复制，未完成组同理 —— 只有记录下来的成绩才值得复制
            require(
                source.status == SetStatus.COMPLETED.name || source.status == SetStatus.FAILED.name,
            ) { "只有已完成或失败的组才有可复制的成绩" }
            val sets = workoutDao.getSets(source.workoutExerciseId)
            workoutDao.insertSet(
                WorkoutSetEntity(
                    workoutExerciseId = source.workoutExerciseId,
                    setIndex = (sets.maxOfOrNull { it.setIndex } ?: -1) + 1,
                    setType = source.setType,
                    status = SetStatus.PENDING.name,
                    // 实际值优先，回退到处方值
                    targetWeightKg = source.weightKg ?: source.targetWeightKg,
                    targetReps = source.reps?.toString() ?: source.targetReps,
                )
            )
        }
    }

    /**
     * 删除末组。
     *
     * 只允许删除**未完成**或**已跳过**的组：已记录的成绩不允许被一键抹掉（要改请去历史记录）。
     * 删除后立即把 setIndex 重排为连续编号 —— 否则会出现"只有 3 组却显示第 4 组"的空洞，
     * 也会让后续「加一组」的编号继续往上跳。
     */
    suspend fun deleteLastPendingSet(workoutExerciseId: Long): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                database.withTransaction {
                    val sets = workoutDao.getSets(workoutExerciseId)
                    require(sets.size > 1) { "至少保留一组" }
                    val target = sets.lastOrNull {
                        it.status == SetStatus.PENDING.name || it.status == SetStatus.SKIPPED.name
                    } ?: error("本动作的组已全部记录完成，无法删除；如记录有误请到历史记录中修改")

                    val affected = if (target.status == SetStatus.PENDING.name) {
                        workoutDao.deletePendingSet(target.id)
                    } else {
                        workoutDao.deleteSet(target.id)
                        1
                    }
                    // 0 行受影响说明该行已被并发删除：不要假装成功，否则 UI 会与库不一致
                    check(affected > 0) { "该组已不存在，请刷新后重试" }
                    resequenceSetIndexes(workoutExerciseId)
                }
            }
        }

    /** 把某动作的组序号重排为 0..n-1（只会在删除后调用，目标序号必然空出） */
    private suspend fun resequenceSetIndexes(workoutExerciseId: Long) {
        workoutDao.getSets(workoutExerciseId).forEachIndexed { index, set ->
            if (set.setIndex != index) workoutDao.updateSetIndex(set.id, index)
        }
    }

    /**
     * 撤销本动作最后一组已记录的成绩。
     *
     * 用于"按错了/重量填错了一个数量级"——它比删除末组更进一步：删的是已完成组。
     * 消耗按该组的标准节奏重新估算后从累计值里扣掉（实际计时已不可还原），
     * 同时把光标退回这一组并重算该动作的 PR。
     */
    suspend fun undoLastCompletedSet(workoutExerciseId: Long): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val now = time.nowEpochMs()
                val includeWarmup = settings.current().includeWarmupInVolume
                var definitionId: Long? = null
                database.withTransaction {
                    val exercise = workoutDao.getExercise(workoutExerciseId)
                        ?: error("训练动作不存在")
                    definitionId = exercise.exerciseDefinitionId
                    val session = workoutDao.getSession(exercise.sessionId)
                        ?: error("训练会话不存在")
                    val sets = workoutDao.getSets(workoutExerciseId)
                    val settled = sets.filter {
                        it.status == SetStatus.COMPLETED.name || it.status == SetStatus.FAILED.name
                    }
                    val target = settled.maxByOrNull { it.setIndex }
                        ?: error("这个动作还没有已记录的成绩")
                    // 只允许撤销最后一组：中间某组被撤销后，后面的组序号与统计都会失真
                    check(settled.none { it.setIndex > target.setIndex }) {
                        "只能撤销最后一组已记录的成绩"
                    }

                    // **只清成绩，不删组**。
                    //
                    // 用户点"撤销上一组"的意图是"这组的重量/次数记错了，我要重填"，
                    // 不是"这一组不存在"。以前直接 deleteSet 会把整行连 setIndex 一起删掉，
                    // 于是原来 1/2/3 组变成 2/3 组，序号从 2 开始、光标错位、组数也少一组。
                    // 现在把成绩字段清空并回到 PENDING，组序号 / 组类型 / 计划处方原样保留。
                    workoutDao.updateSet(
                        target.copy(
                            status = SetStatus.PENDING.name,
                            weightKg = null,
                            displayWeight = null,
                            displayUnit = null,
                            reps = null,
                            durationSeconds = null,
                            distanceMeters = null,
                            leftReps = null,
                            rightReps = null,
                            rpe = null,
                            restTakenSeconds = null,
                            isPersonalRecord = false,
                            prType = null,
                            completedAt = null,
                            notes = null,
                        )
                    )

                    val definition = exercise.exerciseDefinitionId?.let { exerciseDao.getById(it) }
                    val reps = (target.reps ?: 0) + (target.leftReps ?: 0) + (target.rightReps ?: 0)
                    // 必须与 logSet 同一套口径，否则撤销会减掉一个和当初加进去时不同的数字
                    val removedCalories = if (definition.isCardio()) {
                        AdvancedCalorieEstimator.estimateDurationSet(
                            metValue = definition?.metValue,
                            zone = definition?.intensityZone?.let { IntensityZone.fromNameOrNull(it) }
                                ?: IntensityZone.ENDURANCE,
                            profile = buildEstimatorProfile(session),
                            durationSeconds = target.durationSeconds ?: 0,
                        ).calories
                    } else if (
                        exercise.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS).usesDuration
                    ) {
                        AdvancedCalorieEstimator.estimateDurationSet(
                            metValue = definition?.metValue,
                            zone = definition?.intensityZone?.let { IntensityZone.fromNameOrNull(it) }
                                ?: IntensityZone.ENDURANCE,
                            profile = buildEstimatorProfile(session),
                            durationSeconds = target.durationSeconds ?: 0,
                        ).calories
                    } else {
                        buildWorkForSingleSet(
                            exercise = exercise,
                            definition = definition,
                            weightKg = target.weightKg,
                            reps = reps,
                        )?.let { work ->
                            AdvancedCalorieEstimator.estimateSet(
                                work = work,
                                profile = buildEstimatorProfile(session),
                                actualSetDurationSeconds = 0,
                            ).calories
                        } ?: 0.0
                    }

                    // 汇总按剩余组重算，避免"容量/次数只减了部分"的错位
                    val allSets = workoutDao.allSets(session.id)
                    val typeByExercise = workoutDao.getExercises(session.id)
                        .associate { it.id to it.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS) }
                    val volume = VolumeCalculator.totalVolume(
                        sets = allSets.map { it.toRecord(typeByExercise[it.workoutExerciseId] ?: ExerciseType.WEIGHT_REPS) },
                        bodyWeightKg = session.bodyWeightKgSnapshot,
                        includeWarmup = includeWarmup,
                    )
                    workoutDao.updateSession(
                        session.copy(
                            totalVolumeKg = volume,
                            totalSets = allSets.count { it.status == SetStatus.COMPLETED.name },
                            totalReps = allSets
                                .filter { it.status == SetStatus.COMPLETED.name }
                                .sumOf { (it.reps ?: 0) + (it.leftReps ?: 0) + (it.rightReps ?: 0) },
                            estimatedCalories = ((session.estimatedCalories ?: 0.0) - removedCalories)
                                .coerceAtLeast(0.0),
                            updatedAt = now,
                        )
                    )

                    val exercises = workoutDao.getExercises(session.id)
                    val index = exercises.indexOfFirst { it.id == workoutExerciseId }.coerceAtLeast(0)
                    updateCursor(session.id, index, target.setIndex, now)
                }
                restTimerGateway.cancel()
                definitionId?.let { personalRecordRepository.rebuildForExercise(it) }
            }
        }

    /** 调整某动作的组间休息时间并持久化：对后续每一组、以及下次继续训练都生效 */
    suspend fun setExerciseRest(workoutExerciseId: Long, seconds: Int): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val exercise = workoutDao.getExercise(workoutExerciseId) ?: error("训练动作不存在")
                val clamped = seconds.coerceIn(0, 900)
                workoutDao.updateExerciseRest(workoutExerciseId, clamped)
                alignRunningRestTimer(exercise, exercise.restSeconds, clamped)
            }
        }

    /**
     * 正在为该动作休息时同步拉伸当前倒计时，避免"改了设置但这次还是按旧的结束"。
     * [oldRestSeconds] 必须是**写库之前**的旧值，delta 才算得对。
     */
    private suspend fun alignRunningRestTimer(
        exercise: WorkoutExerciseEntity,
        oldRestSeconds: Int,
        newRestSeconds: Int,
    ) {
        val session = workoutDao.getSession(exercise.sessionId) ?: return
        val state = workoutDao.getState(session.id) ?: return
        val endsAt = state.restTimerEndsAtEpochMs ?: return
        if (state.restTimerPausedRemainingMs != null) return
        // 正在休息的是另一个动作时不能挪它的倒计时：否则编辑 A 的休息，
        // B 的闹铃会突然提前/延后，看起来就像"闹铃随机响"。
        val restingOn = state.restExerciseName.orEmpty()
        if (restingOn.isNotBlank() && restingOn != exercise.nameSnapshot) return
        val deltaMs = (newRestSeconds - oldRestSeconds) * 1000L
        if (deltaMs == 0L) return
        val newEndsAt = (endsAt + deltaMs).coerceAtLeast(time.nowEpochMs())
        workoutDao.upsertState(
            state.copy(
                restTimerEndsAtEpochMs = newEndsAt,
                restTimerPlannedSeconds = newRestSeconds.coerceAtLeast(1),
                updatedAt = time.nowEpochMs(),
            )
        )
        restTimerGateway.update(
            RestState.Running(
                endsAtEpochMs = newEndsAt,
                plannedSeconds = newRestSeconds,
                exerciseName = exercise.nameSnapshot,
                nextSetHint = "",
            )
        )
    }

    /**
     * 训练中「快速调整」某个动作的组数 / 目标次数 / 组间休息。
     *
     * [persist] = false（默认）：**只改本次训练** —— 调整 `workout_set` 的待完成组、
     * 目标次数和 `workout_exercise.restSeconds`，计划表、动作库、历史成绩一概不碰。
     * 适用于"今天状态好多做两组"这种临时起意。
     *
     * [persist] = true：额外写一条[动作级预设][ExerciseTrainingPref]，以后开训练时
     * 该动作按新处方生成。仍然是**不碰计划表**，清除预设即恢复原设定。
     *
     * 已记录的组绝不删除：目标组数会被抬到"至少等于已记录组数"，
     * 只增删末尾的待完成组，不重排任何已有 setIndex。
     */
    suspend fun applyQuickEdit(
        workoutExerciseId: Long,
        targetSets: Int,
        targetReps: String?,
        restSeconds: Int,
        persist: Boolean,
    ): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val exercise = workoutDao.getExercise(workoutExerciseId) ?: error("训练动作不存在")
            val oldRest = exercise.restSeconds
            val desiredSets = targetSets.coerceIn(
                ExerciseTrainingPref.MIN_SETS,
                ExerciseTrainingPref.MAX_SETS,
            )
            val desiredRest = restSeconds.coerceIn(
                ExerciseTrainingPref.MIN_REST,
                ExerciseTrainingPref.MAX_REST,
            )
            val desiredReps = targetReps?.trim()?.takeIf { it.isNotEmpty() }

            var effectiveSets = desiredSets
            database.withTransaction {
                val sets = workoutDao.getSets(workoutExerciseId).sortedBy { it.setIndex }
                val loggedCount = sets.count { it.status != SetStatus.PENDING.name }
                val pending = sets.filter { it.status == SetStatus.PENDING.name }
                // 已记录的组不能删：目标组数至少是已记录组数
                effectiveSets = desiredSets.coerceAtLeast(loggedCount)
                    .coerceAtMost(ExerciseTrainingPref.MAX_SETS)
                val keepPending = effectiveSets - loggedCount

                if (pending.size > keepPending) {
                    // 只从末尾删待完成组，序号骨架保持连续
                    pending.takeLast(pending.size - keepPending).forEach {
                        workoutDao.deletePendingSet(it.id)
                    }
                } else if (pending.size < keepPending) {
                    val template = pending.lastOrNull() ?: sets.lastOrNull()
                    var nextIndex = (sets.maxOfOrNull { it.setIndex } ?: -1) + 1
                    repeat(keepPending - pending.size) {
                        workoutDao.insertSet(
                            WorkoutSetEntity(
                                workoutExerciseId = workoutExerciseId,
                                setIndex = nextIndex++,
                                setType = template?.setType ?: SetType.NORMAL.name,
                                status = SetStatus.PENDING.name,
                                targetReps = desiredReps ?: template?.targetReps,
                                targetWeightKg = template?.targetWeightKg,
                            )
                        )
                    }
                }

                // 统一刷新待完成组的目标次数；留空表示"不改"，保留各自原有处方
                if (desiredReps != null) {
                    workoutDao.getSets(workoutExerciseId)
                        .filter { it.status == SetStatus.PENDING.name }
                        .forEach { workoutDao.updateSet(it.copy(targetReps = desiredReps)) }
                }

                workoutDao.updateExerciseRest(workoutExerciseId, desiredRest)
            }

            if (persist) {
                exercise.exerciseDefinitionId?.let { definitionId ->
                    settings.setExerciseTrainingPref(
                        definitionId,
                        ExerciseTrainingPref(effectiveSets, desiredReps, desiredRest),
                    )
                }
            }
            alignRunningRestTimer(exercise, oldRest, desiredRest)
        }
    }

    /**
     * 清除某动作「记住」的处方，下次开训练回到计划 / 动作库的原设定。
     *
     * 只删预设，**不改本次训练**（用户可能仍想按今天调整后的方案练完），
     * 也不会动计划、动作库或任何历史数据。
     */
    suspend fun clearQuickEditPref(workoutExerciseId: Long): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            val definitionId = workoutDao.getExercise(workoutExerciseId)?.exerciseDefinitionId
                ?: error("训练动作不存在")
            settings.setExerciseTrainingPref(definitionId, null)
        }

    /** 训练中给这个动作换 / 清演示资源；只写本次训练的动作行，动作库与历史不动 */
    suspend fun setExerciseMedia(workoutExerciseId: Long, media: MediaRef?): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val exercise = workoutDao.getExercise(workoutExerciseId)
                    ?: error("训练动作不存在")
                workoutDao.updateExercise(
                    exercise.copy(
                        mediaType = media?.mediaTypeName() ?: MediaType.NONE.name,
                        mediaPath = media?.path(),
                        thumbnailPath = media?.thumbnailName(),
                    )
                )
            }
        }

    private fun MediaRef.mediaTypeName(): String = when (this) {
        is MediaRef.Local -> type.name
        is MediaRef.Remote -> MediaType.VIDEO_LINK.name
    }

    private fun MediaRef.path(): String = when (this) {
        is MediaRef.Local -> fileName
        is MediaRef.Remote -> url
    }

    private fun MediaRef.thumbnailName(): String? = (this as? MediaRef.Local)?.thumbnailName

    /**
     * 切换本次训练里某个动作的重量单位。
     *
     * 只写一个展示口径的列，**绝不 UPDATE 任何历史成绩**：
     * `workout_set.weightKg` 永远是 kg 真值，`displayWeight/displayUnit` 是当时输入的快照。
     * 切换后 UI 用新单位把历史 kg 值换算出来（50kg → 110.23 lb），
     * 再切回来又是 50，来回切换不会累积误差。
     *
     * @param unit null = 回到跟随全局设置
     */
    suspend fun setExerciseWeightUnit(workoutExerciseId: Long, unit: WeightUnit?): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                workoutDao.updateExerciseWeightUnit(workoutExerciseId, unit?.name)
            }
        }

    /**
     * 某动作当前生效的重量单位（动作级覆盖 > 全局设置）。
     * 供落库换算与休息通知文案使用，保证「显示的是磅时，输入的 110 也按磅存」。
     */
    suspend fun effectiveWeightUnit(workoutExerciseId: Long, fallback: WeightUnit): WeightUnit =
        workoutDao.getExercise(workoutExerciseId)?.weightUnit
            ?.let { WeightUnit.fromKey(it) }
            ?: fallback

    /**
     * 训练中删除整个动作（连它的组一起删）。
     *
     * 用于"这段记录根本不属于这个动作/动作加错了"的场景。已记录的成绩随动作一起删除，
     * 因此 UI 必须先确认；删除后重排 orderIndex 与光标，避免出现序号空洞或光标越界。
     */
    suspend fun deleteExercise(workoutExerciseId: Long): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                var sessionId = 0L
                var definitionId: Long? = null
                database.withTransaction {
                    val exercise = workoutDao.getExercise(workoutExerciseId) ?: error("训练动作不存在")
                    sessionId = exercise.sessionId
                    definitionId = exercise.exerciseDefinitionId
                    workoutDao.deleteExercise(workoutExerciseId) // workout_set 外键 CASCADE
                    val remaining = workoutDao.getExercises(sessionId)
                    // 唯一索引 (sessionId, orderIndex)：两段式重排，先全部挪到负数区间
                    remaining.forEachIndexed { index, item ->
                        workoutDao.updateExerciseOrder(item.id, -(index + 1).toDouble())
                    }
                    remaining.forEachIndexed { index, item ->
                        workoutDao.updateExerciseOrder(item.id, index.toDouble())
                    }
                    val state = workoutDao.getState(sessionId)
                    if (state != null) {
                        workoutDao.upsertState(
                            state.copy(
                                currentExerciseIndex = state.currentExerciseIndex
                                    .coerceIn(0, (remaining.size - 1).coerceAtLeast(0)),
                                currentSetIndex = 0,
                                updatedAt = time.nowEpochMs(),
                            )
                        )
                    }
                }
                if (sessionId != 0L) clearRestState(sessionId)
                restTimerGateway.cancel()
                // 误记的动作整段删除后，它的"纪录"也必须跟着退回真实水平，
                // 否则侧平举 50kg 这种假纪录会永久留在纪录页
                definitionId?.let { personalRecordRepository.rebuildForExercise(it) }
            }
        }

    /** 训练中上移/下移动作：delta = -1 上移，+1 下移 */
    suspend fun moveExercise(workoutExerciseId: Long, delta: Int): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                database.withTransaction {
                    val exercise = workoutDao.getExercise(workoutExerciseId) ?: error("训练动作不存在")
                    val list = workoutDao.getExercises(exercise.sessionId).toMutableList()
                    val from = list.indexOfFirst { it.id == workoutExerciseId }
                    val to = (from + delta).coerceIn(0, list.lastIndex)
                    if (from < 0 || from == to) return@withTransaction
                    val moved = list.removeAt(from)
                    list.add(to, moved)
                    // 两段式：先写入负数区间，避免与现有 orderIndex 撞唯一索引
                    list.forEachIndexed { index, item ->
                        workoutDao.updateExerciseOrder(item.id, -(index + 1).toDouble())
                    }
                    list.forEachIndexed { index, item ->
                        workoutDao.updateExerciseOrder(item.id, index.toDouble())
                    }
                }
            }
        }

    suspend fun skipExercise(workoutExerciseId: Long): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            database.withTransaction {
                workoutDao.skipExercise(workoutExerciseId, now)
                workoutDao.skipPendingSets(workoutExerciseId)
            }
            workoutDao.getExercise(workoutExerciseId)?.sessionId?.let { clearRestState(it) }
            restTimerGateway.cancel()
        }
    }

    /**
     * 训练中替换动作。
     *
     * 两条规则：
     *  1. **已记录的成绩永远不动**。换动作是"我不想做这个了"，不是"把我刚才做的删掉"。
     *     数据被静默删除会直接摧毁用户对记录可信度的信任。
     *  2. **未完成的组按新动作的处方重建**。旧处方的"8-12 次 / 60kg"留在新动作上，
     *     会变成一个错误的目标提示，比没有提示更糟。
     *
     * 因此这里没有"是否保留已记录数据"的开关 —— 那个开关本身就是设计错误。
     */
    suspend fun replaceExercise(
        workoutExerciseId: Long,
        newDefinitionId: Long,
    ): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val target = exerciseDao.getById(newDefinitionId) ?: error("动作不存在")
            val now = time.nowEpochMs()
            database.withTransaction {
                val current = workoutDao.getExercise(workoutExerciseId) ?: error("训练动作不存在")
                val existing = workoutDao.getSets(workoutExerciseId)
                val loggedCount = existing.count { it.status != SetStatus.PENDING.name }

                existing.filter { it.status == SetStatus.PENDING.name }
                    .forEach { workoutDao.deletePendingSet(it.id) }

                // 已完成的组占据 setIndex [0, loggedCount)，未完成的从其后编号，避免唯一索引冲突
                val pref = settings.getExerciseTrainingPref(newDefinitionId)
                // 替换后的新动作同样带上"上次成绩"，与临时加动作一致
                val replacePrefill = if (settings.current().autoFillFromLastSession) {
                    loadLastSessionRecords(
                        newDefinitionId,
                        target.type.toEnum(ExerciseType.WEIGHT_REPS),
                    )
                } else {
                    emptyList()
                }
                val plannedSets = (pref?.targetSets ?: target.defaultSets).coerceIn(1, 30)
                val pendingCount = (plannedSets - loggedCount).coerceAtLeast(1)
                workoutDao.insertSets(
                    (0 until pendingCount).map { offset ->
                        val source = replacePrefill.getOrNull(offset)
                        WorkoutSetEntity(
                            workoutExerciseId = workoutExerciseId,
                            setIndex = loggedCount + offset,
                            setType = SetType.NORMAL.name,
                            status = SetStatus.PENDING.name,
                            targetReps = pref?.targetReps
                                ?: source?.reps?.toString()
                                ?: target.defaultReps,
                            targetWeightKg = source?.weightKg,
                        )
                    }
                )

                workoutDao.updateExercise(
                    current.copy(
                        exerciseDefinitionId = newDefinitionId,
                        nameSnapshot = target.name,
                        typeSnapshot = target.type,
                        status = ExerciseStatus.REPLACED.name,
                        restSeconds = (pref?.restSeconds ?: target.defaultRestSeconds)
                            .coerceIn(0, 900),
                        mediaType = target.mediaType,
                        mediaPath = target.mediaPath,
                        thumbnailPath = target.thumbnailPath,
                    )
                )
                exerciseDao.bumpUsage(newDefinitionId, now)
            }
        }
    }

    suspend fun addAdhocExercise(sessionId: Long, definitionId: Long): Outcome<Long> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val definition = exerciseDao.getById(definitionId) ?: error("动作不存在")
                val pref = settings.getExerciseTrainingPref(definitionId)
                // 临时加的动作同样要带出"上次做到多少"：用户说得对，
                // 以前只有按计划开练才预填，训练中临时加的动作只能落到动作库默认值
                // （比如上次 20 次、这次目标却是默认的 10）。尊重全局"自动带入"开关。
                val prefill = if (settings.current().autoFillFromLastSession) {
                    loadLastSessionRecords(definitionId, definition.type.toEnum(ExerciseType.WEIGHT_REPS))
                } else {
                    emptyList()
                }
                val now = time.nowEpochMs()
                database.withTransaction {
                    val exerciseId = workoutDao.insertExercise(
                        WorkoutExerciseEntity(
                            sessionId = sessionId,
                            exerciseDefinitionId = definitionId,
                            nameSnapshot = definition.name,
                            typeSnapshot = definition.type,
                            orderIndex = workoutDao.maxExerciseOrderIndex(sessionId) + 1.0,
                            restSeconds = (pref?.restSeconds ?: definition.defaultRestSeconds)
                                .coerceIn(0, 900),
                            status = ExerciseStatus.PENDING.name,
                            mediaType = definition.mediaType,
                            mediaPath = definition.mediaPath,
                            thumbnailPath = definition.thumbnailPath,
                            isAdhoc = true,
                        )
                    )
                    workoutDao.insertSets(
                        (0 until (pref?.targetSets ?: definition.defaultSets).coerceIn(1, 30))
                            .map { index ->
                                val source = prefill.getOrNull(index)
                                WorkoutSetEntity(
                                    workoutExerciseId = exerciseId,
                                    setIndex = index,
                                    setType = SetType.NORMAL.name,
                                    status = SetStatus.PENDING.name,
                                    targetReps = pref?.targetReps
                                        ?: source?.reps?.toString()
                                        ?: definition.defaultReps,
                                    targetWeightKg = source?.weightKg,
                                )
                            }
                    )
                    exerciseDao.bumpUsage(definitionId, now)
                    exerciseId
                }
            }
        }

    /**
     * 追加一组时该用的组序号（组从 0 开始）。
     *
     * 必须取"下一个"而不是写死 0：写 0 会命中 logSet 里的 existingSet 而**覆盖**
     * 已经填好的那一组，用户之前的成绩就没了。
     */
    suspend fun nextSetIndex(workoutExerciseId: Long): Int =
        workoutDao.getSets(workoutExerciseId)
            .maxOfOrNull { it.setIndex }
            ?.plus(1) ?: 0

    suspend fun updateExerciseNotes(workoutExerciseId: Long, notes: String?): Outcome<Unit> =
        runCatchingOutcomeSuspend { workoutDao.updateExerciseNotes(workoutExerciseId, notes) }

    /**
     * 移动"当前组"光标。
     *
     * 与其余写入一样必须持锁：这里是对 `WorkoutSessionStateEntity` 的读-改-写，
     * 与 `logSet` / `pause` 并发时会用**陈旧的休息计时字段**覆盖新值，
     * 结果是倒计时被复活或抹掉 —— 而它正是"断点恢复"的依据。
     */
    suspend fun moveCursor(sessionId: Long, exerciseIndex: Int, setIndex: Int): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val state = workoutDao.getState(sessionId)
                    ?: WorkoutSessionStateEntity(sessionId = sessionId, updatedAt = 0L)
                workoutDao.upsertState(
                    state.copy(
                        currentExerciseIndex = exerciseIndex.coerceAtLeast(0),
                        currentSetIndex = setIndex.coerceAtLeast(0),
                        updatedAt = time.nowEpochMs(),
                    )
                )
            }
        }

    private suspend fun advanceCursor(workoutExerciseId: Long, fallbackSetIndex: Int) {
        val exercise = workoutDao.getExercise(workoutExerciseId) ?: return
        val exercises = workoutDao.getExercises(exercise.sessionId)
        val currentIndex = exercises.indexOfFirst { it.id == workoutExerciseId }.coerceAtLeast(0)
        val siblingSets = workoutDao.getSets(workoutExerciseId)
        val nextPending = siblingSets.firstOrNull { it.status == SetStatus.PENDING.name }

        var targetExerciseIndex = currentIndex
        var targetSetIndex = nextPending?.setIndex ?: fallbackSetIndex
        if (nextPending == null) {
            // 跳过的是本动作最后一组：和 logSet 一样跨动作推进，
            // 否则光标钉在已做完的动作上，UI 只会把下一个动作展开、不会跳转。
            val nextExercise = exercises.drop(currentIndex + 1)
                .firstOrNull {
                    it.status == ExerciseStatus.PENDING.name ||
                        it.status == ExerciseStatus.IN_PROGRESS.name
                }
            if (nextExercise != null) {
                targetExerciseIndex = exercises.indexOf(nextExercise)
                targetSetIndex = workoutDao.getSets(nextExercise.id)
                    .firstOrNull { it.status == SetStatus.PENDING.name }?.setIndex ?: 0
            }
        }

        updateCursor(
            sessionId = exercise.sessionId,
            exerciseIndex = targetExerciseIndex,
            setIndex = targetSetIndex,
            now = time.nowEpochMs(),
        )
    }

    // ==================================================================
    // 暂停 / 恢复
    // ==================================================================

    /** 暂停指定会话：多会话并存时必须按 id 定位，禁止用"最新一条"代替 */
    suspend fun pause(sessionId: Long): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            val session = workoutDao.getSession(sessionId)
                ?.takeIf { it.status == SessionStatus.IN_PROGRESS.name }
                ?: error("会话不存在或已结束")
            val segmentStart = session.activeSegmentStartedAt ?: return@withLock

            workoutDao.updateTiming(
                sessionId = session.id,
                accumulated = session.totalDurationSeconds +
                    ((now - segmentStart) / 1000).coerceAtLeast(0).toInt(),
                segmentStart = null,
                pausedTotal = session.pausedTotalSeconds + 1,
                now = now,
            )
            workoutDao.setPaused(session.id, true, now)

            // 暂停时冻结休息剩余时间，避免"暂停了但休息还在走"
            val state = workoutDao.getState(session.id)
            val endsAt = state?.restTimerEndsAtEpochMs
            if (state != null && endsAt != null) {
                workoutDao.upsertState(
                    state.copy(
                        restTimerPausedRemainingMs = (endsAt - now).coerceAtLeast(0L),
                        restTimerEndsAtEpochMs = null,
                        isPaused = true,
                        updatedAt = now,
                    )
                )
                restTimerGateway.cancel()
            }
        }
    }

    suspend fun resume(sessionId: Long): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            val session = workoutDao.getSession(sessionId)
                ?.takeIf { it.status == SessionStatus.IN_PROGRESS.name }
                ?: error("会话不存在或已结束")
            if (session.activeSegmentStartedAt != null) return@withLock

            workoutDao.updateTiming(
                sessionId = session.id,
                accumulated = session.totalDurationSeconds,
                segmentStart = now,
                pausedTotal = session.pausedTotalSeconds,
                now = now,
            )
            workoutDao.setPaused(session.id, false, now)

            val state = workoutDao.getState(session.id)
            val frozen = state?.restTimerPausedRemainingMs
            if (state != null && frozen != null && frozen > 0) {
                val newEndsAt = now + frozen
                workoutDao.upsertState(
                    state.copy(
                        restTimerEndsAtEpochMs = newEndsAt,
                        restTimerPausedRemainingMs = null,
                        isPaused = false,
                        updatedAt = now,
                    )
                )
                restTimerGateway.start(
                    RestState.Running(
                        endsAtEpochMs = newEndsAt,
                        plannedSeconds = state.restTimerPlannedSeconds ?: secondsCeil(frozen),
                        exerciseName = state.restExerciseName.orEmpty(),
                        nextSetHint = state.restNextSetHint.orEmpty(),
                    )
                )
            }
        }
    }

    private fun accumulateDuration(session: WorkoutSessionEntity, now: Long): Int {
        val segmentStart = session.activeSegmentStartedAt ?: return session.totalDurationSeconds
        return session.totalDurationSeconds + ((now - segmentStart) / 1000).coerceAtLeast(0).toInt()
    }

    // ==================================================================
    // 休息计时
    // ==================================================================

    /** 延长休息。对同一行做读-改-写，必须持锁（见 [moveCursor] 的说明） */
    suspend fun extendRest(sessionId: Long, deltaSeconds: Int): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            val state = workoutDao.getState(sessionId) ?: return@withLock

            val frozen = state.restTimerPausedRemainingMs
            val endsAt = state.restTimerEndsAtEpochMs

            when {
                frozen != null -> {
                    val newFrozen = (frozen + deltaSeconds * 1000L).coerceAtLeast(0L)
                    // +30 秒是"总时长"增加 30 秒，不是把总时长改写成当前剩余时间；
                    // 否则进度条会在点 +30 的瞬间从 30% 跳回满格
                    val newTotal = ((state.restTimerPlannedSeconds ?: secondsCeil(frozen)) + deltaSeconds)
                        .coerceAtLeast(1)
                    workoutDao.upsertState(
                        state.copy(
                            restTimerPausedRemainingMs = newFrozen,
                            restTimerPlannedSeconds = newTotal,
                            updatedAt = now,
                        )
                    )
                    restTimerGateway.update(
                        RestState.Running(
                            endsAtEpochMs = now + newFrozen,
                            plannedSeconds = newTotal,
                            pausedRemainingMs = newFrozen,
                            exerciseName = state.restExerciseName.orEmpty(),
                            nextSetHint = state.restNextSetHint.orEmpty(),
                        )
                    )
                }
                endsAt != null -> {
                    val newEndsAt = (endsAt + deltaSeconds * 1000L).coerceAtLeast(now)
                    val newTotal = ((state.restTimerPlannedSeconds
                        ?: secondsCeil(endsAt - now)) + deltaSeconds).coerceAtLeast(1)
                    workoutDao.upsertState(
                        state.copy(
                            restTimerEndsAtEpochMs = newEndsAt,
                            restTimerPlannedSeconds = newTotal,
                            updatedAt = now,
                        )
                    )
                    restTimerGateway.update(
                        RestState.Running(
                            endsAtEpochMs = newEndsAt,
                            plannedSeconds = newTotal,
                            exerciseName = state.restExerciseName.orEmpty(),
                            nextSetHint = state.restNextSetHint.orEmpty(),
                        )
                    )
                }
            }
        }
    }

    /** 暂停/恢复休息。对同一行做读-改-写，必须持锁（见 [moveCursor] 的说明） */
    suspend fun toggleRestPause(sessionId: Long): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            val now = time.nowEpochMs()
            val state = workoutDao.getState(sessionId) ?: return@withLock

            val frozen = state.restTimerPausedRemainingMs
            if (frozen != null) {
                val newEndsAt = now + frozen
                workoutDao.upsertState(
                    state.copy(restTimerEndsAtEpochMs = newEndsAt, restTimerPausedRemainingMs = null, updatedAt = now)
                )
                restTimerGateway.start(
                    RestState.Running(
                        endsAtEpochMs = newEndsAt,
                        plannedSeconds = state.restTimerPlannedSeconds ?: secondsCeil(frozen),
                        exerciseName = state.restExerciseName.orEmpty(),
                        nextSetHint = state.restNextSetHint.orEmpty(),
                    )
                )
            } else {
                val endsAt = state.restTimerEndsAtEpochMs ?: return@withLock
                val remaining = (endsAt - now).coerceAtLeast(0L)
                workoutDao.upsertState(
                    state.copy(restTimerEndsAtEpochMs = null, restTimerPausedRemainingMs = remaining, updatedAt = now)
                )
                restTimerGateway.cancel()
            }
        }
    }

    suspend fun skipRest(sessionId: Long): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            clearRestState(sessionId)
            restTimerGateway.cancel()
        }
    }

    /**
     * 手动开始这一动作的组间休息。
     *
     * 自动计时关掉、或该动作休息秒数是 0（有氧种子默认是 0、用户也可能设成 0）时，
     * 用户仍应能主动启动提醒 —— 否则表现就是"这个动作没有闹铃"。
     * 0 秒时用全局默认休息时长：按了"休息"却什么都没发生是最糟的体验。
     *
     * @return 实际采用的休息秒数，供 UI 提示
     */
    suspend fun startManualRest(workoutExerciseId: Long): Outcome<Int> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val now = time.nowEpochMs()
                val exercise = workoutDao.getExercise(workoutExerciseId)
                    ?: error("训练动作不存在")
                val session = workoutDao.getSession(exercise.sessionId)
                    ?: error("训练不存在")
                val settingsSnapshot = settings.current()
                val unit = exercise.weightUnit?.toEnum(WeightUnit.KG)
                    ?: settingsSnapshot.weightUnit
                val nextSet = workoutDao.getSets(workoutExerciseId)
                    .firstOrNull {
                        it.status == SetStatus.PENDING.name &&
                            it.setType == SetType.NORMAL.name
                    }
                val seconds = exercise.restSeconds.takeIf { it > 0 }
                    ?: settingsSnapshot.defaultRestSeconds.coerceAtLeast(1)
                val endsAt = now + seconds * 1000L
                val hint = buildSetHint(nextSet, unit)

                // 没有 state 行也要建一行：自由训练/老会话可能还没有任何光标状态，
                // 这时手动点"开始休息"必须能正常工作，而不是静默丢掉计时。
                val state = workoutDao.getState(session.id)
                    ?: WorkoutSessionStateEntity(sessionId = session.id, updatedAt = now)
                workoutDao.upsertState(
                    state.copy(
                        restTimerEndsAtEpochMs = endsAt,
                        restTimerPlannedSeconds = seconds,
                        restTimerPausedRemainingMs = null,
                        restExerciseName = exercise.nameSnapshot,
                        restNextSetHint = hint,
                        updatedAt = now,
                    )
                )
                restTimerGateway.start(
                    RestState.Running(
                        endsAtEpochMs = endsAt,
                        plannedSeconds = seconds,
                        exerciseName = exercise.nameSnapshot,
                        nextSetHint = hint,
                    )
                )
                seconds
            }
        }

    private suspend fun clearRestState(sessionId: Long) {
        workoutDao.clearRestTimer(sessionId, time.nowEpochMs())
    }

    /** 毫秒向上取整到秒：老数据没有 restTimerPlannedSeconds 时用它兜底 */
    private fun secondsCeil(millis: Long): Int =
        ((millis.coerceAtLeast(0L) + 999L) / 1000L).toInt()

    /** 只改光标、保留 state 里的休息计时字段（新起一行会把正在跑的倒计时抹掉） */
    private suspend fun updateCursor(sessionId: Long, exerciseIndex: Int, setIndex: Int, now: Long) {
        val state = workoutDao.getState(sessionId)
            ?: WorkoutSessionStateEntity(sessionId = sessionId, updatedAt = now)
        workoutDao.upsertState(
            state.copy(
                currentExerciseIndex = exerciseIndex.coerceAtLeast(0),
                currentSetIndex = setIndex.coerceAtLeast(0),
                updatedAt = now,
            )
        )
    }

    /**
     * 恢复休息状态。
     *
     * 判定逻辑全部在 [RestTimerReconciler] 里（纯函数、可穷举测试），
     * 这里只负责把持久化字段喂给它 —— 时钟异常、暂停中返回、重启后剩余时间过期
     * 这些分支都有单测覆盖，见 `RestTimerReconcilerTest`。
     */
    /** 正在休息的会话 id（通知上的跳过/延长/暂停操作由此定位归属） */
    suspend fun activeRestSessionId(): Long? = workoutDao.getSessionIdWithActiveRest()

    /** 正在休息的会话的结束时间戳（闹钟到点时的幂等 token 比对用） */
    suspend fun activeRestEndsAt(): Long? {
        val sessionId = workoutDao.getSessionIdWithActiveRest() ?: return null
        return workoutDao.getState(sessionId)?.restTimerEndsAtEpochMs
    }

    /**
     * 当前活跃休息在 DB 里的**原始快照**。
     *
     * 这是重新注册闹钟时的唯一时间源：`endsAtEpochMs` 是「上一组完成时」写入的绝对时刻，
     * 不是 `now + plannedSeconds` 重算出来的。进程重启、精确闹钟权限变化、设置开关切换、
     * 厂商 ROM 丢闹钟之后，都必须从这里恢复，否则倒计时走完了闹钟却排在更晚的时间点。
     */
    suspend fun activeRestSnapshot(preferEndsAt: Long? = null): ActiveRestSnapshot? {
        // 到点广播带着当初冻结的 endsAt，用它精确反查会话；查不到（已被延长/覆盖）
        // 才退回"当前正在休息的会话"，由调用方按 DB 里的新终点决定重排还是响铃。
        val sessionId = preferEndsAt?.let { workoutDao.getSessionIdWithRestEndsAt(it) }
            ?: workoutDao.getSessionIdWithActiveRest()
            ?: return null
        val state = workoutDao.getState(sessionId) ?: return null
        return ActiveRestSnapshot(
            sessionId = sessionId,
            endsAtEpochMs = state.restTimerEndsAtEpochMs,
            plannedSeconds = state.restTimerPlannedSeconds,
            pausedRemainingMs = state.restTimerPausedRemainingMs,
            exerciseName = state.restExerciseName.orEmpty(),
            nextSetHint = state.restNextSetHint.orEmpty(),
        )
    }

    private fun restoreRestState(state: WorkoutSessionStateEntity?): RestState {
        if (state == null) return RestState.Idle
        return RestTimerReconciler.reconcile(
            nowEpochMs = time.nowEpochMs(),
            endsAtEpochMs = state.restTimerEndsAtEpochMs,
            pausedRemainingMs = state.restTimerPausedRemainingMs,
            // 分母必须是"本次休息的总时长"，不能用当前剩余时间重算：
            // 否则每秒都变成 remaining/remaining ≈ 1，进度条贴着满格抖动
            plannedTotalSeconds = state.restTimerPlannedSeconds,
            exerciseName = state.restExerciseName.orEmpty(),
            nextSetHint = state.restNextSetHint.orEmpty(),
        )
    }

    // ==================================================================
    // 结束训练
    // ==================================================================

    /**
     * 历史复盘：修改某组实际重量/次数（kg 已在 UI 层换算），并重算会话汇总。
     * displayWeight 是记录时的显示快照，保持原值（通知文案用，改写反而会伪造历史）。
     */
    suspend fun updateSetResult(
        sessionId: Long,
        setId: Long,
        weightKg: Double?,
        reps: Int?,
    ): Outcome<Unit> = runCatchingOutcomeSuspend {
        writeMutex.withLock {
            database.withTransaction {
                val set = workoutDao.getSet(setId) ?: error("组记录不存在")
                workoutDao.updateSet(
                    set.copy(
                        weightKg = weightKg ?: set.weightKg,
                        reps = reps ?: set.reps,
                    )
                )
                recalcSessionTotals(sessionId)
            }
        }
    }

    /** 历史复盘：删除某组，并重算会话汇总 */
    suspend fun deleteSetFromHistory(sessionId: Long, setId: Long): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                database.withTransaction {
                    workoutDao.deleteSet(setId)
                    recalcSessionTotals(sessionId)
                }
            }
        }

    /** 重算会话容量/组数/次数汇总（编辑、删除组之后必须调用，否则详情页与统计对不上） */
    private suspend fun recalcSessionTotals(sessionId: Long) {
        val session = workoutDao.getSession(sessionId) ?: return
        val nowSettings = settings.current()
        val exercises = workoutDao.getExercises(sessionId)
        val typeByExercise = exercises.associate {
            it.id to it.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS)
        }
        val allSets = workoutDao.allSets(sessionId)
        val volume = VolumeCalculator.totalVolume(
            sets = allSets.map {
                it.toRecord(typeByExercise[it.workoutExerciseId] ?: ExerciseType.WEIGHT_REPS)
            },
            bodyWeightKg = session.bodyWeightKgSnapshot,
            includeWarmup = nowSettings.includeWarmupInVolume,
        )
        workoutDao.updateSession(
            session.copy(
                totalVolumeKg = volume,
                totalSets = allSets.count { it.status == SetStatus.COMPLETED.name },
                totalReps = allSets
                    .filter { it.status == SetStatus.COMPLETED.name }
                    .sumOf { (it.reps ?: 0) + (it.leftReps ?: 0) + (it.rightReps ?: 0) },
                updatedAt = time.nowEpochMs(),
            )
        )
    }

    suspend fun finish(sessionId: Long, input: SummaryInput): Outcome<WorkoutSummary> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                val now = time.nowEpochMs()
                val nowSettings = settings.current()
                restTimerGateway.cancel()

                database.withTransaction {
                    val session = workoutDao.getSession(sessionId) ?: error("会话不存在")
                    val exercises = workoutDao.getExercises(sessionId)
                    val typeByExercise = exercises.associate {
                        it.id to it.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS)
                    }
                    val allSets = workoutDao.allSets(sessionId)
                    val completed = allSets.filter { it.status == SetStatus.COMPLETED.name }

                    val volume = VolumeCalculator.totalVolume(
                        sets = completed.map {
                            it.toRecord(typeByExercise[it.workoutExerciseId] ?: ExerciseType.WEIGHT_REPS)
                        },
                        bodyWeightKg = session.bodyWeightKgSnapshot,
                        includeWarmup = nowSettings.includeWarmupInVolume,
                    )
                    val reps = completed.sumOf { (it.reps ?: 0) + (it.leftReps ?: 0) + (it.rightReps ?: 0) }
                    val duration = accumulateDuration(session, now)
                    val status = if (input.completedFully) SessionStatus.COMPLETED else SessionStatus.ABANDONED
                    // 最终消耗 = 逐组累加值 + EPOC（训练结束后的恢复消耗，一次性追加）。
                    // 不再整场重算：累加值已经按组算准，整场回归公式在这里只会重复计入。
                    val work = buildCalorieWork(sessionId, allSets)
                    val weight = session.bodyWeightKgSnapshot
                        ?: buildEstimatorProfile(session).weightKg
                    val accrued = session.estimatedCalories ?: 0.0
                    // 有氧的消耗已在 logSet 按组累加进 accrued；整场口径里它的时长必须从
                    // "整场 MET"部分扣掉（整场 MET 是抗阻档位），再把有氧消耗单独加回来。
                    // 有氧组消耗按记录时长重算（与 logSet 同源公式），而非依赖 accrued 的混合口径。
                    val cardioIds = cardioExerciseIds(sessionId)
                    val cardioSeconds = completed
                        .filter { it.workoutExerciseId in cardioIds }
                        .sumOf { it.durationSeconds ?: 0 }
                    val cardioProfile = buildEstimatorProfile(session)
                    val cardioCalories = completed
                        .filter { it.workoutExerciseId in cardioIds }
                        .sumOf { set ->
                            val def = exercises
                                .firstOrNull { it.id == set.workoutExerciseId }
                                ?.exerciseDefinitionId?.let { exerciseDao.getById(it) }
                            AdvancedCalorieEstimator.estimateDurationSet(
                                metValue = def?.metValue,
                                zone = def?.intensityZone?.let { IntensityZone.fromNameOrNull(it) }
                                    ?: IntensityZone.ENDURANCE,
                                profile = cardioProfile,
                                durationSeconds = set.durationSeconds ?: 0,
                            ).calories
                        }
                    val hasResistance = completed.any { it.workoutExerciseId !in cardioIds }
                    val calories: Double? = when {
                        // 纯有氧：只有有氧消耗，没有抗阻整场/EPOC 部分
                        !hasResistance -> cardioCalories.takeIf { it > 0.0 }
                        nowSettings.calorieEstimationMode == CalorieEstimationMode.SESSION -> {
                            // 整场口径：抗阻部分时长（含组间休息）× 抗阻 MET，不再追加 EPOC
                            // —— 整场 MET 已经包含恢复期，再追加就是重复计入。
                            // 与实时跳字保持一致的兜底体重：缺身体数据时也按整场口径算，
                            // 不能悄悄回落到"做功累计"，否则总结页标注的整场口径与实际数字不符
                            // 整场全是计时类动作（平板支撑等）时改用动作自己的 MET。
                            val durationOnly = completed.all {
                                typeByExercise[it.workoutExerciseId]?.usesDuration == true
                            }
                            AdvancedCalorieEstimator
                                .estimateSessionTotal(
                                    work = work,
                                    weightKg = weight ?: AdvancedCalorieEstimator.DEFAULT_WEIGHT_KG,
                                    minutes = (duration - cardioSeconds).coerceAtLeast(0) / 60.0,
                                    metOverride = if (durationOnly) work.maxOfOrNull { it.metValue } else null,
                                )
                                .plus(cardioCalories)
                                .takeIf { it > 0.0 } ?: accrued
                        }
                        else -> {
                            // 做功口径：EPOC 以累计消耗为上限基准，长时间训练不再无脑追加到 150 kcal
                            // accrued 已含有氧组消耗；EPOC 的时长只按抗阻部分计
                            accrued + AdvancedCalorieEstimator.estimateEPOCFor(
                                work = work,
                                weightKg = weight ?: 0.0,
                                minutes = (duration - cardioSeconds).coerceAtLeast(0) / 60.0,
                                exerciseCalories = accrued,
                            )
                        }
                    }
                    val level = session.calorieEstimationLevel
                        ?.let { lvl -> EstimationLevel.entries.firstOrNull { it.name == lvl } }
                        ?: EstimationLevel.L4_WEIGHT_ONLY

                    workoutDao.finalizeSession(
                        sessionId = sessionId,
                        status = status.name,
                        completedAt = now,
                        duration = duration,
                        volume = volume,
                        sets = completed.size,
                        reps = reps,
                        calories = calories,
                        calorieLevel = level.name,
                        calorieMode = nowSettings.calorieEstimationMode.name,
                        now = now,
                    )

                    if (input.notes != null || input.perceivedEffort != null || input.mood != null) {
                        workoutDao.updateSessionSummaryInput(
                            id = sessionId,
                            notes = input.notes,
                            rpe = input.perceivedEffort,
                            mood = input.mood,
                            now = now,
                        )
                    }

                    session.planId?.let { planDao.touchLastPerformed(it, now, now) }
                    workoutDao.deleteState(sessionId)

                    // 会话已置为 COMPLETED，此刻才具备完整的 PR 来源组。
                    // 对账后再读 prDao：总结页的「个人纪录」与纪录页显示同一份真实值，
                    // 不会出现"刚才提示了新纪录，纪录页却还是旧数字"的错位。
                    if (status == SessionStatus.COMPLETED) {
                        exercises.mapNotNull { it.exerciseDefinitionId }
                            .distinct()
                            .forEach { id -> personalRecordRepository.rebuildForExercise(id) }
                    }

                    val prHits = prDao.getBySession(sessionId).mapNotNull { row ->
                        val prType = PrType.entries.firstOrNull { it.name == row.prType }
                            ?: return@mapNotNull null
                        val name = exercises.firstOrNull { it.exerciseDefinitionId == row.exerciseDefinitionId }
                            ?.nameSnapshot
                            ?: exerciseDao.getById(row.exerciseDefinitionId)?.name
                            ?: ""
                        PrHit(
                            exerciseName = name,
                            prType = prType,
                            value = row.value,
                            reps = row.reps,
                            weightKg = row.weightKg,
                        )
                    }

                    WorkoutSummary(
                        sessionId = sessionId,
                        planId = session.planId,
                        planName = session.planNameSnapshot,
                        status = status,
                        durationSeconds = duration,
                        pausedSeconds = session.pausedTotalSeconds,
                        totalVolumeKg = volume,
                        totalSets = completed.size,
                        totalReps = reps,
                        estimatedCalories = calories,
                        estimationLevel = level,
                        prs = prHits,
                        startedAt = session.startedAt,
                        completedAt = now,
                    )
                }
            }
        }

    /** 提前结束：本质上就是"标记为未完整完成"的 finish */
    suspend fun abandon(sessionId: Long): Outcome<Unit> =
        finish(sessionId, SummaryInput(completedFully = false)).let { outcome ->
            when (outcome) {
                is Outcome.Success -> Outcome.Success(Unit)
                is Outcome.Failure -> outcome
            }
        }

    /**
     * 丢弃进行中的会话（"不保存进度"）：移入回收站，可随时恢复继续练。
     *
     * 恢复后会话回到首页"进行中训练"列表（状态从未离开 IN_PROGRESS），
     * 不判 PR、不计统计。彻底删除由回收站的既有清理链路完成（30 天）。
     */
    suspend fun discard(sessionId: Long): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            writeMutex.withLock {
                restTimerGateway.cancel()
                database.withTransaction {
                    // 清掉会话内残留的休息计时状态，避免恢复后弹出过期的"休息结束"
                    workoutDao.clearRestTimer(sessionId, time.nowEpochMs())
                    workoutDao.discardSession(sessionId, time.nowEpochMs())
                }
            }
        }

    /**
     * 设置本次训练使用的体重（自重动作的有效负荷 = 体重 × 系数 + 附加负重）。
     *
     * 默认取最近一条身体记录的体重快照；没有记录（或体重刚变化）时，
     * 用户在训练中直接改，后续组数的消耗与总容量按新体重计算。
     * 已累计的消耗不回溯重算——那部分是按当时体重算的，回溯只会制造混乱。
     */
    suspend fun setSessionBodyWeight(sessionId: Long, weightKg: Double): Outcome<Unit> =
        runCatchingOutcomeSuspend {
            val normalized = weightKg.coerceIn(20.0, 300.0)
            writeMutex.withLock {
                database.withTransaction {
                    val session = workoutDao.getSession(sessionId) ?: error("会话不存在")
                    workoutDao.updateSession(
                        session.copy(
                            bodyWeightKgSnapshot = normalized,
                            updatedAt = time.nowEpochMs(),
                        )
                    )
                }
                // 本次体重同时写入身体记录：自重动作的容量/PR 都读这条长期数据，
                // 只改会话快照会导致「训练里改了体重，身体页却还是旧的」。
                // 与身体页一致按当天 upsert（同一天视为修正，不是新增一条）。
                bodyRepository.upsertByDay(
                    com.fitnesspro.core.model.BodyMeasurement(
                        id = 0L,
                        epochDay = time.todayEpochDay(),
                        recordedAt = time.nowEpochMs(),
                        weightKg = normalized,
                        source = com.fitnesspro.core.model.DataSource.MANUAL,
                    ),
                )
            }
        }

    /**
     * 查找可恢复的草稿：返回最近一条"未过期"的未完成训练，没有则 null。
     *
     * 每个会话只看自己那行 [WorkoutSessionStateEntity]（[WorkoutDao.getState]），
     * 不走全局 observeActive()，多会话并存时不会串数据。
     */
    suspend fun findResumableDraft(): WorkoutDraft? {
        val now = time.nowEpochMs()
        for (session in workoutDao.getActiveSessions()) {
            val state = workoutDao.getState(session.id)
            val draft = WorkoutDraft(
                sessionId = session.id,
                planName = session.planNameSnapshot,
                startedAt = session.startedAt,
                completedSets = workoutDao.countCompletedSets(session.id),
                isResting = state?.restTimerEndsAtEpochMs != null ||
                    state?.restTimerPausedRemainingMs != null,
                updatedAt = maxOf(state?.updatedAt ?: 0L, session.updatedAt),
            )
            if (DraftRecoveryPolicy.isResumable(draft, now)) return draft
        }
        return null
    }

    suspend fun getSummary(sessionId: Long): WorkoutSummary? = runCatching {
        val session = workoutDao.getSession(sessionId) ?: return@runCatching null
        val prHits = prDao.getBySession(sessionId).mapNotNull { row ->
            val prType = PrType.entries.firstOrNull { it.name == row.prType } ?: return@mapNotNull null
            PrHit(
                exerciseName = exerciseDao.getById(row.exerciseDefinitionId)?.name.orEmpty(),
                prType = prType,
                value = row.value,
                reps = row.reps,
            )
        }
        val summaryExercises = workoutDao.getExercises(sessionId)
            // 自由训练可以把同一动作加多次：汇总时按动作名合并为一行，
            // 否则分享卡会出现两行同名动作、组数被拆散显示"0 组 · 0 kg"
            .map { entity ->
                val sets = workoutDao.getSets(entity.id)
                    .filter {
                        it.status == SetStatus.COMPLETED.name &&
                            it.setType != SetType.WARMUP.name
                    }
                entity to sets
            }
            .groupBy({ it.first.nameSnapshot }) { it.second }
            .map { (name, setsGroups) ->
                val sets = setsGroups.flatten()
                val volume = sets.sumOf { set ->
                    val weight = set.weightKg ?: 0.0
                    val reps = set.reps ?: 0
                    // 自重动作按 0 重量计，容量口径与训练页一致（体重折算在统计页做）
                    weight * reps + (set.distanceMeters ?: 0.0)
                }
                // 「最好 X kg × Y 次」的 X 和 Y 必须来自同一组。
                // 以前分别取 MAX(weight) 和 MAX(reps)，60×8 与 70×3 会被拼成 70×8，
                // 一个本次训练根本没做过的组合。
                val bestSet = sets.maxWithOrNull(
                    compareBy<com.fitnesspro.core.database.entity.WorkoutSetEntity> {
                        it.weightKg ?: -1.0
                    }.thenBy { it.reps ?: 0 }
                )
                val bestWeight = bestSet?.weightKg
                val bestReps = bestSet?.reps
                val bestDistance = sets.mapNotNull { it.distanceMeters }.maxOrNull()
                SummaryExercise(
                    name = name,
                    completedSets = sets.size,
                    totalReps = sets.sumOf { it.reps ?: 0 },
                    volumeKg = volume,
                    bestWeightKg = bestWeight,
                    bestReps = bestReps,
                    distanceMeters = bestDistance,
                )
            }
        WorkoutSummary(
            sessionId = sessionId,
            planId = session.planId,
            planName = session.planNameSnapshot,
            status = session.status.toEnum(SessionStatus.COMPLETED),
            durationSeconds = session.totalDurationSeconds,
            pausedSeconds = session.pausedTotalSeconds,
            totalVolumeKg = session.totalVolumeKg,
            totalSets = session.totalSets,
            totalReps = session.totalReps,
            // 这两个字段此前漏映射：数据库里 finish() 已写入，但总结页读的是本方法，
            // 于是训练中显示 387 kcal、总结页却显示 0 kcal。
            estimatedCalories = session.estimatedCalories,
            estimationLevel = session.calorieEstimationLevel
                ?.let { lvl -> EstimationLevel.entries.firstOrNull { it.name == lvl } },
            calorieMode = CalorieEstimationMode.fromKey(session.calorieMode),
            prs = prHits,
            exercises = summaryExercises,
            startedAt = session.startedAt,
            completedAt = session.completedAt,
        )
    }.getOrNull()

    /**
     * 一次训练的完整明细，供历史记录的复盘页使用。
     *
     * 与 [getSummary] 的区别：这里保留**每一组**的目标与实际，
     * 让用户能看出"第 3 组本来要 8 次，我只做了 6 次"。
     * 这正是训练记录的价值所在 —— 只给一个总容量是没法复盘的。
     */
    suspend fun getSessionDetail(sessionId: Long): SessionDetail? = runCatching {
        val session = workoutDao.getSession(sessionId) ?: return@runCatching null
        val exercises = workoutDao.getExercises(sessionId)
        val setsByExercise = exercises.associate { it.id to workoutDao.getSets(it.id) }

        SessionDetail(
            sessionId = session.id,
            planName = session.planNameSnapshot,
            status = session.status.toEnum(SessionStatus.COMPLETED),
            startedAt = session.startedAt,
            completedAt = session.completedAt,
            durationSeconds = session.totalDurationSeconds,
            pausedSeconds = session.pausedTotalSeconds,
            totalVolumeKg = session.totalVolumeKg,
            totalSets = session.totalSets,
            totalReps = session.totalReps,
            notes = session.notes,
            perceivedEffort = session.perceivedEffort,
            exercises = exercises.map { entity ->
                SessionExerciseDetail(
                    id = entity.id,
                    name = entity.nameSnapshot,
                    type = entity.typeSnapshot.toEnum(ExerciseType.WEIGHT_REPS),
                    orderIndex = entity.orderIndex,
                    supersetTag = entity.supersetTag,
                    restSeconds = entity.restSeconds,
                    status = entity.status.toEnum(ExerciseStatus.PENDING),
                    notes = entity.notes,
                    sets = setsByExercise[entity.id].orEmpty().map { set ->
                        SessionSetDetail(
                            id = set.id,
                            setIndex = set.setIndex,
                            setType = set.setType.toEnum(SetType.NORMAL),
                            status = set.status.toEnum(SetStatus.PENDING),
                            weightKg = set.weightKg,
                            reps = set.reps,
                            durationSeconds = set.durationSeconds,
                            distanceMeters = set.distanceMeters,
                            leftReps = set.leftReps,
                            rightReps = set.rightReps,
                            rpe = set.rpe,
                            targetWeightKg = set.targetWeightKg,
                            targetReps = set.targetReps,
                            isPersonalRecord = set.isPersonalRecord,
                        )
                    },
                )
            },
        )
    }.getOrNull()

    /**
     * 设备重启后的清理：系统闹钟已被清除，休息早已过期，因此只清理状态，不做恢复。
     * 多会话并存：必须遍历全部进行中的会话，只看"最新一条"会漏掉其余会话的残留状态。
     */
    suspend fun clearStaleRestStateOnBoot(): Unit = runCatching {
        val now = time.nowEpochMs()
        workoutDao.getActiveSessions().forEach { session ->
            val state = workoutDao.getState(session.id) ?: return@forEach

            // 复用同一套判定：重启后闹钟已被系统清除，无法补一次"休息结束"提醒，
            // 因此只要不是"真的还在休息中"，就清掉状态，避免留下一个永远停在 0 的倒计时。
            val rest = RestTimerReconciler.reconcile(
                nowEpochMs = now,
                endsAtEpochMs = state.restTimerEndsAtEpochMs,
                pausedRemainingMs = state.restTimerPausedRemainingMs,
            )
            if (rest !is RestState.Running) {
                workoutDao.clearRestTimer(session.id, now)
            }
        }
        restTimerGateway.cancel()
    }.let { }
}
