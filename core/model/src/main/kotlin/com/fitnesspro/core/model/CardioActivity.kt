package com.fitnesspro.core.model

import kotlinx.serialization.Serializable

/**
 * 有氧运动类型。
 *
 * 与 [ExerciseType] 正交：ExerciseType 决定「表单长什么样」（重量/次数/时长/距离），
 * CardioActivity 决定「怎么测」——要不要 GPS、要不要计步、速度合理上限是多少、
 * 没有 GPS 时用不用步幅估算。这样新增一种有氧不需要动表单枚举与容量计算。
 *
 * [maxPlausibleSpeedMps] 是**数据校准**的关键：GPS 漂移经常在瞬间给出 30~80 m/s
 * 的假位移，直接累加会把 5 公里跑成 8 公里。按运动类型的生理上限截断，
 * 比事后平滑更可靠（乐刻 / Keep / 步道乐跑都做这层 sanity check）。
 */
@Serializable
enum class CardioActivity(
    /**
     * 动作库里的中文动作名。
     *
     * 计划制定与训练中都要"选一种有氧"，而两处最终都要落到动作库里的那条记录上
     * （计划里的处方、训练里要填的字段都由动作的 type 决定）。把名字放在枚举里，
     * core:database 的动作种子直接引用它，两边就不可能对不上。
     */
    val seedName: String,
    /** 动作库里的搜索别名 */
    val aliases: List<String>,
    val usesGps: Boolean,
    val countsSteps: Boolean,
    val met: Double,
    val maxPlausibleSpeedMps: Double,
    /** 无 GPS 时按步数估距离的默认步幅（米）；null = 不做步幅估算 */
    val strideMeters: Double? = null,
) {
    OUTDOOR_RUN("户外跑步", listOf("跑步", "慢跑", "路跑"), true, true, 9.8, 8.0, 0.78),
    TREADMILL("跑步机", listOf("室内跑步", "跑步机跑步"), false, true, 9.8, 7.0, 0.78),
    WALKING("散步 / 快走", listOf("步行", "走路", "快走"), true, true, 3.8, 3.0, 0.68),
    HIKING("登山徒步", listOf("徒步", "爬山", "登山"), true, true, 6.0, 3.5, 0.65),
    CYCLING("骑行", listOf("自行车", "骑车", "单车"), true, false, 7.5, 22.0, null),
    ELLIPTICAL("椭圆机", listOf("椭圆仪"), false, true, 5.0, 5.0, 0.60),
    ROWING("划船机", listOf("划船", "划船器"), false, false, 7.0, 6.0, null),
    JUMP_ROPE("跳绳", listOf("跳绳运动", "skip rope"), false, true, 11.0, 5.0, null),
    SWIMMING("游泳", listOf("自由泳", "蛙泳", "仰泳"), false, false, 8.0, 3.0, null),
    ;

    /** 室内无 GPS 时是否允许用步数兜底估距离 */
    val usesStepFallback: Boolean get() = !usesGps && countsSteps && strideMeters != null

    /**
     * 这项运动**按什么计量**。以前全链路默认「距离」：跳绳显示 0.00 km、
     * 配速 /km、保存时只落一条时长，用户看到的就是「跳绳怎么能是距离」。
     *
     *  - [CardioMeasurement.DISTANCE]：GPS 实测或步幅估算，主指标 km，带配速/速度；
     *  - [CardioMeasurement.REPS]：跳绳，主指标跳数（由计步传感器估算），带频率；
     *  - [CardioMeasurement.TIME]：划船机/游泳本该按米，但当前没有可靠的采集源
     *    （无 GPS、无计步、无步幅），距离恒为 0，因此只报时长，避免展示假距离。
     */
    val measurement: CardioMeasurement
        get() = when (this) {
            JUMP_ROPE -> CardioMeasurement.REPS
            ROWING, SWIMMING -> CardioMeasurement.TIME
            else -> CardioMeasurement.DISTANCE
        }

    /**
     * 计划里的默认处方（一次训练量）。
     *
     * 有氧动作的处方格按 type 显示：距离类与计时类填**秒数**，次数类填**跳数**。
     * 这里给一个能直接开练的默认值，用户再按自己情况改。
     */
    val defaultPlanTarget: String
        get() = when (measurement) {
            CardioMeasurement.REPS -> "100"
            CardioMeasurement.DISTANCE -> "1800"
            CardioMeasurement.TIME -> "1200"
        }

    companion object {
        fun fromKey(key: String?): CardioActivity? =
            key?.let { k -> entries.firstOrNull { it.name == k } }
    }
}

/** 有氧运动的计量维度：决定 HUD 主指标、单位与保存时写入哪个成绩字段 */
@Serializable
enum class CardioMeasurement {
    /** 距离 + 时长（km、/km 配速、km/h） */
    DISTANCE,

    /** 次数 + 时长（跳数、次/分） */
    REPS,

    /** 仅时长（没有可信的距离/次数来源） */
    TIME,
    ;

    /** 对应的动作表单类型：动作库里的内置动作与历史记录都靠它决定显示哪些字段 */
    val exerciseType: ExerciseType
        get() = when (this) {
            DISTANCE -> ExerciseType.DISTANCE_TIME
            REPS -> ExerciseType.REPS_TIME
            TIME -> ExerciseType.TIME
        }
}
