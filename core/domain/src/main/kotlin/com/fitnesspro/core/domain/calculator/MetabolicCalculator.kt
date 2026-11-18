package com.fitnesspro.core.domain.calculator

/**
 * 基础代谢（BMR）与每日总消耗（TDEE）。
 *
 * BMR 用 Mifflin-St Jeor 公式 —— 对现代人群比 Harris-Benedict 更准，且只需要
 * 体重 / 身高 / 年龄 / 性别四个易得输入：
 *   男：BMR = 10×体重kg + 6.25×身高cm − 5×年龄 + 5
 *   女：BMR = 10×体重kg + 6.25×身高cm − 5×年龄 − 161
 *
 * TDEE = BMR × 日常活动系数 **+ 当日训练消耗**。
 *
 * 注意：这里刻意使用 NEAT（非运动性日常活动）口径的系数，而不是常见的
 * 1.375/1.55 那一套"含运动"系数 —— 后者已经把训练算进去了，再叠加当天的
 * 训练卡路里就是重复计入（以前确实这么算，2 小时训练日会凭空多几百 kcal）。
 */
object MetabolicCalculator {

    enum class Gender { MALE, FEMALE }

    /** 日常活动系数：只描述训练之外的走动、通勤、家务，不含刻意训练 */
    enum class ActivityLevel(val factor: Double) {
        SEDENTARY(1.2),      // 久坐：办公室为主，日常几乎不走动
        LIGHT(1.3),          // 轻度：经常走动，但无体力工作
        MODERATE(1.4),       // 中度：日常走动较多 / 站立工作
        ACTIVE(1.5),         // 高度：体力工作、每天大量步数
        VERY_ACTIVE(1.6),    // 极高：重体力劳动
    }

    /** 基础代谢（kcal/天）。输入缺失或非法时返回 null（UI 显示引导而非编一个数） */
    fun bmr(
        weightKg: Double?,
        heightCm: Double?,
        age: Int?,
        gender: Gender?,
    ): Double? {
        val w = weightKg?.takeIf { it > 0 } ?: return null
        val h = heightCm?.takeIf { it > 0 } ?: return null
        val a = age?.takeIf { it in 10..100 } ?: return null
        val base = 10 * w + 6.25 * h - 5 * a
        return when (gender) {
            Gender.MALE -> base + 5
            Gender.FEMALE -> base - 161
            null -> null
        }
    }

    /** 每日总消耗 = BMR × 活动系数 */
    fun tdee(bmr: Double?, level: ActivityLevel?): Double? {
        if (bmr == null || level == null) return null
        return bmr * level.factor
    }

    /**
     * 热量差 = 摄入 − TDEE。正值 = 盈余（增肌方向），负值 = 缺口（减脂方向）。
     */
    fun surplusOrDeficit(intakeKcal: Double, tdee: Double?): Double? {
        if (tdee == null) return null
        return intakeKcal - tdee
    }
}
