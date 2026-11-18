package com.fitnesspro.core.model

import kotlinx.serialization.Serializable

/**
 * 用户偏好。存储于 DataStore（非 Room），通过 Flow 暴露。
 * 全部字段都有默认值，保证首次启动可直接可用。
 */
@Serializable
data class UserSettings(
    // 单位
    val weightUnit: WeightUnit = WeightUnit.KG,
    val distanceUnit: DistanceUnit = DistanceUnit.KM,

    // 训练
    val defaultRestSeconds: Int = 90,
    val autoStartRestTimer: Boolean = true,
    val restSoundEnabled: Boolean = true,
    /**
     * 提示音来源，格式见 [RestSoundRef]；null = 系统默认闹铃音。
     * 支持手机自带铃声（content://）与本地 mp3/m4a/ogg/wav/flac 等常见音频。
     */
    val restSoundUri: String? = null,
    /** 铃声在设置页显示的名字（系统铃声标题或原文件名），仅用于展示 */
    val restSoundName: String? = null,
    /** 最长响铃秒数；0 = 一直响到手动停止。默认 30 秒（原来是硬编码 3 秒） */
    val restSoundDurationSeconds: Int = 30,
    /** 循环播放：默认开，短铃声会重复到时长用尽或用户点"停止响铃" */
    val restSoundLoopEnabled: Boolean = true,
    val restVibrationEnabled: Boolean = true,
    /** 休息结束的短句播报（老开关，只管"休息结束 / 下一组"这一句） */
    val restTtsEnabled: Boolean = false,

    // ---- 训练语音教练（voice coach）----
    /** 总开关：默认关，避免用户一进训练页就被突然出声吓到 */
    val voiceCoachEnabled: Boolean = false,
    /** 进入一个动作时播报：动作名、共几组、上次成绩 */
    val voiceCoachExerciseIntro: Boolean = true,
    /** 每组开始时播报"现在开始第 n 组" */
    val voiceCoachSetIntro: Boolean = true,
    /** 完成一组后播报"休息 x 秒" */
    val voiceCoachRestCue: Boolean = true,
    /** 播报时请求 AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK，压低背景音乐而不是盖过去 */
    val voiceCoachDuckMusic: Boolean = true,

    val keepScreenOnDuringWorkout: Boolean = true,
    val autoFillFromLastSession: Boolean = true,
    val weightStepKg: Double = 2.5,
    val showRpe: Boolean = false,
    val includeWarmupInVolume: Boolean = false,
    val oneRmFormula: OneRmFormula = OneRmFormula.AUTO,
    /** 卡路里估算口径：做功模式（默认）/ 整场模式 */
    val calorieEstimationMode: CalorieEstimationMode = CalorieEstimationMode.WORK,

    // 显示
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** 主题配色预设；自定义颜色非空时优先于预设的对应角色 */
    val themePreset: ThemePreset = ThemePreset.BENTO_SOFT,
    /** 自定义主题色（ARGB Long），null = 该角色跟随预设 */
    val customAppBarColor: Long? = null,
    val customAccentColor: Long? = null,
    val customContentColor: Long? = null,
    val customOtherColor: Long? = null,
    val customFontColor: Long? = null,
    val firstDayOfWeek: Int = 1, // 1 = 周一（ISO），7 = 周日
    val planSortOrder: PlanSortOrder = PlanSortOrder.RECENTLY_EDITED,
    /** 壁纸：复制到 filesDir 的文件名；null = 未设置 */
    val wallpaperUri: String? = null,
    /** 壁纸不透明度 0-1：值越小越透，内容区越容易被看见 */
    val wallpaperOpacity: Float = 0.35f,

    /** 分享卡片上的昵称：空 = 显示默认"健身者" */
    val nickname: String = "",
    /** 头像：复制到 filesDir 的文件名；null = 未设置（分享卡片用首字母圆标代替） */
    val avatarUri: String? = null,
    /** 首次分享时的"仅保存到本地"提示是否已确认 */
    val shareDisclaimerAcknowledged: Boolean = false,
    /** 卡片已保存过相册的训练会话 ID：用于"第 2 次只分享不重复保存"的跨会话持久判定 */
    val shareSavedSessionIds: Set<Long> = emptySet(),

    // 代谢档案（BMR/TDEE 计算；身高/体重取身体记录的最新值）
    /** 年龄（岁）；null = 未设置（BMR 显示引导而非编造数字） */
    val age: Int? = null,
    /** 性别：male / female / 未设置 */
    val gender: String? = null,
    /** 活动水平（MetabolicCalculator.ActivityLevel 枚举名），默认中度 */
    val activityLevel: String = "MODERATE",

    // 通知
    val workoutReminderEnabled: Boolean = false,
    val workoutReminderDays: Set<Int> = emptySet(),
    val workoutReminderHour: Int = 19,
    val workoutReminderMinute: Int = 0,
    val bodyWeightReminderEnabled: Boolean = false,
    val notificationPermissionAsked: Boolean = false,
    val notificationPermissionDeclined: Boolean = false,

    // 引导
    val onboardingCompleted: Boolean = false,
    val privacyAcceptedAt: Long? = null,

    // 其他
    val crashReportingEnabled: Boolean = false,
) {
    /** 生效的休息秒数优先级：组级 > 动作级 > 计划级 > 全局默认（本字段） */
    fun effectiveRestSeconds(override: Int?): Int =
        (override ?: defaultRestSeconds).coerceIn(0, 900)
}
