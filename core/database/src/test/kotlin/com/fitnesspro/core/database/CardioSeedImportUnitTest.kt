package com.fitnesspro.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fitnesspro.core.database.entity.ExerciseDefinitionEntity
import com.fitnesspro.core.database.seed.ExerciseSeedImporter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 「有氧运动没明显显示」的数据层保障：种子 v5 必须真的把 9 个有氧动作写进库，
 * 且升级重导时不能删掉用户自己建的动作（用户之前明确要求「安装时不要弄丢数据」）。
 *
 * v5 同时修正了计量类型：跳绳是「次数 × 时长」，划船机/游泳是「仅时长」，
 * 不再一律按距离 —— 否则跳绳在表单与历史里都是距离（米）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CardioSeedImportUnitTest {

    private val cardioNames = listOf(
        "户外跑步", "跑步机", "散步 / 快走", "登山徒步", "骑行",
        "椭圆机", "划船机", "跳绳", "游泳",
    )

    @Test
    fun `v5 导入写入全部有氧动作 且保留用户自定义动作`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FitnessDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.exerciseDao()
            dao.insert(
                ExerciseDefinitionEntity(
                    name = "我的专属动作",
                    type = "WEIGHT_REPS",
                    primaryMuscle = "CHEST",
                    equipment = "BARBELL",
                    isCustom = true,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )

            val importer = ExerciseSeedImporter(
                context,
                db,
                Json { ignoreUnknownKeys = true },
            )
            val total = importer.importIfNeeded(force = true)
            assertTrue("导入条数应大于原 json 的 525 条，实际 $total", total > 525)

            cardioNames.forEach { name ->
                assertNotNull("缺少有氧动作：$name", dao.findByName(name))
            }
            // 9 个有氧动作的类型必须与各自的计量维度一致
            // （不能用 type 集合计数：动作库里本来就有很多 TIME 动作，如平板支撑）
            assertEquals("DISTANCE_TIME", dao.findByName("户外跑步")!!.type)
            assertEquals("DISTANCE_TIME", dao.findByName("跑步机")!!.type)
            assertEquals("DISTANCE_TIME", dao.findByName("散步 / 快走")!!.type)
            assertEquals("DISTANCE_TIME", dao.findByName("登山徒步")!!.type)
            assertEquals("DISTANCE_TIME", dao.findByName("骑行")!!.type)
            assertEquals("DISTANCE_TIME", dao.findByName("椭圆机")!!.type)
            assertEquals("TIME", dao.findByName("划船机")!!.type)
            assertEquals("REPS_TIME", dao.findByName("跳绳")!!.type)
            assertEquals("TIME", dao.findByName("游泳")!!.type)
            assertNotNull("用户自定义动作不能被清理掉", dao.findByName("我的专属动作"))

            // 默认处方也要跟着计量维度走：跳绳给跳数，其余给秒数。
            // 计划制定里「+ 有氧」加进来就能直接开练，不用自己猜这一格填什么。
            assertEquals("100", dao.findByName("跳绳")!!.defaultReps)
            assertEquals("1800", dao.findByName("户外跑步")!!.defaultReps)
            assertEquals("1200", dao.findByName("划船机")!!.defaultReps)

            // 幂等：重复导入不产生重复行
            assertEquals(0, importer.importIfNeeded())
            cardioNames.forEach { name ->
                assertNotNull("重复导入后动作仍在：$name", dao.findByName(name))
            }
        } finally {
            db.close()
        }
    }
}
