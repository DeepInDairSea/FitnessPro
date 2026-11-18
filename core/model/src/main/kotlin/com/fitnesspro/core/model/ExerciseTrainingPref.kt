package com.fitnesspro.core.model

/**
 * 训练中「快速调整」记住的动作处方。
 *
 * 这是**用户级的下次默认值**，刻意独立于计划与动作库：
 *  - 不写 `plan_exercise` / `plan_set` —— 用户精心制定的计划原样保留
 *  - 不写 `exercise_definition` —— 动作库默认值原样保留（也不怕种子升级覆盖）
 *  - 不写历史 `workout_set` —— 已经完成的训练记录一概不动
 *
 * 下次开训练时若该动作有预设，用这里的组数 / 目标次数 / 组间休息覆盖本次生成的处方；
 * 清除预设即回到计划原设定。这样「一时兴起」和「以后都这样」可以一键切换，
 * 又不会把"改一次训练"变成"改了整个计划"。
 *
 * @param targetReps 目标次数文本，支持区间（如 "8-12"）；null = 不改，沿用原处方
 */
data class ExerciseTrainingPref(
    val targetSets: Int,
    val targetReps: String?,
    val restSeconds: Int,
) {
    companion object {
        const val MIN_SETS = 1
        const val MAX_SETS = 30
        const val MIN_REST = 0
        const val MAX_REST = 900
    }

    fun clamped() = copy(
        targetSets = targetSets.coerceIn(MIN_SETS, MAX_SETS),
        restSeconds = restSeconds.coerceIn(MIN_REST, MAX_REST),
    )
}
