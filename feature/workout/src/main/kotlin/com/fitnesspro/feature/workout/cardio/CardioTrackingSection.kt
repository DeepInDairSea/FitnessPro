package com.fitnesspro.feature.workout.cardio

import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.core.model.ExerciseType

/**
 * 按动作名猜一个默认有氧类型，让用户少点一次下拉。
 * 纯函数，便于单测；猜不中就退回户外跑（最常见、且 GPS 能力最全）。
 */
fun guessCardioActivity(name: String): CardioActivity = when {
    name.contains("骑") || name.contains("自行车") -> CardioActivity.CYCLING
    name.contains("跑步机") || name.contains("室内跑") -> CardioActivity.TREADMILL
    name.contains("散步") || name.contains("走") || name.contains("步行") -> CardioActivity.WALKING
    name.contains("徒步") || name.contains("登山") || name.contains("爬") -> CardioActivity.HIKING
    name.contains("椭圆") -> CardioActivity.ELLIPTICAL
    name.contains("划船") -> CardioActivity.ROWING
    name.contains("跳绳") -> CardioActivity.JUMP_ROPE
    name.contains("游泳") || name.contains("泳") -> CardioActivity.SWIMMING
    else -> CardioActivity.OUTDOOR_RUN
}

/**
 * 给动作库里的一个有氧动作挑采集档位（GPS / 计步 / 速度上限 / 计量维度）。
 *
 * 有氧清单现在来自**动作库**而不是写死的 9 条枚举，所以必须能处理用户自建的有氧动作：
 *  1. 名字与内置动作对得上（改名过、或就是内置的）→ 直接用它的档位；
 *  2. 对不上就按名字猜（[guessCardioActivity]）；
 *  3. 猜出来的档位与动作自己的**类型**冲突时，以动作为准换一个同计量的内置档位。
 *     否则会出现「库里是「仅时长」，采集端却按距离记」，保存时把 0 米写进库里。
 */
fun resolveCardioActivity(name: String, type: ExerciseType): CardioActivity {
    val exact = CardioActivity.entries.firstOrNull { it.seedName == name }
    if (exact != null && exact.measurement.exerciseType == type) return exact
    val guessed = exact ?: guessCardioActivity(name)
    if (guessed.measurement.exerciseType == type) return guessed
    return when (type) {
        ExerciseType.DISTANCE_TIME, ExerciseType.WEIGHT_DISTANCE_TIME -> CardioActivity.OUTDOOR_RUN
        ExerciseType.REPS_TIME -> CardioActivity.JUMP_ROPE
        // 计时类没有可靠的采集源（无 GPS / 无计步），按「仅时长」记
        else -> CardioActivity.SWIMMING
    }
}
