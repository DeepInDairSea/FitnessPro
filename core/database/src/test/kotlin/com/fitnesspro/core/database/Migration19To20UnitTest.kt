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
 * 用真实 SQLite（Robolectric）跑 v19→v20 迁移：
 * 身体数据新增「静息心率 / 骨量」两个可空列，存量记录必须一条不少且新列为 NULL。
 *
 * 不用 fallbackToDestructiveMigration 假验证 —— 那个开关会把用户数据全删掉，项目里明确禁用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Migration19To20UnitTest {

    @Test
    fun `v19 升到 v20 只加列 存量身体记录保持不变`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(19) {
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
                        "VALUES (20000, 1760000000000, 75.2, 'MANUAL')",
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("migration_19_20_test.db")
                .callback(callback)
                .build(),
        )
        val db = helper.writableDatabase

        val migration = ALL_MIGRATIONS.first {
            it.startVersion == 19 && it.endVersion == 20
        }
        migration.migrate(db)

        // 新列存在、可空、无默认值（与 Room 导出的 20.json 一致，否则开库会校验失败）
        db.query("PRAGMA table_info(body_measurement)").use { cursor ->
            val found = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                if (name != "restingHeartRate" && name != "boneMassKg") continue
                found.add(name)
                assertEquals("REAL", cursor.getString(cursor.getColumnIndexOrThrow("type")))
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("notnull")))
                assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("dflt_value")))
            }
            assertTrue("v20 必须新增 restingHeartRate 列", "restingHeartRate" in found)
            assertTrue("v20 必须新增 boneMassKg 列", "boneMassKg" in found)
        }

        // 存量数据一条不少，新列为 NULL
        db.query("SELECT weightKg, restingHeartRate, boneMassKg FROM body_measurement").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(75.2, cursor.getDouble(0), 0.001)
            assertTrue(cursor.isNull(1))
            assertTrue(cursor.isNull(2))
            assertTrue("迁移不能凭空多出记录", !cursor.moveToNext())
        }
        db.close()
    }
}
