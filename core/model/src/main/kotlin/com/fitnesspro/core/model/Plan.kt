package com.fitnesspro.core.model

import kotlinx.serialization.Serializable

/** 计划分组（文件夹） */
@Serializable
data class PlanFolder(
    val id: Long,
    val name: String,
    val colorHex: String? = null,
    val sortOrder: Double = 0.0,
)

/** 计划在列表页的轻量视图 —— 只包含渲染所需字段，避免加载动作明细 */
@Serializable
data class PlanCard(
    val id: Long,
    val name: String,
    val folderId: Long? = null,
    val colorHex: String? = null,
    val exerciseCount: Int = 0,
    val totalSets: Int = 0,
    val estimatedDurationSeconds: Int? = null,
    val isFavorite: Boolean = false,
    val lastPerformedAt: Long? = null,
    val updatedAt: Long = 0L,
    val scheduledDays: Set<Int> = emptySet(),
    /** 当日主要训练部位（大肌群自由组合，如 胸+腿）；不影响动作选择的任何限制 */
    val focus: List<MajorGroup> = emptyList(),
    val deletedAt: Long? = null,
)

/** 计划详情（含动作与组级处方） */
@Serializable
data class PlanDetail(
    val id: Long,
    val name: String,
    val description: String? = null,
    val folderId: Long? = null,
    val colorHex: String? = null,
    val defaultRestSeconds: Int? = null,
    val estimatedDurationSeconds: Int? = null,
    val scheduledDays: Set<Int> = emptySet(),
    /** 当日主要训练部位（大肌群自由组合，如 胸+腿）；仅作标记展示，不限制动作选择 */
    val focus: List<MajorGroup> = emptyList(),
    val isFavorite: Boolean = false,
    val exercises: List<PlanExerciseItem> = emptyList(),
    // 编辑页需要
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val totalSets: Int get() = exercises.sumOf { it.targetSets }
}

/**
 * 计划内动作的角色 —— 把"今天练什么"分成主次，而不是一串平铺的动作。
 *
 * 主攻（MAIN）：当天的主要训练量，最后 1~2 组要求练到推不动；
 * 复习（REVIEW）：给已练过的部位补容量/充血，不追求加重；
 * 顺带（ACCESSORY）：腿、核心这类附加项，主攻打完顺手带一下。
 *
 * 顺序仍由 [PlanExerciseItem.orderIndex] 决定，角色只是标签：
 * 训练页在角色变化处插分区标题，所以"主攻 → 复习 → 顺带"的物理顺序由用户自己排。
 */
@Serializable
enum class ExerciseRole {
    MAIN,
    REVIEW,
    ACCESSORY,
}

/** [roleBlocks] 的产物：一段角色相同的连续动作 */
data class RoleBlock<T>(val role: ExerciseRole, val items: List<T>)

/**
 * 把已排好序的动作按角色切成**连续块**，绝不重排顺序。
 *
 * 为什么不是 groupBy：用户排的顺序就是训练顺序，把"顺带"的动作挪上去凑成一块，
 * 会让他一进训练页发现顺序变了。角色交替出现（主攻→复习→主攻）时就切出多块，
 * 标题只描述它下面那一段，不假装整份计划只有三个板块。
 */
fun <T> List<T>.roleBlocks(roleOf: (T) -> ExerciseRole): List<RoleBlock<T>> {
    if (isEmpty()) return emptyList()
    val blocks = mutableListOf<RoleBlock<T>>()
    var start = 0
    for (index in 1..size) {
        if (index == size || roleOf(this[index]) != roleOf(this[start])) {
            blocks += RoleBlock(roleOf(this[start]), subList(start, index))
            start = index
        }
    }
    return blocks
}

/** 计划中的一个动作条目 */
@Serializable
data class PlanExerciseItem(
    val id: Long,
    val exercise: ExerciseSnapshot,
    val orderIndex: Double,
    val supersetTag: Int? = null,
    val targetSets: Int,
    val sets: List<PlannedSet> = emptyList(),
    val restSecondsOverride: Int? = null,
    val notes: String? = null,
    val mediaOverride: MediaRef? = null,
    /** 该动作在当天训练里的角色；旧数据一律视为主攻 */
    val role: ExerciseRole = ExerciseRole.MAIN,
)

/** 组级处方 */
@Serializable
data class PlannedSet(
    val id: Long = 0L,
    val setIndex: Int,
    val setType: SetType = SetType.NORMAL,
    val targetReps: String? = null,
    val targetWeightKg: Double? = null,
    val targetDurationSeconds: Int? = null,
    val targetRpe: Double? = null,
)

/** 计划预估时长区间 —— 给区间而非精确值，因为热身与找器械时间不可预测 */
@Serializable
data class DurationRange(
    val lowSeconds: Int,
    val highSeconds: Int,
)
