package com.fitnesspro.core.model

import java.util.Locale

/**
 * 单位换算。
 *
 * 设计约定（ADR-03）：数据库内部**一律以 kg 存储**，保留 2 位小数；
 * 用户输入的原始值另存 displayWeight / displayUnit，避免单位切换后原值丢失。
 */
object UnitConversion {

    private const val KG_PER_LB = 0.45359237
    private const val KM_PER_MILE = 1.609344

    /**
     * 用户输入磅 → 内部 kg。
     *
     * **这里刻意不做 round2**。以前存 40 lb 会先四舍五入成 18.14 kg，
     * 显示时再 ×2.20462 又变成 39.99 lb —— 用户输入 40 看到的却是 39.99，
     * 就像"系统偷偷改了数"。根因是 round-to-round 的两次取整互相放大误差：
     * 18.14 与真实值 18.1436948 差 0.0037 kg，映射回磅恰好是 0.01 lb 的可见跳变。
     *
     * 内部保留全精度，取整只发生在**展示层**（fromKg / formatFromKg）：
     * lb 往返无损（40 → 18.1436948 → 40.00），kg 侧显示时 round2 为 18.14。
     */
    fun lbToKg(lb: Double): Double = lb * KG_PER_LB

    fun kgToLb(kg: Double): Double = round2(kg / KG_PER_LB)

    /** 用户输入 → 内部 kg */
    fun toKg(value: Double, unit: WeightUnit): Double =
        if (unit == WeightUnit.KG) round2(value) else lbToKg(value)

    /** 内部 kg → 展示值 */
    fun fromKg(kg: Double, unit: WeightUnit): Double =
        if (unit == WeightUnit.KG) round2(kg) else kgToLb(kg)

    /** 按单位取默认步进：kg 用 2.5，lb 用 5 */
    fun defaultWeightStep(unit: WeightUnit): Double =
        if (unit == WeightUnit.KG) 2.5 else 5.0

    fun metersToDisplay(meters: Double, unit: DistanceUnit): Double =
        if (unit == DistanceUnit.KM) round2(meters / 1000.0) else round2(meters / KM_PER_MILE / 1000.0)

    fun displayToMeters(value: Double, unit: DistanceUnit): Double =
        if (unit == DistanceUnit.KM) round2(value * 1000.0)
        else round2(value * KM_PER_MILE * 1000.0)

    fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0

    /** 四舍五入到指定步进（用于百分比换算与建议重量） */
    fun roundToStep(value: Double, step: Double): Double =
        if (step <= 0.0) value else Math.round(value / step) * step

    // ------------------------------------------------------------------
    // 重量展示格式化
    //
    // 放在 :core:model 而不是 :core:designsystem：休息通知的文案在 :core:data
    // 里生成，那边不能反向依赖 UI 模块；纯字符串格式化也与界面无关。
    //
    // 规则：**发生 kg↔lb 换算时固定保留两位小数**（50 kg → "110.23"），
    // kg 原值保持紧凑（"50"）。换算本身已在 fromKg 里 round2 过，
    // 这里再用 "%.2f" 只是把 110.20 这种被 Double.toString() 吞掉的尾零补回来。
    // ------------------------------------------------------------------

    fun symbol(unit: WeightUnit): String = if (unit == WeightUnit.KG) "kg" else "lb"

    /** 紧凑数字：整数不带小数点（60 而不是 60.0） */
    fun compact(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

    /** [valueInUnit] 已经是目标单位下的数值 */
    fun formatDisplayNumber(valueInUnit: Double, unit: WeightUnit): String =
        if (unit == WeightUnit.LB) {
            String.format(Locale.US, "%.2f", round2(valueInUnit))
        } else {
            compact(valueInUnit)
        }

    /** 把内部 kg 值换算到目标单位并格式化数字部分 */
    fun formatFromKg(weightKg: Double, unit: WeightUnit): String =
        formatDisplayNumber(fromKg(weightKg, unit), unit)

    /** 数字 + 单位后缀，例如 "110.23 lb" / "50 kg" */
    fun formatWeightFromKg(weightKg: Double, unit: WeightUnit): String =
        "${formatFromKg(weightKg, unit)} ${symbol(unit)}"
}
