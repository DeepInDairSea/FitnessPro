package com.fitnesspro.core.database.seed

import androidx.room.withTransaction
import com.fitnesspro.core.database.FitnessDatabase
import com.fitnesspro.core.database.entity.AppFlagEntity
import com.fitnesspro.core.database.entity.PlanExerciseEntity
import com.fitnesspro.core.database.entity.PlanSetEntity
import com.fitnesspro.core.database.entity.TrainingPlanEntity
import com.fitnesspro.core.model.ExerciseRole
import com.fitnesspro.core.model.MajorGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 预置"主攻 / 复习 / 顺带"四分化计划（周一胸、周二背、周四肩、周六臂）。
 *
 * 三条硬约束：
 *  1. **只插入、不改不删**：用户已有的计划、训练记录、个人纪录一律不动；
 *     计划名已存在（含回收站）时直接跳过，所以重复启动也不会生成副本。
 *  2. **幂等**：以 app_flag 的 [FLAG_KEY] 为标记，整个导入在单个 Room 事务里完成，
 *     中途失败不会留下半份计划，下次启动会重来。
 *  3. **动作靠名字对齐动作库**：种子只写名字，id 在导入时按 [ExerciseDao.findByName]
 *     解析——动作库的 id 在不同设备上不一定一致，写死 id 会串动作。
 *     解析不到的动作会被跳过并记进 flag，绝不因此中断整份计划的导入。
 */
@Singleton
class ProgramPlanSeedImporter @Inject constructor(
    private val database: FitnessDatabase,
) {

    suspend fun importIfNeeded(): Int = withContext(Dispatchers.IO) {
        val flagDao = database.appFlagDao()
        if (flagDao.exists(FLAG_KEY) > 0) return@withContext 0

        val planDao = database.planDao()
        val exerciseDao = database.exerciseDao()
        val now = System.currentTimeMillis()

        var created = 0
        var skipped = 0
        val missing = mutableListOf<String>()

        database.withTransaction {
            PresetProgram.days.forEachIndexed { dayIndex, day ->
                // 同名计划已存在就不再生成：flag 只保证"只跑一次"，
                // 这里再兜一次底，防止用户手动建过同名计划或 flag 被清掉时出现重复。
                // countByName 不排除回收站 —— 用户主动删掉的预置计划不该在升级时复活。
                if (planDao.countByName(day.name) > 0) {
                    skipped++
                    return@forEachIndexed
                }

                // 先把整份计划的动作名全部解析完再落库。以前是"边解析边插"，
                // 只要动作库还没导入完、或某个名字对不上，就会生成一份少了动作、
                // 组数不对的半份计划，而 flag 已落下，之后永远不会补齐。
                val resolved = day.exercises.map { seed -> seed to exerciseDao.findByName(seed.name) }
                val absent = resolved.filter { it.second == null }.map { it.first.name }
                if (absent.isNotEmpty()) {
                    missing += absent
                    Timber.w("计划《%s》暂不导入，动作库缺：%s", day.name, absent.joinToString())
                    return@forEachIndexed
                }

                val planId = planDao.insertPlan(
                    TrainingPlanEntity(
                        name = day.name,
                        description = day.description,
                        defaultRestSeconds = DEFAULT_REST_SECONDS,
                        estimatedDurationSeconds = day.estimatedMinutes * 60,
                        // 排期按周一到周日：列表里的"今天练什么"直接能命中
                        scheduledDays = day.weekday.toString(),
                        focus = day.focus.joinToString(",") { it.name },
                        sortOrder = (dayIndex + 1).toDouble(),
                        createdAt = now,
                        updatedAt = now,
                    ),
                )

                resolved.forEachIndexed { index, (seed, definition) ->
                    val exerciseId = planDao.insertExercise(
                        PlanExerciseEntity(
                            planId = planId,
                            exerciseDefinitionId = definition!!.id,
                            nameSnapshot = definition.name,
                            typeSnapshot = definition.type,
                            // orderIndex 有唯一索引，必须严格递增
                            orderIndex = (index + 1).toDouble(),
                            role = seed.role.name,
                            targetSets = seed.sets,
                            targetReps = seed.reps,
                            targetDurationSeconds = seed.durationSeconds,
                            notes = seed.note,
                        ),
                    )
                    // 组级处方逐组写入：编辑页/训练页读的是 plan_set，
                    // 只写 targetSets 会让每组数字变成默认的 "10"
                    planDao.insertSets(
                        (0 until seed.sets).map { setIndex ->
                            PlanSetEntity(
                                planExerciseId = exerciseId,
                                setIndex = setIndex,
                                setType = SET_TYPE_NORMAL,
                                targetReps = seed.reps,
                                targetDurationSeconds = seed.durationSeconds,
                            )
                        },
                    )
                }
                created++
            }

            // 有动作没解析到就不落标记：下次冷启动（动作库已导入完）会重试补齐，
            // 而不是把"少几个动作"的状态永久固化。已建好的计划按名跳过，不会重复。
            if (missing.isEmpty()) {
                flagDao.put(
                    AppFlagEntity(
                        FLAG_KEY,
                        "created=$created skipped=$skipped missing=",
                    ),
                )
            }
        }

        Timber.i("预置计划导入完成：新增 %d 份，跳过 %d 份，缺失动作 %s", created, skipped, missing.distinct())
        created
    }

    private companion object {
        /**
         * 语义化版本：改 key 会让老安装重新检查一遍预置计划。
         * v2 是为了让「从旧版升级 / 覆盖安装」也拿到这份一周计划：
         * 只插入 + 按计划名查重（含回收站），已有计划一律跳过，
         * 所以既不会生成副本，也不会碰用户自建计划与训练记录。
         */
        const val FLAG_KEY = "program_plan_seed_v2"

        const val DEFAULT_REST_SECONDS = 90
        const val SET_TYPE_NORMAL = "NORMAL"
    }
}

