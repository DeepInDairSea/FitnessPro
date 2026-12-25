package com.fitnesspro.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 全部数据库迁移集中于此，**禁止**在别处定义 Migration。
 *
 * 每次 schema 变更的固定流程（写进 PR 模板，DEV 文档 §4.6）：
 *  1. 修改 Entity → 提升 FitnessDatabase.version → 在本文件新增 MIGRATION_X_Y
 *  2. 运行 `./gradlew :core:database:kspDebugKotlin` 生成 schemas/X.json 并提交
 *  3. 在 core/database/src/androidTest 新增 MigrationXToYTest（MigrationTestHelper 加载旧 schema）
 *  4. 若涉及表结构重建，额外补一条链式迁移测试（1→2→3…）
 *  5. 严禁使用 fallbackToDestructiveMigration —— 那等于静默删除用户全部训练数据
 */
/** v2：统一回收站 —— 两个表各加 deletedAt 列，可空列 ALTER TABLE 即可，无需表重建 */
private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN deletedAt INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE workout_session ADD COLUMN deletedAt INTEGER DEFAULT NULL")
    }
}

/** v3：身体数据新增 身高 / 内脏脂肪等级 两列（可空，ALTER TABLE 即可） */
private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN heightCm REAL DEFAULT NULL")
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN visceralFatLevel REAL DEFAULT NULL")
    }
}

/**
 * v4：media_asset 增加 state 列。
 * 存量数据一律视为 ACTIVE（它们都是"当时已被引用的文件"），
 * 避免升级后旧文件被当成待引用孤儿而缩短宽限期。
 */
private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE media_asset ADD COLUMN state TEXT NOT NULL DEFAULT 'ACTIVE'")
    }
}

/**
 * v5：新增 plan_schedule 表（日历上把计划绑到具体日期）。
 *
 * 新表不影响任何存量数据；外键指向 training_plan 并 CASCADE，
 * 计划被彻底删除时排程自动清理。列/索引写法必须与实体定义严格一致，
 * 否则 Room 打开数据库时的 schema 校验会直接崩溃。
 */
private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS plan_schedule (
                epochDay INTEGER NOT NULL,
                planId INTEGER NOT NULL,
                startMinuteOfDay INTEGER,
                createdAt INTEGER NOT NULL,
                PRIMARY KEY(epochDay, planId),
                FOREIGN KEY(planId) REFERENCES training_plan(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_plan_schedule_epochDay ON plan_schedule(epochDay)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_plan_schedule_planId ON plan_schedule(planId)",
        )
    }
}

/** v6：动作定义新增 colorKey 列（自定义身份色，可空，ALTER TABLE 即可） */
private val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN colorKey TEXT DEFAULT NULL")
    }
}

/**
 * v7：新增 食物定义 / 每日饮食记录 两张表（饮食模块）。
 *
 * 新表不影响存量数据；diet_entry 外键指向 food_definition 并 CASCADE，
 * 食物被彻底删除时其记录自动清理（日常走软删除，不触发）。
 * 列/索引写法必须与实体定义严格一致，否则 Room 打库时的 schema 校验会崩溃。
 */
private val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS food_definition (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                proteinPer50g REAL NOT NULL,
                fatPer50g REAL NOT NULL,
                carbPer50g REAL NOT NULL,
                kcalPer50g REAL NOT NULL,
                isCustom INTEGER NOT NULL DEFAULT 0,
                deletedAt INTEGER DEFAULT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_food_definition_name ON food_definition(name)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_food_definition_category ON food_definition(category)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `diet_entry` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `epochDay` INTEGER NOT NULL,
                `foodId` INTEGER NOT NULL,
                `grams` INTEGER NOT NULL,
                `protein` REAL NOT NULL,
                `fat` REAL NOT NULL,
                `carb` REAL NOT NULL,
                `kcal` REAL NOT NULL,
                `foodName` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`foodId`) REFERENCES `food_definition`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_diet_entry_epochDay ON diet_entry(epochDay)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_diet_entry_foodId ON diet_entry(foodId)")
    }
}

