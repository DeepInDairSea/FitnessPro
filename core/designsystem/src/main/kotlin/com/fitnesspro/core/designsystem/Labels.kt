package com.fitnesspro.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.fitnesspro.core.common.text.UiText
import com.fitnesspro.core.designsystem.R
import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.core.model.CardioMeasurement
import com.fitnesspro.core.model.DataSource
import com.fitnesspro.core.model.Equipment
import com.fitnesspro.core.model.ExerciseRole
import com.fitnesspro.core.model.ExerciseType
import com.fitnesspro.core.model.MajorGroup
import com.fitnesspro.core.model.MuscleGroup
import com.fitnesspro.core.model.PrType
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.UnitConversion
import com.fitnesspro.core.model.WeightUnit
import com.fitnesspro.core.model.DistanceUnit
import com.fitnesspro.core.model.time.TimeProvider
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 枚举 → 字符串资源 的集中映射。
 *
 * 为什么不把 label 放进枚举：core:model 是纯 Kotlin JVM 模块，没有 Android 资源；
 * 而且文案属于表现层，混进领域模型会让"改文案"变成"改领域模型"。
 */
@StringRes
fun ExerciseType.labelRes(): Int = when (this) {
    ExerciseType.WEIGHT_REPS -> R.string.exercise_type_weight_reps
    ExerciseType.REPS_ONLY -> R.string.exercise_type_reps_only
    ExerciseType.REPS_COUNT -> R.string.exercise_type_reps_count
    ExerciseType.WEIGHT_TIME -> R.string.exercise_type_weight_time
    ExerciseType.TIME -> R.string.exercise_type_time
    ExerciseType.DISTANCE_TIME -> R.string.exercise_type_distance_time
    ExerciseType.REPS_TIME -> R.string.exercise_type_reps_time
    ExerciseType.WEIGHT_DISTANCE_TIME -> R.string.exercise_type_weight_distance_time
}

@StringRes
fun CardioActivity.labelRes(): Int = when (this) {
    CardioActivity.OUTDOOR_RUN -> R.string.cardio_outdoor_run
    CardioActivity.TREADMILL -> R.string.cardio_treadmill
    CardioActivity.WALKING -> R.string.cardio_walking
    CardioActivity.HIKING -> R.string.cardio_hiking
    CardioActivity.CYCLING -> R.string.cardio_cycling
    CardioActivity.ELLIPTICAL -> R.string.cardio_elliptical
    CardioActivity.ROWING -> R.string.cardio_rowing
    CardioActivity.JUMP_ROPE -> R.string.cardio_jump_rope
    CardioActivity.SWIMMING -> R.string.cardio_swimming
}

/**
 * 有氧计量维度的中文说明。
 *
 * 计划里填处方前要先知道这一格填什么：跳绳填跳数、跑步填时长，
 * 否则用户会把「30 分钟」填成「30 次」。
 */
@StringRes
fun CardioMeasurement.hintRes(): Int = when (this) {
    CardioMeasurement.DISTANCE -> R.string.cardio_measure_distance
    CardioMeasurement.REPS -> R.string.cardio_measure_reps
    CardioMeasurement.TIME -> R.string.cardio_measure_time
}

@StringRes
fun MuscleGroup.labelRes(): Int = when (this) {
    MuscleGroup.CHEST -> R.string.muscle_chest
    MuscleGroup.UPPER_CHEST -> R.string.muscle_upper_chest
    MuscleGroup.INNER_CHEST -> R.string.muscle_inner_chest
    MuscleGroup.LOWER_CHEST -> R.string.muscle_lower_chest
    MuscleGroup.BACK -> R.string.muscle_back
    MuscleGroup.UPPER_BACK -> R.string.muscle_upper_back
    MuscleGroup.LOWER_BACK -> R.string.muscle_lower_back
    MuscleGroup.LATS -> R.string.muscle_lats
    MuscleGroup.TRAPS -> R.string.muscle_traps
    MuscleGroup.SHOULDERS -> R.string.muscle_shoulders
    MuscleGroup.FRONT_DELT -> R.string.muscle_front_delt
    MuscleGroup.SIDE_DELT -> R.string.muscle_side_delt
    MuscleGroup.REAR_DELT -> R.string.muscle_rear_delt
    MuscleGroup.BICEPS -> R.string.muscle_biceps
    MuscleGroup.TRICEPS -> R.string.muscle_triceps
    MuscleGroup.FOREARMS -> R.string.muscle_forearms
    MuscleGroup.QUADS -> R.string.muscle_quads
    MuscleGroup.HAMSTRINGS -> R.string.muscle_hamstrings
    MuscleGroup.GLUTES -> R.string.muscle_glutes
    MuscleGroup.CALVES -> R.string.muscle_calves
    MuscleGroup.CORE -> R.string.muscle_core
    MuscleGroup.FULL_BODY -> R.string.muscle_full_body
    MuscleGroup.CARDIO -> R.string.muscle_cardio
    MuscleGroup.NECK -> R.string.muscle_neck
    MuscleGroup.OTHER -> R.string.muscle_other
}