/** 一份预置计划 */
private data class SeedPlanDay(
    val name: String,
    val description: String,
    /** 1 = 周一 … 7 = 周日 */
    val weekday: Int,
    val focus: List<MajorGroup>,
    val estimatedMinutes: Int,
    val exercises: List<SeedPlanExercise>,
)

/** 计划里的一个动作：组数、次数区间、角色、以及一句"怎么练"的提示 */
private data class SeedPlanExercise(
    val name: String,
    val sets: Int,
    val reps: String,
    val role: ExerciseRole,
    val note: String? = null,
    /** 计时类动作（平板支撑）的目标秒数，同时写进组级处方 */
    val durationSeconds: Int? = null,
)

/**
 * 计划内容本身。动作名必须与内置动作库完全一致（`exercise_definition.name`），
 * 否则导入时会被跳过——改动计划内容时请连同名字一起核对动作库。
 */
private object PresetProgram {

    val days: List<SeedPlanDay> = listOf(
        SeedPlanDay(
            name = "周一 · 胸主攻 + 肩复习 + 腿/核心",
            description = "12 组主攻胸 + 5 组复习肩 + 6 组腿/核心 · 约 70 分钟。" +
                "主攻最后 1~2 组要练到推不动，复习只找充血不追加重。",
            weekday = 1,
            focus = listOf(MajorGroup.CHEST, MajorGroup.SHOULDERS, MajorGroup.LEGS, MajorGroup.CORE),
            estimatedMinutes = 70,
            exercises = listOf(
                SeedPlanExercise("平板杠铃卧推", 4, "8-10", ExerciseRole.MAIN, "主项，每周记录次数与重量"),
                SeedPlanExercise("上斜史密斯卧推", 4, "8-12", ExerciseRole.MAIN),
                SeedPlanExercise("蝴蝶机夹胸", 4, "12-15", ExerciseRole.MAIN, "末组递减：推不动就降重量继续"),
                SeedPlanExercise("哑铃侧平举", 3, "15", ExerciseRole.REVIEW, "轻重量，只找充血"),
                SeedPlanExercise("绳索面拉", 2, "15", ExerciseRole.REVIEW, "轻，肩后束"),
                SeedPlanExercise("腿举（倒蹬机）", 3, "10-12", ExerciseRole.ACCESSORY),
                SeedPlanExercise("悬垂举腿", 3, "10", ExerciseRole.ACCESSORY),
            ),
        ),
        SeedPlanDay(
            name = "周二 · 背主攻 + 臂复习 + 腿/核心",
            description = "12 组主攻背 + 4 组复习臂 + 6 组腿/核心 · 约 70 分钟。" +
                "划船重量要大、背夹紧，主项每周记录。",
            weekday = 2,
            focus = listOf(MajorGroup.BACK, MajorGroup.ARMS, MajorGroup.LEGS, MajorGroup.CORE),
            estimatedMinutes = 70,
            exercises = listOf(
                SeedPlanExercise("宽握引体向上", 4, "8-10", ExerciseRole.MAIN, "主项，每周记录"),
                SeedPlanExercise("俯身杠铃划船", 4, "8-12", ExerciseRole.MAIN, "助力带上，前臂无痛"),
                SeedPlanExercise("坐姿绳索划船", 4, "10-12", ExerciseRole.MAIN),
                SeedPlanExercise("绳索下压（V杆）", 2, "12", ExerciseRole.REVIEW, "轻"),
                SeedPlanExercise("锤式弯举", 2, "12", ExerciseRole.REVIEW, "轻"),
                SeedPlanExercise("坐姿腿弯举", 3, "12", ExerciseRole.ACCESSORY, "大腿后侧"),
                SeedPlanExercise("平板支撑", 3, "60", ExerciseRole.ACCESSORY, "每组 60 秒", durationSeconds = 60),
            ),
        ),
        SeedPlanDay(
            name = "周四 · 肩主攻 + 胸复习 + 腿/核心",
            description = "12 组主攻肩 + 4 组复习胸 + 6 组腿/核心 · 约 70 分钟。" +
                "侧平举绝不甩，控制离心；复习胸只找上胸充血。",
            weekday = 4,
            focus = listOf(MajorGroup.SHOULDERS, MajorGroup.CHEST, MajorGroup.LEGS, MajorGroup.CORE),
            estimatedMinutes = 70,
            exercises = listOf(
                SeedPlanExercise("坐姿哑铃推举", 4, "8-10", ExerciseRole.MAIN, "主项，每周记录"),
                SeedPlanExercise("哑铃侧平举", 4, "12-15", ExerciseRole.MAIN, "绝不甩，控制离心"),
                SeedPlanExercise("单臂绳索侧平举", 2, "12", ExerciseRole.MAIN, "中束补量"),
                SeedPlanExercise("绳索面拉", 2, "15", ExerciseRole.MAIN, "后束"),
                SeedPlanExercise("上斜哑铃卧推", 4, "12", ExerciseRole.REVIEW, "轻，找上胸充血"),
                SeedPlanExercise("罗马尼亚硬拉", 3, "8-10", ExerciseRole.ACCESSORY),
                SeedPlanExercise("绳索卷腹（跪姿）", 3, "15", ExerciseRole.ACCESSORY),
            ),
        ),
        SeedPlanDay(
            name = "周六 · 臂主攻 + 背复习 + 腿/核心",
            description = "10 组主攻臂 + 4 组复习背 + 6 组腿/核心 · 约 65 分钟。" +
                "前臂疼就把仰卧臂屈伸换成窄距卧推。",
            weekday = 6,
            focus = listOf(MajorGroup.ARMS, MajorGroup.BACK, MajorGroup.LEGS, MajorGroup.CORE),
            estimatedMinutes = 65,
            exercises = listOf(
                SeedPlanExercise("仰卧杠铃臂屈伸", 3, "10-12", ExerciseRole.MAIN, "前臂疼就换窄距杠铃卧推"),
                SeedPlanExercise("绳索下压（V杆）", 2, "12", ExerciseRole.MAIN),
                SeedPlanExercise("斜托弯举", 3, "10-12", ExerciseRole.MAIN),
                SeedPlanExercise("锤式弯举", 2, "12", ExerciseRole.MAIN),
                SeedPlanExercise("宽距高位下拉", 4, "12", ExerciseRole.REVIEW, "轻，背部充血"),
                SeedPlanExercise("腿屈伸", 3, "12-15", ExerciseRole.ACCESSORY, "大腿前侧"),
                SeedPlanExercise(
                    "侧平板支撑", 2, "45", ExerciseRole.ACCESSORY,
                    note = "每侧 45 秒", durationSeconds = 45,
                ),
            ),
        ),
    )
}
