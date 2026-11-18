package com.fitnesspro.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 角色分块的语义：**不重排**，角色变化处才切块。
 *
 * 这条规则决定了计划页/训练页的分区标题，一旦退化成 groupBy，
 * 用户排好的动作顺序会在训练时被打乱 —— 所以单独锁住。
 */
class ExerciseRoleBlocksTest {

    private fun blocks(vararg roles: ExerciseRole) =
        roles.toList().roleBlocks { it }

    @Test
    fun `空列表没有块`() {
        assertEquals(emptyList<RoleBlock<ExerciseRole>>(), blocks())
    }

    @Test
    fun `单一角色只有一块且保持原顺序`() {
        val result = blocks(
            ExerciseRole.MAIN,
            ExerciseRole.MAIN,
            ExerciseRole.MAIN,
        )
        assertEquals(1, result.size)
        assertEquals(ExerciseRole.MAIN, result[0].role)
        assertEquals(
            listOf(ExerciseRole.MAIN, ExerciseRole.MAIN, ExerciseRole.MAIN),
            result[0].items,
        )
    }

    @Test
    fun `主攻 复习 顺带 切成三块`() {
        val result = blocks(
            ExerciseRole.MAIN,
            ExerciseRole.MAIN,
            ExerciseRole.REVIEW,
            ExerciseRole.ACCESSORY,
        )
        assertEquals(3, result.size)
        assertEquals(2, result[0].items.size)
        assertEquals(ExerciseRole.REVIEW, result[1].role)
        assertEquals(ExerciseRole.ACCESSORY, result[2].role)
    }

    @Test
    fun `角色交替出现时切出多块而不是合并`() {
        val result = blocks(
            ExerciseRole.MAIN,
            ExerciseRole.REVIEW,
            ExerciseRole.MAIN,
            ExerciseRole.ACCESSORY,
        )
        assertEquals(4, result.size)
        assertEquals(
            listOf(
                ExerciseRole.MAIN,
                ExerciseRole.REVIEW,
                ExerciseRole.MAIN,
                ExerciseRole.ACCESSORY,
            ),
            result.map { it.role },
        )
        // 顺序完全保留：块内的动作就是原始顺序，没有按角色重排
        assertEquals(
            listOf(ExerciseRole.MAIN, ExerciseRole.REVIEW, ExerciseRole.MAIN, ExerciseRole.ACCESSORY),
            result.flatMap { block -> block.items },
        )
    }
}
