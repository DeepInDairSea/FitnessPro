package com.fitnesspro.feature.workout.cardio

import com.fitnesspro.core.model.CardioActivity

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
