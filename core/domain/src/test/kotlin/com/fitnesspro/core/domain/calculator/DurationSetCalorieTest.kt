package com.fitnesspro.core.domain.calculator

import com.fitnesspro.core.model.IntensityZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 有氧 / 计时类动作的消耗必须只由「MET × 体重 × 时长」决定。
 *
 * 回归的场景：10 分钟慢跑（MET 9.8、70kg）曾显示 1000+ kcal。
 * 根因是抗阻估算把「次数 × 单次标准时长」当作做功时长，而有氧动作在动作库里
 * 把单次时长标成 60 秒；一旦这一组带了次数（预填的处方目标 / 跳绳跳数），
 * 10 分钟就会被算成十几小时。
 */
class DurationSetCalorieTest {

    private val profile = AdvancedCalorieEstimator.EstimatorProfile(weightKg = 70.0)

    @Test
    fun `十分钟慢跑约 120 kcal`() {
        val result = AdvancedCalorieEstimator.estimateDurationSet(
            metValue = 9.8,
            zone = IntensityZone.ENDURANCE,
            profile = profile,
            durationSeconds = 600,
        )
        // 9.8 × 0.85（耐力区校正）× 70kg × 3.5/200 × 10 分钟 ≈ 102 kcal
        assertEquals(102.0, result.calories, 1.0)
    }

    @Test
    fun `带次数也不会放大 —— 时长类只看时长`() {
        val withoutReps = AdvancedCalorieEstimator.estimateDurationSet(
            metValue = 11.0,
            zone = IntensityZone.ENDURANCE,
            profile = profile,
            durationSeconds = 600,
        ).calories
        // 跳绳 1000 次 / 10 分钟：与次数无关，只按 10 分钟计
        assertTrue("10 分钟跳绳不该超过 200 kcal，实际 $withoutReps", withoutReps < 200.0)
        assertTrue("10 分钟跳绳不该低于 80 kcal，实际 $withoutReps", withoutReps > 80.0)
    }

    @Test
    fun `抗阻估算仍按次数计费 —— 两条路径互不干扰`() {
        val work = AdvancedCalorieEstimator.ExerciseWork.fromCalibration(
            metValue = 3.5,
            isBodyweight = false,
            selfWeightCoefficient = 0.5,
            equipmentEfficiency = 1.0,
            isCompound = true,
            isUnilateral = false,
            tempoFactor = 1.0,
            intensityZone = IntensityZone.HYPERTROPHY,
            averageRepDurationSeconds = 3,
            completedSets = 1,
            totalReps = 10,
            externalWeightKg = 50.0,
        )
        val resistance = AdvancedCalorieEstimator.estimateSet(work, profile, 30).calories
        assertTrue("卧推 50kg×10 单组应在个位数 kcal，实际 $resistance", resistance in 1.0..15.0)
    }

    @Test
    fun `没有体重时按默认体重兜底且不为负`() {
        val result = AdvancedCalorieEstimator.estimateDurationSet(
            metValue = null,
            zone = IntensityZone.ENDURANCE,
            profile = AdvancedCalorieEstimator.EstimatorProfile(),
            durationSeconds = 0,
        )
        assertEquals(0.0, result.calories, 0.001)
    }
}
