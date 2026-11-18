package com.fitnesspro.feature.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 训练页自动跳转：把 rows 子列表下标换算成 LazyColumn 全局下标。
 *
 * 之前直接 `animateScrollToItem(rows.indexOfFirst{...})`，漏算了列表前面固定插入的
 * header / focus-banner，滚到的是上一个动作 —— 用户看到的正是
 * "只是下一个动作自动展开了，并没有跳转"。
 */
class WorkoutScrollTargetTest {

    @Test
    fun `普通模式前面有一个 header`() {
        assertEquals(1, workoutScrollTarget(0, isFocused = false))
        assertEquals(4, workoutScrollTarget(3, isFocused = false))
    }

    @Test
    fun `专注模式前面有 header 与 focus-banner 两个固定 item`() {
        assertEquals(2, workoutScrollTarget(0, isFocused = true))
        assertEquals(3, workoutScrollTarget(1, isFocused = true))
    }

    @Test
    fun `当前动作不在 rows 里时返回 -1 而不是滚到 0`() {
        assertEquals(-1, workoutScrollTarget(-1, isFocused = false))
        assertEquals(-1, workoutScrollTarget(-1, isFocused = true))
    }

    @Test
    fun `首个动作也必须滚动 不能被 target 大于 0 的条件短路`() {
        // 旧代码 `if (target > 0)` 会把第一个动作当成 0 而跳过；
        // 换算后即便是第一行，全局下标也 > 0，条件仍然成立
        assertTrue(workoutScrollTarget(0, isFocused = false) > 0)
        assertTrue(workoutScrollTarget(0, isFocused = true) > 0)
    }
}
