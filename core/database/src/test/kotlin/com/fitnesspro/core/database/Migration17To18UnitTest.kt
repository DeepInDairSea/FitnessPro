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
 * 用真实 SQLite（Robolectric）跑 v17→v18 迁移：
 * 身体数据新增「测量时段」可空列，存量记录必须一条不少且 slot 为 NULL（读侧按 ANY 处理）。
 *
 * 不用 fallbackToDestructiveMigration 假验证 —— 那个开关会把用户数据全删掉，项目里明确禁用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Migration17To18UnitTest {

    @Test
    fun `v17 升到 v18 只加列 存量身体记录保持不变`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(17) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE body_measurement (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "epochDay INTEGER NOT NULL, " +
                        "recordedAt INTEGER NOT NULL, " +
                        "weightKg REAL NOT NULL, " +
                        "source TEXT NOT NULL)",
                )
                db.execSQL(
                    "INSERT INTO body_measurement (epochDay, recordedAt, weightKg, source) " +
                        "VALUES (19000, 1700000000000, 72.4, 'MANUAL')",
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("migration_17_18_test.db")
                .callback(callback)
                .build(),
        )
        val db = helper.writableDatabase

        val migration = ALL_MIGRATIONS.first {
            it.startVersion == 17 && it.endVersion == 18
        }
        migration.migrate(db)

        // 新列存在、可空、无默认值（与 Room 导出的 18.json 一致，否则开库会校验失败）
        db.query("PRAGMA table_info(body_measurement)").use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow("name")) != "slot") continue
                found = true
                assertEquals("TEXT", cursor.getString(cursor.getColumnIndexOrThrow("type")))
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("notnull")))
                assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("dflt_value")))
            }
            assertTrue("v18 必须新增 slot 列", found)
        }

        // 存量数据一条不少，新列为 NULL = 不分时段
        db.query("SELECT weightKg, slot FROM body_measurement").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(72.4, cursor.getDouble(0), 0.001)
            assertNull(cursor.getString(1))
            assertTrue("迁移不能凭空多出记录", !cursor.moveToNext())
        }
        db.close()
    }
}
