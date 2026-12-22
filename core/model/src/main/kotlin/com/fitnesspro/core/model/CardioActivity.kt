package com.fitnesspro.core.model

import kotlinx.serialization.Serializable

/**
 * 内置有氧运动清单（动作库种子的唯一来源）。
 *
 * 与 [ExerciseType] 正交：ExerciseType 决定「表单长什么样」（时长/距离/次数），
 * 本枚举决定「这条内置动作长什么样」——名字、别名、MET、计量维度与默认处方。
 * 有氧记录与普通动作走同一套"完成一组"表单，不做实时采集与消耗估算
 * （消耗取决于体重、肌肉量、体脂与配速，一个 MET 档位套所有人必然错得离谱）。
 */
@Serializable
enum class CardioActivity(
    /**
     * 动作库里的中文动作名。
     *
     * 计划与训练两处最终都要落到动作库里的那条记录上（处方、表单字段都由
     * 动作的 type 决定）。把名字放在枚举里，core:database 的动作种子直接
     * 引用它，两边就不可能对不上。
     */
    val seedName: String,
    /** 动作库里的搜索别名 */
    val aliases: List<String>,
    /** 器械（Equipment 枚举名）：跑步机/椭圆机/划船机/爬楼机/动感单车是固定器械 */
    val equipment: Equipment,
    /** 细分肌群（ExerciseTaxonomy 里 MajorGroup.CARDIO 下的合法值） */
    val subGroup: String,
    val met: Double,
    /**
     * 这项运动**按什么计量**。以前全链路默认「距离」：跳绳显示 0.00 km、
     * 配速 /km、保存时只落一条时长，用户看到的就是「跳绳怎么能是距离」。
     *
     *  - [CardioMeasurement.DISTANCE]：主指标 km（跑步/骑行类，器械面板上能读到距离）；
     *  - [CardioMeasurement.REPS]：跳数（跳绳）或次数（波比跳）；
     *  - [CardioMeasurement.TIME]：没有可靠的距离/次数来源，只记时长。
     */
    val measurement: CardioMeasurement,
) {
    OUTDOOR_RUN("户外跑步", listOf("跑步", "慢跑", "路跑"), Equipment.BODYWEIGHT, "全身", 9.8, CardioMeasurement.DISTANCE),
    TREADMILL("跑步机", listOf("室内跑步", "跑步机跑步"), Equipment.MACHINE, "下肢", 9.8, CardioMeasurement.DISTANCE),
    WALKING("散步 / 快走", listOf("步行", "走路", "快走"), Equipment.BODYWEIGHT, "全身", 3.8, CardioMeasurement.DISTANCE),
    HIKING("登山徒步", listOf("徒步", "爬山", "登山"), Equipment.BODYWEIGHT, "全身", 6.0, CardioMeasurement.DISTANCE),
    CYCLING("骑行", listOf("自行车", "骑车", "单车"), Equipment.OTHER, "下肢", 7.5, CardioMeasurement.DISTANCE),
    ELLIPTICAL("椭圆机", listOf("椭圆仪"), Equipment.MACHINE, "全身", 5.0, CardioMeasurement.DISTANCE),
    ROWING("划船机", listOf("划船", "划船器"), Equipment.MACHINE, "全身", 7.0, CardioMeasurement.TIME),
    JUMP_ROPE("跳绳", listOf("跳绳运动", "skip rope"), Equipment.OTHER, "全身", 11.0, CardioMeasurement.REPS),
    SWIMMING("游泳", listOf("自由泳", "蛙泳", "仰泳"), Equipment.OTHER, "全身", 8.0, CardioMeasurement.TIME),
    STAIR_CLIMB("爬楼梯", listOf("爬楼", "登楼梯", "楼梯"), Equipment.BODYWEIGHT, "下肢", 8.0, CardioMeasurement.TIME),
    STAIR_MACHINE("爬楼机", listOf("台阶机", "登山机", "楼梯机"), Equipment.MACHINE, "下肢", 9.0, CardioMeasurement.TIME),
    INDOOR_BIKE("动感单车", listOf("动感自行车", "室内单车", "单车课"), Equipment.MACHINE, "下肢", 8.5, CardioMeasurement.DISTANCE),
    AEROBICS("有氧操", listOf("跳操", "健身操", "有氧舞蹈", "操课"), Equipment.BODYWEIGHT, "全身", 7.0, CardioMeasurement.TIME),
    BURPEE("波比跳", listOf("立卧撑", "burpee"), Equipment.BODYWEIGHT, "全身", 8.0, CardioMeasurement.REPS),
    HIGH_KNEES("高抬腿", listOf("原地高抬腿"), Equipment.BODYWEIGHT, "全身", 8.0, CardioMeasurement.TIME),
    ;

    /**
     * 计划里的默认处方（一次训练量）。
     *
     * 有氧动作的处方格按 type 显示：距离类与计时类填**秒数**，次数类填**次数**。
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

/** 有氧运动的计量维度：决定表单显示哪些字段与保存时写入哪个成绩字段 */
@Serializable
enum class CardioMeasurement {
    /** 距离 + 时长（km） */
    DISTANCE,

    /** 次数 + 时长（跳数/个数、次/分） */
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
