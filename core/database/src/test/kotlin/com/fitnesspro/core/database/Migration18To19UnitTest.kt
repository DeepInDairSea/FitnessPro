package com.fitnesspro.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 用真实 SQLite（Robolectric）跑 v18→v19 迁移：
 * 有氧数据口径修复 —— 有氧组的脏重量清空、力量类 PR 行删除、类型快照对齐定义。
 * 力量动作的数据必须一条不动。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Migration18To19UnitTest {

    @Test
    fun `v18 升到 v19 有氧脏数据被清理 力量数据保持不变`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(18) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                // 只建迁移 SQL 涉及的最小表结构（列名与 Room 导出的 18.json 一致）
                db.execSQL(
                    "CREATE TABLE exercise_definition (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL, " +
                        "type TEXT NOT NULL, " +
                        "primaryMuscle TEXT NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE workout_exercise (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "sessionId INTEGER NOT NULL, " +
                        "exerciseDefinitionId INTEGER, " +
                        "nameSnapshot TEXT NOT NULL, " +
                        "typeSnapshot TEXT NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE workout_set (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "workoutExerciseId INTEGER NOT NULL, " +
                        "weightKg REAL, reps INTEGER, durationSeconds INTEGER)",
                )
                db.execSQL(
                    "CREATE TABLE personal_record (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "exerciseDefinitionId INTEGER NOT NULL, " +
                        "prType TEXT NOT NULL, value REAL NOT NULL, unit TEXT NOT NULL)",
                )

                // 有氧定义：爬楼机（v7 种子的正确类型 TIME —— 定义由种子导入负责修正，
                // 这里模拟"定义已修好、但历史训练动作的类型快照还是旧的 WEIGHT_TIME"）
                db.execSQL(
                    "INSERT INTO exercise_definition (id, name, type, primaryMuscle) " +
                        "VALUES (1, '爬楼机', 'TIME', 'CARDIO')",
                )
                // 力量定义：卧推
                db.execSQL(
                    "INSERT INTO exercise_definition (id, name, type, primaryMuscle) " +
                        "VALUES (2, '卧推', 'WEIGHT_REPS', 'CHEST')",
                )
                // 有氧训练动作（类型快照与定义一致地错）+ 力量训练动作
                db.execSQL(
                    "INSERT INTO workout_exercise (id, sessionId, exerciseDefinitionId, nameSnapshot, typeSnapshot) " +
                        "VALUES (10, 100, 1, '爬楼机', 'WEIGHT_TIME')",
                )
                db.execSQL(
                    "INSERT INTO workout_exercise (id, sessionId, exerciseDefinitionId, nameSnapshot, typeSnapshot) " +
                        "VALUES (11, 100, 2, '卧推', 'WEIGHT_REPS')",
                )
                // 有氧脏组：600 秒 + 预填残留 60kg；力量组：60kg × 10 次（必须原样保留）
                db.execSQL(
                    "INSERT INTO workout_set (workoutExerciseId, weightKg, reps, durationSeconds) " +
                        "VALUES (10, 60.0, NULL, 600)",
                )
                db.execSQL(
                    "INSERT INTO workout_set (workoutExerciseId, weightKg, reps, durationSeconds) " +
                        "VALUES (11, 60.0, 10, NULL)",
                )
                // 有氧的力量类 PR（脏）+ 有氧的时长 PR（必须保留）+ 力量的重量 PR（必须保留）
                db.execSQL(
                    "INSERT INTO personal_record (exerciseDefinitionId, prType, value, unit) " +
                        "VALUES (1, 'MAX_VOLUME_SET', 600.0, 'kg')",
                )
                db.execSQL(
                    "INSERT INTO personal_record (exerciseDefinitionId, prType, value, unit) " +
                        "VALUES (1, 'MAX_DURATION', 600.0, 'sec')",
                )
                db.execSQL(
                    "INSERT INTO personal_record (exerciseDefinitionId, prType, value, unit) " +
                        "VALUES (2, 'MAX_WEIGHT', 100.0, 'kg')",
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("migration_18_19_test.db")
                .callback(callback)
                .build(),
        )
        val db = helper.writableDatabase

        val migration = ALL_MIGRATIONS.first {
            it.startVersion == 18 && it.endVersion == 19
        }
        migration.migrate(db)

        // 1) 有氧组的重量被清空，时长保留
        db.query(
            "SELECT weightKg, durationSeconds FROM workout_set WHERE workoutExerciseId = 10",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("有氧组的残留重量必须被清空", cursor.isNull(0))
            assertEquals(600, cursor.getInt(1))
        }

        // 2) 力量组原样保留
        db.query(
            "SELECT weightKg, reps FROM workout_set WHERE workoutExerciseId = 11",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(60.0, cursor.getDouble(0), 0.001)
            assertEquals(10, cursor.getInt(1))
        }

        // 3) 有氧的力量类 PR 被删除，时长 PR 保留；力量的 PR 不动
        db.query("SELECT exerciseDefinitionId, prType FROM personal_record").use { cursor ->
            val rows = mutableListOf<Pair<Long, String>>()
            while (cursor.moveToNext()) {
                rows += cursor.getLong(0) to cursor.getString(1)
            }
            assertEquals(2, rows.size)
            assertTrue(1L to "MAX_DURATION" in rows)
            assertTrue(2L to "MAX_WEIGHT" in rows)
        }

        // 4) 类型快照对齐动作库定义（爬楼机 → TIME；卧推本来一致不受影响）
        db.query("SELECT id, typeSnapshot FROM workout_exercise").use { cursor ->
            val rows = mutableListOf<Pair<Long, String>>()
            while (cursor.moveToNext()) {
                rows += cursor.getLong(0) to cursor.getString(1)
            }
            assertEquals(10L to "TIME", rows.first { it.first == 10L })
            assertEquals(11L to "WEIGHT_REPS", rows.first { it.first == 11L })
        }
        db.close()
    }
}