/**
 * v8：food_definition 补充"每勺"两列（蛋白补剂专用）。
 *
 * 普通食物不需要 → 默认 null；蛋白补剂种子升级会回写。
 * 可空 ALTER TABLE 即可，无需表重建。
 */
private val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE food_definition ADD COLUMN scoopGrams INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE food_definition ADD COLUMN proteinPerScoop REAL DEFAULT NULL")
    }
}

/**
 * v9：身体记录补两列 —— calfCm（新增身高体型维度）/ bmr（基础代谢自动估算并落库）。
 *
 * 两列都是可空 ALTER 即可，不动其它字段：
 *  - 旧记录的 calfCm 留 null（用户没填过）
 *  - 旧记录的 bmr 留 null（升级后下次写入会重新估算）
 */
private val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN calfCm REAL DEFAULT NULL")
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN bmr REAL DEFAULT NULL")
    }
}

/**
 * v10：动作库 v2 分类体系 + 计划"当日重点部位"。
 *
 *  - exercise_definition 增加 majorGroup / subGroup 两列（可空 TEXT），
 *    并按旧 primaryMuscle 回填 majorGroup（细分 subGroup 只有种子数据知道，留给种子导入 v2 回写）
 *  - training_plan 增加 focus 列（逗号分隔的 MajorGroup 枚举名）
 * 全部为可空 ALTER TABLE，无需表重建。
 */
private val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN majorGroup TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN subGroup TEXT DEFAULT NULL")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_exercise_definition_majorGroup` " +
                "ON exercise_definition (majorGroup)",
        )
        // 旧细分肌群 → 大肌群 回填（与新代码 ExerciseTaxonomy.legacyMajorOf 一致）
        db.execSQL(
            """
            UPDATE exercise_definition SET majorGroup = CASE primaryMuscle
                WHEN 'CHEST' THEN 'CHEST'
                WHEN 'UPPER_CHEST' THEN 'CHEST'
                WHEN 'INNER_CHEST' THEN 'CHEST'
                WHEN 'LOWER_CHEST' THEN 'CHEST'
                WHEN 'SHOULDERS' THEN 'SHOULDERS'
                WHEN 'FRONT_DELT' THEN 'SHOULDERS'
                WHEN 'SIDE_DELT' THEN 'SHOULDERS'
                WHEN 'REAR_DELT' THEN 'SHOULDERS'
                WHEN 'BACK' THEN 'BACK'
                WHEN 'UPPER_BACK' THEN 'BACK'
                WHEN 'LOWER_BACK' THEN 'BACK'
                WHEN 'LATS' THEN 'BACK'
                WHEN 'TRAPS' THEN 'BACK'
                WHEN 'QUADS' THEN 'LEGS'
                WHEN 'HAMSTRINGS' THEN 'LEGS'
                WHEN 'CALVES' THEN 'LEGS'
                WHEN 'GLUTES' THEN 'GLUTES'
                WHEN 'BICEPS' THEN 'ARMS'
                WHEN 'TRICEPS' THEN 'ARMS'
                WHEN 'FOREARMS' THEN 'ARMS'
                WHEN 'NECK' THEN 'NECK'
                WHEN 'CORE' THEN 'CORE'
                ELSE 'FUNCTIONAL'
            END
            """.trimIndent(),
        )
        db.execSQL("ALTER TABLE training_plan ADD COLUMN focus TEXT DEFAULT NULL")
    }
}

/**
 * v10 → v11：训练会话增加估算消耗列。
 *
 * `estimatedCalories REAL DEFAULT NULL`（kcal，MET 法实时估算）。
 * 可空列 + DEFAULT NULL：老数据没有消耗概念，置空即可，无需回填。
 */
private val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workout_session ADD COLUMN estimatedCalories REAL DEFAULT NULL")
    }
}

