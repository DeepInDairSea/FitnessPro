package com.fitnesspro.core.data.workout

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fitnesspro.core.database.FitnessDatabase
import com.fitnesspro.core.database.entity.ExerciseDefinitionEntity
import com.fitnesspro.core.database.entity.WorkoutExerciseEntity
import com.fitnesspro.core.database.entity.WorkoutSessionEntity
import com.fitnesspro.core.database.entity.WorkoutSetEntity
import com.fitnesspro.core.domain.calculator.PersonalRecordDetector
import com.fitnesspro.core.domain.repository.BodyRepository
import com.fitnesspro.core.domain.repository.PersonalRecordRepository
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.timer.RestTimerGateway
import com.fitnesspro.core.model.ExerciseTrainingPref
import com.fitnesspro.core.model.ExerciseType
import com.fitnesspro.core.model.RestState
import com.fitnesspro.core.model.SetStatus
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.UserSettings
import com.fitnesspro.core.model.result.Outcome
import com.fitnesspro.core.model.time.TimeProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 训练中两组高频操作的真实落库回归：
 *
 *  1. 「撤销上一组」以前直接 deleteSet，把组连 setIndex 一起删掉 ——
 *     用户记错第一组想重填，结果第一组消失、剩下的从第二组开始。
 *  2. 「快速调整」组数 / 次数 / 休息要只增删**待完成**组、绝不动已记录的组；
 *     勾选「记住」时也只写动作级预设，不能改计划表。
 *
 * 用内存 Room 跑真实 SQLite 是为了让 `(workoutExerciseId, setIndex)` 唯一索引、
 * 外键与事务都真的生效 —— 纯 mock 抓不到"序号错位"这类问题。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkoutSessionQuickEditTest {

    private lateinit var database: FitnessDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var restGateway: RestTimerGateway
    private lateinit var bodyRepository: BodyRepository
    private lateinit var manager: WorkoutSessionManager

    private val time = object : TimeProvider {
        override fun nowEpochMs(): Long = 1_700_000_000_000L
        override fun elapsedRealtimeMs(): Long = 1_700_000_000_000L
        override fun zoneId(): java.time.ZoneId = java.time.ZoneId.of("UTC")
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FitnessDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = mockk(relaxed = true)
        restGateway = mockk<RestTimerGateway>(relaxed = true)
        bodyRepository = mockk<BodyRepository>(relaxed = true)
        coEvery { settings.current() } returns UserSettings()
        coEvery { settings.getExerciseTrainingPref(any()) } returns null

        manager = WorkoutSessionManager(
            database = database,
            workoutDao = database.workoutDao(),
            planDao = database.planDao(),
            exerciseDao = database.exerciseDao(),
            prDao = database.personalRecordDao(),
            settings = settings,
            bodyRepository = bodyRepository,
            prDetector = PersonalRecordDetector(),
            personalRecordRepository = mockk<PersonalRecordRepository>(relaxed = true),
            restTimerGateway = restGateway,
            time = time,
            writeMutex = Mutex(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    /** 建一条"第 1 组已记录 10kg×10，第 2/3 组待完成"的训练 */
    private suspend fun seed(): Long {
        val dao = database.workoutDao()
        val sessionId = dao.insertSession(
            WorkoutSessionEntity(
                planNameSnapshot = "自由训练",
                startedAt = 1_700_000_000_000L,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_000_000L,
            )
        )
        val exerciseId = dao.insertExercise(
            WorkoutExerciseEntity(
                sessionId = sessionId,
                exerciseDefinitionId = null,
                nameSnapshot = "哑铃卧推",
                typeSnapshot = ExerciseType.WEIGHT_REPS.name,
                orderIndex = 0.0,
                restSeconds = 90,
            )
        )
        dao.insertSets(
            listOf(
                WorkoutSetEntity(
                    workoutExerciseId = exerciseId,
                    setIndex = 0,
                    status = SetStatus.COMPLETED.name,
                    weightKg = 10.0,
                    reps = 10,
                    targetReps = "8-12",
                    completedAt = 1_700_000_000_000L,
                ),
                WorkoutSetEntity(
                    workoutExerciseId = exerciseId,
                    setIndex = 1,
                    status = SetStatus.PENDING.name,
                    targetReps = "8-12",
                ),
                WorkoutSetEntity(
                    workoutExerciseId = exerciseId,
                    setIndex = 2,
                    status = SetStatus.PENDING.name,
                    targetReps = "8-12",
                ),
            )
        )
        return exerciseId
    }

    private suspend fun insertDefinition(name: String): Long = database.exerciseDao().insert(
        ExerciseDefinitionEntity(
            name = name,
            type = ExerciseType.WEIGHT_REPS.name,
            primaryMuscle = "CHEST",
            equipment = "DUMBBELL",
            defaultSets = 3,
            defaultReps = "10",
            defaultRestSeconds = 90,
            createdAt = 1L,
            updatedAt = 1L,
        )
    )

    private suspend fun bindDefinition(exerciseId: Long, definitionId: Long) {
        database.workoutDao().updateExercise(
            database.workoutDao().getExercise(exerciseId)!!.copy(
                exerciseDefinitionId = definitionId,
            )
        )
    }

    @Test
    fun `撤销上一组只清成绩_组序号与待完成状态保留`() = runTest {
        val exerciseId = seed()

        val result = manager.undoLastCompletedSet(exerciseId)
        assertTrue("撤销应成功：$result", result is Outcome.Success)

        val sets = database.workoutDao().getSets(exerciseId).sortedBy { it.setIndex }
        assertEquals("组不能少", 3, sets.size)
        assertEquals("序号不能错位", listOf(0, 1, 2), sets.map { it.setIndex })
        assertEquals(SetStatus.PENDING.name, sets[0].status)
        assertNull(sets[0].weightKg)
        assertNull(sets[0].reps)
        assertNull(sets[0].completedAt)
        assertEquals("计划处方的目标次数要保留", "8-12", sets[0].targetReps)
    }

    @Test
    fun `快速调整减少组数时_已记录的组不会被删`() = runTest {
        val exerciseId = seed()

        val result = manager.applyQuickEdit(exerciseId, 2, "12", 60, persist = false)
        assertTrue("快速调整应成功：$result", result is Outcome.Success)

        val sets = database.workoutDao().getSets(exerciseId).sortedBy { it.setIndex }
        assertEquals(2, sets.size)
        assertEquals(listOf(0, 1), sets.map { it.setIndex })
        assertEquals("已记录的组必须原样保留", SetStatus.COMPLETED.name, sets[0].status)
        assertEquals(10.0, sets[0].weightKg!!, 0.001)
        assertEquals("已记录组的处方不该被改", "8-12", sets[0].targetReps)
        assertEquals("待完成组按新次数", "12", sets[1].targetReps)
        assertEquals(60, database.workoutDao().getExercise(exerciseId)!!.restSeconds)
        coVerify(exactly = 0) { settings.setExerciseTrainingPref(any(), any()) }
    }

    @Test
    fun `快速调整增加组数时_只在末尾追加且不动已有序号`() = runTest {
        val exerciseId = seed()

        val result = manager.applyQuickEdit(exerciseId, 5, null, 90, persist = false)
        assertTrue(result is Outcome.Success)

        val sets = database.workoutDao().getSets(exerciseId).sortedBy { it.setIndex }
        assertEquals(5, sets.size)
        assertEquals(listOf(0, 1, 2, 3, 4), sets.map { it.setIndex })
        assertEquals("次数留空表示不改原处方", "8-12", sets[3].targetReps)
    }

    @Test
    fun `目标组数小于已记录组数时_自动抬到已记录组数`() = runTest {
        val exerciseId = seed()

        val result = manager.applyQuickEdit(exerciseId, 1, null, 90, persist = false)
        assertTrue(result is Outcome.Success)

        val sets = database.workoutDao().getSets(exerciseId).sortedBy { it.setIndex }
        assertEquals("已完成的那一组无论如何都得留着", 1, sets.size)
        assertEquals(SetStatus.COMPLETED.name, sets[0].status)
    }

    @Test
    fun `勾选记住时只写动作级预设_不触碰计划表`() = runTest {
        val definitionId = insertDefinition("哑铃卧推")
        val exerciseId = seed()
        bindDefinition(exerciseId, definitionId)

        val result = manager.applyQuickEdit(exerciseId, 5, "8-12", 75, persist = true)
        assertTrue(result is Outcome.Success)

        coVerify(exactly = 1) {
            settings.setExerciseTrainingPref(definitionId, ExerciseTrainingPref(5, "8-12", 75))
        }
        assertEquals("计划表一行都不能改", 0, database.planDao().getPlanExercises(999L).size)
    }

    @Test
    fun `临时加动作时按记住的预设生成组数次数与休息`() = runTest {
        val definitionId = insertDefinition("杠铃深蹲")
        val sessionId = database.workoutDao().insertSession(
            WorkoutSessionEntity(
                planNameSnapshot = "自由训练",
                startedAt = 1L,
                createdAt = 1L,
                updatedAt = 1L,
            )
        )
        coEvery { settings.getExerciseTrainingPref(definitionId) } returns
            ExerciseTrainingPref(5, "8-12", 60)

        val outcome = manager.addAdhocExercise(sessionId, definitionId)
        assertTrue(outcome is Outcome.Success)
        val exerciseId = (outcome as Outcome.Success).data

        val sets = database.workoutDao().getSets(exerciseId)
        assertEquals(5, sets.size)
        assertTrue(sets.all { it.targetReps == "8-12" })
        assertEquals(60, database.workoutDao().getExercise(exerciseId)!!.restSeconds)
    }

    @Test
    fun `热身组插在正式组之前_已记录组与序号都不乱`() = runTest {
        val exerciseId = seed()

        val result = manager.generateWarmupSetsForExercise(exerciseId, 100.0)
        assertTrue(result is Outcome.Success)
        assertEquals(3, (result as Outcome.Success).data)

        val sets = database.workoutDao().getSets(exerciseId).sortedBy { it.setIndex }
        assertEquals(6, sets.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), sets.map { it.setIndex })
        // 已记录的组永远不动（仍在 index 0）；热身插在它之后、未练的正式组之前
        assertEquals("已记录的组位置不动", SetStatus.COMPLETED.name, sets[0].status)
        assertTrue(
            "热身组必须在待完成正式组之前",
            sets.drop(1).take(3).all { it.setType == SetType.WARMUP.name },
        )
        assertTrue("待完成组保持原类型", sets.takeLast(2).all { it.setType == SetType.NORMAL.name })
        assertEquals(40.0, sets[1].targetWeightKg!!, 0.01)
        assertEquals("8", sets[1].targetReps)
        assertEquals(80.0, sets[3].targetWeightKg!!, 0.01)
        assertEquals("3", sets[3].targetReps)
    }

    @Test
    fun `自定义热身模板按用户给的组数百分比与次数生成`() = runTest {
        val exerciseId = seed()

        val result = manager.generateWarmupSetsForExercise(
            exerciseId,
            100.0,
            template = listOf(0.50 to 6, 0.75 to 4),
        )
        assertTrue(result is Outcome.Success)
        assertEquals(2, (result as Outcome.Success).data)

        val sets = database.workoutDao().getSets(exerciseId).sortedBy { it.setIndex }
        assertEquals(2, sets.count { it.setType == SetType.WARMUP.name })
        assertEquals(50.0, sets[1].targetWeightKg!!, 0.01)
        assertEquals("6", sets[1].targetReps)
        assertEquals(75.0, sets[2].targetWeightKg!!, 0.01)
        assertEquals("4", sets[2].targetReps)
    }

    @Test
    fun `手动开始休息_零秒动作回落到全局默认并启动网关`() = runTest {
        val exerciseId = seed()
        val dao = database.workoutDao()
        dao.updateExercise(dao.getExercise(exerciseId)!!.copy(restSeconds = 0))

        val result = manager.startManualRest(exerciseId)
        assertTrue(result is Outcome.Success)
        assertEquals("0 秒不该什么都不发生，回落到全局 90 秒", 90, (result as Outcome.Success).data)

        coVerify(exactly = 1) {
            restGateway.start(match<RestState.Running> { it.plannedSeconds == 90 })
        }
        val sessionId = dao.getExercise(exerciseId)!!.sessionId
        val state = dao.getState(sessionId)!!
        assertEquals(90, state.restTimerPlannedSeconds)
        assertTrue(state.restTimerEndsAtEpochMs!! > 1_700_000_000_000L)
    }

    @Test
    fun `最好成绩的重量与次数必须来自同一组`() = runTest {
        val dao = database.workoutDao()
        val definitionId = insertDefinition("平板杠铃卧推")
        val sessionId = dao.insertSession(
            WorkoutSessionEntity(
                planNameSnapshot = "自由训练",
                status = "COMPLETED",
                startedAt = 1_700_000_000_000L,
                completedAt = 1_700_000_100_000L,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_100_000L,
            )
        )
        val exerciseId = dao.insertExercise(
            WorkoutExerciseEntity(
                sessionId = sessionId,
                exerciseDefinitionId = definitionId,
                nameSnapshot = "平板杠铃卧推",
                typeSnapshot = ExerciseType.WEIGHT_REPS.name,
                orderIndex = 0.0,
                restSeconds = 90,
            )
        )
        dao.insertSets(
            listOf(
                WorkoutSetEntity(
                    workoutExerciseId = exerciseId,
                    setIndex = 0,
                    status = SetStatus.COMPLETED.name,
                    weightKg = 60.0,
                    reps = 8,
                ),
                WorkoutSetEntity(
                    workoutExerciseId = exerciseId,
                    setIndex = 1,
                    status = SetStatus.COMPLETED.name,
                    weightKg = 70.0,
                    reps = 3,
                ),
            )
        )

        val best = dao.observeExerciseBestRecords().first()
            .first { it.exerciseDefinitionId == definitionId }
        assertEquals(70.0, best.bestWeightKg!!, 0.01)
        assertEquals(
            "不能把 60×8 的次数拼到 70kg 上",
            3,
            best.bestReps,
        )
    }

    @Test
    fun `训练中改体重_同时写入当天身体记录`() = runTest {
        val exerciseId = seed()
        val sessionId = database.workoutDao().getExercise(exerciseId)!!.sessionId

        val result = manager.setSessionBodyWeight(sessionId, 72.4)
        assertTrue(result is Outcome.Success)

        assertEquals(72.4, database.workoutDao().getSession(sessionId)!!.bodyWeightKgSnapshot!!, 0.01)
        coVerify(exactly = 1) {
            bodyRepository.upsertByDay(match { it.weightKg == 72.4 })
        }
    }

    @Test
    fun `清除预设只删设定_不改本次训练的组`() = runTest {
        val definitionId = insertDefinition("哑铃卧推")
        val exerciseId = seed()
        bindDefinition(exerciseId, definitionId)

        val result = manager.clearQuickEditPref(exerciseId)
        assertTrue(result is Outcome.Success)

        coVerify(exactly = 1) { settings.setExerciseTrainingPref(definitionId, null) }
        assertEquals("本次训练的组不受影响", 3, database.workoutDao().getSets(exerciseId).size)
    }
}
