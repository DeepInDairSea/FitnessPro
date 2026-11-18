package com.fitnesspro.core.data.seed

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fitnesspro.core.database.FitnessDatabase
import com.fitnesspro.core.database.entity.AppFlagEntity
import com.fitnesspro.core.database.entity.WorkoutSessionEntity
import com.fitnesspro.core.database.seed.ExerciseSeedImporter
import com.fitnesspro.core.database.seed.ProgramPlanSeedImporter
import com.fitnesspro.core.data.repository.PlanRepositoryImpl
import com.fitnesspro.core.model.ExerciseRole
import com.fitnesspro.core.model.time.TimeProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/**
 * 预置计划导入的真实落库验证。
 *
 * 这里刻意使用**真实的动作库种子文件**（assets/exercise_seed.json）：
 * 预置计划按动作名反查 id，只要名字与动作库差一个字，那个动作就会被静默跳过。
 * 用真实种子跑一遍，等于把"计划里的动作名在当前动作库里都存在"这条约束也一起锁住。
 *
 * 另外两条必须成立的约束：
 *  - 幂等：重复启动不会生成第二份；
 *  - 不碰旧数据：用户已有计划和动作原封不动。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProgramPlanSeedTest {

    private lateinit var database: FitnessDatabase
    private lateinit var planRepository: PlanRepositoryImpl
    private val time = FakeTimeProvider()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FitnessDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        planRepository = PlanRepositoryImpl(
            database,
            database.planDao(),
            database.exerciseDao(),
            time,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `首次导入_应生成四份计划且动作与处方齐全`() = runTest {
        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()

        val created = ProgramPlanSeedImporter(database).importIfNeeded()
        assertEquals("应生成 4 份预置计划", 4, created)

        val plans = seededPlans()
        assertEquals(4, plans.size)
        // 排期：周一 / 周二 / 周四 / 周六
        assertEquals(listOf("1", "2", "4", "6"), plans.map { it.scheduledDays })

        plans.forEach { plan ->
            val exercises = database.planDao().getExercisesWithSets(plan.id)
            assertEquals(
                "计划《${plan.name}》有动作没匹配到动作库：${exercises.map { it.exercise.nameSnapshot }}",
                7,
                exercises.size,
            )
            // 每个动作都必须有组级处方，否则训练页每组会退化成默认 "10"
            exercises.forEach { entry ->
                assertEquals(
                    "《${plan.name}》- ${entry.exercise.nameSnapshot} 的组数与处方数不一致",
                    entry.exercise.targetSets,
                    entry.sets.size,
                )
            }
        }
    }

    @Test
    fun `角色划分_应与主攻复习顺带的处方一致`() = runTest {
        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()
        ProgramPlanSeedImporter(database).importIfNeeded()

        val monday = seededPlans().first { it.name.startsWith("周一") }
        val exercises = database.planDao().getExercisesWithSets(monday.id)

        val byRole = exercises.groupBy { it.exercise.role }
        assertEquals("主攻 3 个动作", 3, byRole[ExerciseRole.MAIN.name]?.size)
        assertEquals("复习 2 个动作", 2, byRole[ExerciseRole.REVIEW.name]?.size)
        assertEquals("顺带 2 个动作", 2, byRole[ExerciseRole.ACCESSORY.name]?.size)

        // 顺序必须保持"主攻 → 复习 → 顺带"，训练页的分区标题依赖这个连续性
        assertEquals(
            listOf("MAIN", "MAIN", "MAIN", "REVIEW", "REVIEW", "ACCESSORY", "ACCESSORY"),
            exercises.map { it.exercise.role },
        )
        // 主攻 12 组 + 复习 5 组 + 顺带 6 组 = 23 组
        assertEquals(23, exercises.sumOf { it.exercise.targetSets })
    }

    @Test
    fun `重复导入_不应生成副本`() = runTest {
        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()

        val first = ProgramPlanSeedImporter(database).importIfNeeded()
        val second = ProgramPlanSeedImporter(database).importIfNeeded()

        assertEquals(4, first)
        assertEquals("第二次导入应被 app_flag 拦住", 0, second)
        assertEquals(4, seededPlans().size)
    }

    @Test
    fun `已有计划与训练数据_不应被改动`() = runTest {
        // 用户自己建的计划：名字与预置计划不冲突
        val userPlanId = planRepository.createPlan(
            name = "我的老计划",
            description = "别动我",
            scheduledDays = setOf(3),
            defaultRestSeconds = 120,
            folderId = null,
        ).getOrNull()!!

        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()
        ProgramPlanSeedImporter(database).importIfNeeded()

        val kept = planRepository.getPlanDetail(userPlanId)
        assertNotNull("用户原有计划不应消失", kept)
        assertEquals("我的老计划", kept!!.name)
        assertEquals("别动我", kept.description)
        assertEquals(setOf(3), kept.scheduledDays)
        assertEquals(5, allPlanIds().size)
    }

    @Test
    fun `同名计划已存在时_应跳过而不是新建`() = runTest {
        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()

        // 模拟用户自己建了一份同名计划（例如从旧版本升级时手动写过）
        val firstRun = ProgramPlanSeedImporter(database).importIfNeeded()
        assertEquals(4, firstRun)

        // 清掉 flag 模拟"标记丢失"，同名计划仍应拦住重复生成
        database.openHelper.writableDatabase.execSQL("DELETE FROM app_flag WHERE `key` LIKE 'program_plan_seed%'")

        val secondRun = ProgramPlanSeedImporter(database).importIfNeeded()
        assertEquals("同名计划已存在，不应再生成", 0, secondRun)
        assertEquals(4, seededPlans().size)
    }

    @Test
    fun `覆盖安装升级_旧版标记与用户计划训练记录都不被改动`() = runTest {
        // 模拟「老 APK 已用了一段时间」：用户自建计划 + 一条已完成的训练记录 + 旧版 v1 标记
        val userPlanId = planRepository.createPlan(
            name = "我的老计划",
            description = "别动我",
            scheduledDays = setOf(3),
            defaultRestSeconds = 120,
            folderId = null,
        ).getOrNull()!!
        val sessionId = database.workoutDao().insertSession(
            WorkoutSessionEntity(
                planId = userPlanId,
                planNameSnapshot = "我的老计划",
                status = "COMPLETED",
                startedAt = 1_700_000_000_000L,
                completedAt = 1_700_000_300_000L,
                totalDurationSeconds = 3_000,
                totalSets = 12,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_300_000L,
            ),
        )
        database.appFlagDao().put(
            AppFlagEntity("program_plan_seed_v1", "created=4 skipped=0 missing="),
        )

        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()

        // 新包启动：v2 标记不存在，重新检查一遍并补上完整的一周计划
        assertEquals(4, ProgramPlanSeedImporter(database).importIfNeeded())

        val kept = planRepository.getPlanDetail(userPlanId)
        assertNotNull("用户旧计划不能丢", kept)
        assertEquals("我的老计划", kept!!.name)
        assertEquals("别动我", kept.description)
        assertEquals(setOf(3), kept.scheduledDays)

        database.openHelper.readableDatabase
            .query("SELECT planNameSnapshot, totalSets FROM workout_session WHERE id = $sessionId")
            .use { cursor ->
                assertTrue("用户训练记录不能丢", cursor.moveToFirst())
                assertEquals("我的老计划", cursor.getString(0))
                assertEquals(12, cursor.getInt(1))
            }

        // 再启动一次：按 flag + 按名查重，不产生任何副本
        assertEquals(0, ProgramPlanSeedImporter(database).importIfNeeded())
        assertEquals("4 份预置计划 + 1 份用户计划，没有副本", 5, allPlanIds().size)
        assertEquals(4, seededPlans().count { it.name.startsWith("周") })
    }

    @Test
    fun `动作库没导入完时_不生成半份计划且下次启动会补齐`() = runTest {
        // 动作库为空：整份计划都不写，也不落 flag
        assertEquals(0, ProgramPlanSeedImporter(database).importIfNeeded())
        assertEquals(0, allPlanIds().size)

        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()
        assertEquals(4, ProgramPlanSeedImporter(database).importIfNeeded())
        seededPlans().forEach { plan ->
            assertEquals(
                "《${plan.name}》不应缺动作",
                7,
                database.planDao().getExercisesWithSets(plan.id).size,
            )
        }
    }

    @Test
    fun `计时类动作_应写入秒数而不是次数`() = runTest {
        ExerciseSeedImporter(
            context = ApplicationProvider.getApplicationContext(),
            database = database,
            json = Json { ignoreUnknownKeys = true },
        ).importIfNeeded()
        ProgramPlanSeedImporter(database).importIfNeeded()

        val tuesday = seededPlans().first { it.name.startsWith("周二") }
        val plank = database.planDao()
            .getExercisesWithSets(tuesday.id)
            .first { it.exercise.nameSnapshot == "平板支撑" }

        assertEquals(3, plank.exercise.targetSets)
        assertEquals(60, plank.exercise.targetDurationSeconds)
        assertTrue(
            "平板支撑每组都应带 60 秒的目标时长",
            plank.sets.all { it.targetDurationSeconds == 60 },
        )
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private suspend fun seededPlans() = allPlanIds()
        .mapNotNull { database.planDao().getPlan(it) }

    private fun allPlanIds(): List<Long> {
        val ids = mutableListOf<Long>()
        database.openHelper.readableDatabase
            .query("SELECT id FROM training_plan ORDER BY id")
            .use { cursor ->
                while (cursor.moveToNext()) ids += cursor.getLong(0)
            }
        return ids
    }

    private class FakeTimeProvider(private val now: Long = 1_700_000_000_000L) : TimeProvider {
        override fun nowEpochMs(): Long = now
        override fun elapsedRealtimeMs(): Long = now
        override fun zoneId(): ZoneId = ZoneId.of("UTC")
    }
}