/**
 * v11 → v12：动作能耗维度字段（fit-carculate.md / kcal-develp.md）。
 *
 * exercise_definition 新增多列，全部带默认值：老数据按默认值参与估算
 * （MET 3.5 / 非自重 / 效率 1.0 / 复合 / 标准节奏），种子数据升级后会回填真实标定值。
 * workout_session 记录本次估算所用层级，总结页展示精度提示。
 */
private val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN metValue REAL NOT NULL DEFAULT 3.5")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN isBodyweight INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN selfWeightCoefficient REAL NOT NULL DEFAULT 0.5")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN equipmentEfficiency REAL NOT NULL DEFAULT 1.0")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN isCompound INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN tempoFactor REAL NOT NULL DEFAULT 1.0")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN intensityZone TEXT NOT NULL DEFAULT 'HYPERTROPHY'")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN movementPattern TEXT NOT NULL DEFAULT 'OTHER'")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN metabolicType TEXT NOT NULL DEFAULT 'MIXED'")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN averageRepDurationSeconds INTEGER NOT NULL DEFAULT 3")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN primaryMuscleVolume TEXT NOT NULL DEFAULT 'LARGE'")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN isBeginnerFriendly INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN isWarmupSuitable INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE workout_session ADD COLUMN calorieEstimationLevel TEXT DEFAULT NULL")
    }
}

/**
 * v12 → v13：分组计算方案的实时跳字基准。
 * `calorieElapsedBaseSeconds`：累计消耗对应的有效训练秒数，
 * UI 实时消耗 = 累计值 + (当前有效秒数 − 基准) 的 MET 估算。
 */
private val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workout_session ADD COLUMN calorieElapsedBaseSeconds INTEGER DEFAULT NULL")
    }
}

/**
 * v13 → v14：动作库自定义排序。
 * 0 表示"从未手动排序"，查询时回落到 usageCount/name；手动排序后写入 10/20/30…
 * 这样既不需要给存量 500+ 动作回填，也不会改变老用户的默认顺序。
 */
private val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE exercise_definition ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
    }
}

/** v14 → v15：记录本次训练使用的卡路里口径，总结页据此标注，不受事后切换设置影响 */
private val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workout_session ADD COLUMN calorieMode TEXT DEFAULT NULL")
    }
}

/**
 * v15 → v16：计划动作的角色（主攻 / 复习 / 顺带）。
 *
 * 两处都要加：
 *  - `plan_exercise.role`：编辑计划时设置的角色；
 *  - `workout_exercise.roleSnapshot`：开始训练时的快照，训练页按它分区。
 * 存量数据一律 DEFAULT 'MAIN'（老计划本来就是平铺的主攻动作），无需回填。
 */
private val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE plan_exercise ADD COLUMN role TEXT NOT NULL DEFAULT 'MAIN'")
        db.execSQL("ALTER TABLE workout_exercise ADD COLUMN roleSnapshot TEXT NOT NULL DEFAULT 'MAIN'")
    }
}

/**
 * v16 → v17：本次训练里每个动作可单独指定重量单位（kg / lb）。
 *
 * 存量行全部 NULL = 继续跟随全局设置，因此**不需要回填、不改动任何历史成绩**；
 * `workout_set.weightKg` 依旧是内部 kg 真值，只有展示层按这个新列换算。
 * 与 v1_2 / v2_3 等一致：可空列用 ALTER TABLE，禁止 destructive migration。
 */
private val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 不写 DEFAULT：与 Room 导出的 17.json（weightUnit TEXT、无 defaultValue）逐字一致，
        // 避免 schema 校验时 dflt_value 对不上导致升级后开库即崩
        db.execSQL("ALTER TABLE workout_exercise ADD COLUMN weightUnit TEXT")
    }
}

/**
 * v17 → v18：身体数据按「早 / 晚」细分。
 *
 * 存量行 slot 为 NULL，读侧按 ANY（不分时段）处理，因此不需要回填。
 * 与 v16_17 一致：可空列用 ALTER TABLE 且**不写 DEFAULT**，
 * 否则 Room 导出的 schema 里 dflt_value 对不上，升级后开库即崩。
 */
