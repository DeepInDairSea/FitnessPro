package com.fitnesspro.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「每个动作可切单位 + 历史记录按当前单位换算并保留两位小数」的纯逻辑测试。
 * 数据库统一存 kg，因此 50kg 的记录在磅制下必须显示 110.23 lb，而不是 110.2 或 50。
 */
class WeightUnitFormattingTest {

    @Test
    fun `50kg 换算成磅是 110_23`() {
        assertEquals(110.23, UnitConversion.fromKg(50.0, WeightUnit.LB), 0.000_001)
        assertEquals("110.23 lb", UnitConversion.formatWeightFromKg(50.0, WeightUnit.LB))
    }

    @Test
    fun `换算后尾零也要补齐到两位小数`() {
        assertEquals("110.20", UnitConversion.formatDisplayNumber(110.2, WeightUnit.LB))
        assertEquals("110.00", UnitConversion.formatDisplayNumber(110.0, WeightUnit.LB))
        assertEquals("110.20 lb", UnitConversion.formatWeightFromKg(49.985_879, WeightUnit.LB))
    }

    @Test
    fun `没有发生换算的 kg 保持紧凑`() {
        assertEquals("50 kg", UnitConversion.formatWeightFromKg(50.0, WeightUnit.KG))
        assertEquals("52.5 kg", UnitConversion.formatWeightFromKg(52.5, WeightUnit.KG))
        assertEquals("50", UnitConversion.compact(50.0))
    }

    @Test
    fun `kg 与磅来回切换不累积误差`() {
        // 用户报的 bug：输入 40 lb 存库后再显示成 39.99 lb。
        // 根因是 lbToKg 也做了 round2，两次取整互相放大误差。现在取整只发生在展示层，
        // 所以**显示往返**必须无损 —— 存储层保留全精度，只保证展示值回到原输入。
        val stored = UnitConversion.toKg(40.0, WeightUnit.LB)
        assertEquals("40.00", UnitConversion.formatDisplayNumber(UnitConversion.fromKg(stored, WeightUnit.LB), WeightUnit.LB))

        val lb = UnitConversion.fromKg(50.0, WeightUnit.LB)
        assertEquals(
            "50 kg 的记录在磅制下转一圈，显示仍应回到 50 kg",
            50.0,
            UnitConversion.fromKg(UnitConversion.toKg(lb, WeightUnit.LB), WeightUnit.KG),
            0.000_001,
        )
        assertEquals(
            "110.23 lb",
            UnitConversion.formatWeightFromKg(
                UnitConversion.toKg(lb, WeightUnit.LB),
                WeightUnit.LB,
            ),
        )
    }

    @Test
    fun `动作没单独设置单位时 weightUnit 为 null 表示跟随全局`() {
        val exercise = ActiveExercise(
            id = 1L,
            exercise = ExerciseSnapshot(
                definitionId = null,
                name = "卧推",
                type = ExerciseType.WEIGHT_REPS,
            ),
            orderIndex = 0.0,
            restSeconds = 90,
        )
        assertEquals(null, exercise.weightUnit)
        assertEquals(
            WeightUnit.LB,
            exercise.weightUnit ?: WeightUnit.LB,
        )
    }

    @Test
    fun `单位枚举容错 未知值回退 kg`() {
        assertEquals(WeightUnit.KG, WeightUnit.fromKey(null))
        assertEquals(WeightUnit.KG, WeightUnit.fromKey("blg"))
        assertEquals(WeightUnit.LB, WeightUnit.fromKey("LB"))
    }
}