/** 大肌群/类别标签：直接取枚举 displayName（中文名即显示名） */
fun MajorGroup.displayNameOf(): String = displayName

@StringRes
fun Equipment.labelRes(): Int = when (this) {
    Equipment.BARBELL -> R.string.equipment_barbell
    Equipment.DUMBBELL -> R.string.equipment_dumbbell
    Equipment.MACHINE -> R.string.equipment_machine
    Equipment.CABLE -> R.string.equipment_cable
    Equipment.SMITH -> R.string.equipment_smith
    Equipment.EZ_BAR -> R.string.equipment_ez_bar
    Equipment.BODYWEIGHT -> R.string.equipment_bodyweight
    Equipment.KETTLEBELL -> R.string.equipment_kettlebell
    Equipment.BAND -> R.string.equipment_band
    // 动作库 v2 新增器械
    Equipment.TRX -> R.string.equipment_trx
    Equipment.MEDICINE_BALL -> R.string.equipment_medicine_ball
    Equipment.BATTLE_ROPE -> R.string.equipment_battle_rope
    Equipment.OTHER -> R.string.equipment_other
}

@StringRes
fun SetType.labelRes(): Int = when (this) {
    SetType.NORMAL -> R.string.set_type_normal
    SetType.WARMUP -> R.string.set_type_warmup
    SetType.DROP -> R.string.set_type_drop
    SetType.FAILURE -> R.string.set_type_failure
    SetType.AMRAP -> R.string.set_type_amrap
}

@StringRes
fun ExerciseRole.labelRes(): Int = when (this) {
    ExerciseRole.MAIN -> R.string.exercise_role_main
    ExerciseRole.REVIEW -> R.string.exercise_role_review
    ExerciseRole.ACCESSORY -> R.string.exercise_role_accessory
}

/** 角色的一句话解释：编辑计划时告诉用户"主攻"到底要怎么练，而不只是一个标签 */
@StringRes
fun ExerciseRole.hintRes(): Int = when (this) {
    ExerciseRole.MAIN -> R.string.exercise_role_main_hint
    ExerciseRole.REVIEW -> R.string.exercise_role_review_hint
    ExerciseRole.ACCESSORY -> R.string.exercise_role_accessory_hint
}

@StringRes
fun PrType.labelRes(): Int = when (this) {
    PrType.MAX_WEIGHT -> R.string.pr_max_weight
    PrType.MAX_REPS -> R.string.pr_max_reps
    PrType.MAX_VOLUME_SET -> R.string.pr_max_volume_set
    PrType.MAX_E1RM -> R.string.pr_max_e1rm
    PrType.MAX_DISTANCE -> R.string.pr_max_distance
    PrType.MAX_DURATION -> R.string.pr_max_duration
    PrType.MAX_SPEED -> R.string.pr_max_speed
}

@StringRes
fun WeightUnit.labelRes(): Int =
    if (this == WeightUnit.KG) R.string.unit_kg else R.string.unit_lb

@StringRes
fun DistanceUnit.labelRes(): Int =
    if (this == DistanceUnit.KM) R.string.unit_km else R.string.unit_mi

/** 把 UiText 解析成实际字符串 —— 只允许在 Compose 层调用 */
@Composable
fun UiText.asString(): String = when (this) {
    is UiText.Resource -> if (args.isEmpty()) {
        stringResource(resId)
    } else {
        stringResource(resId, *args.toTypedArray())
    }
    is UiText.Plain -> value
}

@Composable
fun UiText?.asStringOrNull(): String? = this?.asString()

// ---------------------------------------------------------------------------
// 数值格式化
// ---------------------------------------------------------------------------

/**
 * 重量显示：整数不带小数点（60 而不是 60.0）；换算到 lb 时固定两位小数。
 * 具体规则收敛在 `UnitConversion`，UI 层与通知文案共用同一套口径。
 */