private val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN slot TEXT")
    }
}

/**
 * v18 → v19：有氧数据口径修复。
 *
 * 背景：动作的「类型标签」（表单口径）与「肌群 = CARDIO」（统计口径）可能不一致
 * （自建动作选错类型、历史遗留）。有氧组若带重量被按力量公式算出容量
 * （爬楼机 600 秒 × 预填 60kg = 600 kg）并误判容量 PR，而卡路里又按肌群不估算，
 * 用户看到"算了容量没算卡路里"的自相矛盾。读侧守卫（logSet 重量不落库、PR 只判
 * 有氧三项）之外，这里一次性清掉存量脏数据：
 *  1. 有氧组的 weightKg 置空 —— 残留/预填的配重不是真实成绩，容量从此为 0；
 *     时长/距离/次数是有氧的真实成绩，**不动**；
 *  2. 删除有氧动作的 重量/单组容量/估算1RM 三类 PR 行 —— 它们全部来自脏重量；
 *     最远距离 / 最长时长 / 最高平均速度 / 最多次数保留；
 *  3. 进行中/历史训练动作的类型快照对齐动作库定义 —— 表单恢复为正确的
 *     时长/距离/次数输入，不再出现配重输入框。
 * 注意 exerciseDefinitionId 为 NULL 的快照动作无从关联定义，保持原样（读侧守卫兜底）。
 */
private val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            UPDATE workout_set SET weightKg = NULL
            WHERE weightKg IS NOT NULL AND workoutExerciseId IN (
                SELECT we.id FROM workout_exercise we
                JOIN exercise_definition d ON we.exerciseDefinitionId = d.id
                WHERE d.primaryMuscle = 'CARDIO'
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            DELETE FROM personal_record
            WHERE prType IN ('MAX_WEIGHT', 'MAX_VOLUME_SET', 'MAX_E1RM')
                AND exerciseDefinitionId IN (
                    SELECT id FROM exercise_definition WHERE primaryMuscle = 'CARDIO'
                )
            """.trimIndent(),
        )
        // 类型快照对齐用"读 + 逐行绑定参数写"而不是 UPDATE + 关联子查询：
        // 各厂商 SQLite 版本对 UPDATE 子查询里引用目标表列的解析行为不一致，
        // 逐行写最直白、不可能静默不生效（行数最多几百条，迁移一次性成本可忽略）。
        db.query(
            """
            SELECT we.id, d.type FROM workout_exercise we
            JOIN exercise_definition d ON we.exerciseDefinitionId = d.id
            WHERE d.primaryMuscle = 'CARDIO' AND d.type IS NOT we.typeSnapshot
            """.trimIndent(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                db.execSQL(
                    "UPDATE workout_exercise SET typeSnapshot = ? WHERE id = ?",
                    arrayOf(cursor.getString(1), cursor.getLong(0)),
                )
            }
        }
    }
}

/**
 * v19 → v20：身体数据扩充 静息心率 / 骨量 两列，Health Connect 同步读写扩容。
 *
 * 两列都是可空，与 v17_18 一致：ALTER TABLE 且**不写 DEFAULT**，
 * 与 Room 导出的 20.json（dflt_value 为 null）严格一致，升级后开库校验才不崩。
 * 存量行保持 NULL（用户没测过这两项），不需要任何回填。
 */
private val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN restingHeartRate REAL")
        db.execSQL("ALTER TABLE body_measurement ADD COLUMN boneMassKg REAL")
    }
}

val ALL_MIGRATIONS: Array<Migration> = arrayOf(
    // 迁移定义必须在 ALL_MIGRATIONS 之前（顶层属性按文件顺序初始化）
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
    MIGRATION_10_11,
    MIGRATION_11_12,
    MIGRATION_12_13,
    MIGRATION_13_14,
    MIGRATION_14_15,
    MIGRATION_15_16,
    MIGRATION_16_17,
    MIGRATION_17_18,
    MIGRATION_18_19,
    MIGRATION_19_20,
)
