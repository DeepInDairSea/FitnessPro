package com.fitnesspro.core.model

/**
 * 卡路里估算口径。
 *
 * 两种口径都自洽，差在"组间休息算不算"：
 *  - [WORK]：只统计实际做功时间（次数 × 标准节奏，最多 +30 秒），组间休息不计。
 *    数字偏保守，适合看"这次训练到底做了多少功"，也不受"练得慢"影响。
 *  - [SESSION]：整场时长 × 抗阻训练 MET（含组间休息），数字接近手环/健身 App 的
 *    "总消耗"口径，但会随训练时长线性增长。
 */
enum class CalorieEstimationMode {
    WORK,
    SESSION,
    ;

    companion object {
        fun fromKey(key: String?): CalorieEstimationMode =
            entries.firstOrNull { it.name == key } ?: WORK
    }
}