fun formatWeight(value: Double, unit: WeightUnit): String =
    "${UnitConversion.formatDisplayNumber(value, unit)} ${UnitConversion.symbol(unit)}"

fun formatWeightCompact(value: Double): String = UnitConversion.compact(value)

/** 单位符号：kg / lb。用于把写死 "kg" 的旧文案改成按当前单位渲染 */
fun weightUnitSymbol(unit: WeightUnit): String = UnitConversion.symbol(unit)

/** 已经是目标单位下的数值 → 数字部分（lb 两位小数） */
fun formatWeightNumber(valueInUnit: Double, unit: WeightUnit): String =
    UnitConversion.formatDisplayNumber(valueInUnit, unit)

/** 内部 kg 值 → 目标单位下的数字部分（50kg 在 lb 下是 "110.23"） */
fun formatWeightNumberFromKg(weightKg: Double, unit: WeightUnit): String =
    UnitConversion.formatFromKg(weightKg, unit)

/** 内部 kg 值 → "110.23 lb" / "50 kg" */
fun formatWeightFromKg(weightKg: Double, unit: WeightUnit): String =
    UnitConversion.formatWeightFromKg(weightKg, unit)

/** 时长：mm:ss，超过一小时显示 h:mm:ss */
fun formatDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val h = safe / 3600
    val m = (safe % 3600) / 60
    val s = safe % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, s)
    } else {
        "%02d:%02d".format(m, s)
    }
}

/**
 * 字节数 → 人类可读（B / KB / MB / GB）。
 * 与 formatVolume 分开：容量是"训练量"，字节是"存储占用"，两者混用会让文案读起来很怪
 * （"3.2 MB kg" 这种拼接错误就是这么来的）。
 */
fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes <= 0L -> "0 B"
        bytes < kb -> "$bytes B"
        bytes < mb -> "%.1f KB".format(bytes / kb)
        bytes < gb -> "%.1f MB".format(bytes / mb)
        else -> "%.2f GB".format(bytes / gb)
    }
}

/** 容量：大数值用 k 简写，避免列表里出现 12345.67 kg 这种噪音 */
fun formatVolume(volumeKg: Double): String = when {
    volumeKg >= 100_000 -> "%.0fk kg".format(volumeKg / 1000)
    volumeKg >= 10_000 -> "%.1fk kg".format(volumeKg / 1000)
    volumeKg % 1.0 == 0.0 -> "${volumeKg.toInt()} kg"
    else -> "%.1f kg".format(volumeKg)
}

/**
 * 相对时间："今天 / 昨天 / 3 天前 / 2026-08-01"。
 * 训练记录用相对时间更好理解 —— 用户关心的是"上次练是几天前"。
 */
fun formatRelativeDay(
    epochDay: Long,
    todayEpochDay: Long,
): String = when (val diff = todayEpochDay - epochDay) {
    0L -> "今天"
    1L -> "昨天"
    2L -> "前天"
    in 3L..30L -> "$diff 天前"
    else -> "更早"
}

fun formatDaysAgo(epochDay: Long, todayEpochDay: Long, time: TimeProvider): String =
    formatRelativeDay(epochDay, todayEpochDay).ifEmpty { "" }

/** 图表横轴日期格式：月/日。同一年内的趋势只需要这两个信息，写年份会把标签拉长到互相重叠 */
private val AXIS_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")

/**
 * 趋势图 X 轴标签：把 epochDay 序列压成最多 3 个「M/d」（首 / 中 / 末），
 * 直接喂给 [com.fitnesspro.core.designsystem.component.TrendLineChart] 的 `axisLabels`。
 *
 * 抽样在这里做而不是交给图表：图表宽度通常只有几百 dp，多于 3 个标签必然叠在一起，
 * 而且调用方本来就持有完整日期序列，可以只格式化需要画的那几个。
 */
fun axisDateLabels(epochDays: List<Long>): List<String> {
    if (epochDays.isEmpty()) return emptyList()
    val picked = if (epochDays.size > 3) {
        listOf(epochDays.first(), epochDays[epochDays.size / 2], epochDays.last())
    } else {
        epochDays
    }
    return picked.map { AXIS_DATE_FORMATTER.format(LocalDate.ofEpochDay(it)) }
}

/** 数据来源标签 */
fun DataSource.label(): String = when (this) {
    DataSource.MANUAL -> "手动录入"
    DataSource.HEALTH_CONNECT -> "健康数据同步"
}
