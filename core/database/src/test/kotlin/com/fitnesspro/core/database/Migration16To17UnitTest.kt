package com.fitnesspro.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 用真实 SQLite（Robolectric）跑 v16→v17 迁移：
 * 动作级重量单位是**可空新增列**，存量训练动作必须一条不少、且默认跟随全局单位。
 *
 * 这里刻意不用 fallbackToDestructiveMigration 的假验证 —— 那个开关会把用户训练数据全删掉，
 * 项目里明确禁用（见 DatabaseModule / Migrations 顶部说明）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Migration16To17UnitTest {

    @Test
    fun `v16 升到 v17 只加列 历史动作与组间休息保持不变`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(16) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                // 只建被迁移改到的表，字段取 16.json 里的真实签名
                db.execSQL(
                    "CREATE TABLE workout_exercise (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "nameSnapshot TEXT NOT NULL, " +
                        "restSeconds INTEGER NOT NULL, " +
                        "roleSnapshot TEXT NOT NULL DEFAULT 'MAIN')",
                )
                db.execSQL(
                    "INSERT INTO workout_exercise (nameSnapshot, restSeconds) VALUES ('卧推', 90)",
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("migration_16_17_test.db")
                .callback(callback)
                .build(),
        )
        val db = helper.writableDatabase

        val migration = ALL_MIGRATIONS.first {
            it.startVersion == 16 && it.endVersion == 17
        }
        migration.migrate(db)

        // 新列存在、可空、无默认值（与 Room 导出的 17.json 一致，否则开库会校验失败）
        db.query("PRAGMA table_info(workout_exercise)").use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow("name")) != "weightUnit") continue
                found = true
                assertEquals("TEXT", cursor.getString(cursor.getColumnIndexOrThrow("type")))
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("notnull")))
                assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("dflt_value")))
            }
            assertTrue("v17 必须新增 weightUnit 列", found)
        }

        // 存量数据一条不少，且新列为 NULL = 跟随全局单位
        db.query("SELECT nameSnapshot, restSeconds, weightUnit FROM workout_exercise").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("卧推", cursor.getString(0))
            assertEquals(90, cursor.getInt(1))
            assertNull(cursor.getString(2))
            assertTrue("迁移不能凭空多出动作", !cursor.moveToNext())
        }
        db.close()
    }
}
