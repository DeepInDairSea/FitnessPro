package com.fitnesspro.feature.workout.timer

import com.fitnesspro.core.data.workout.WorkoutSessionManager
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 休息闹钟的「以 DB 为准」恢复器。
 *
 * 之前 DB 里的 `restTimerEndsAtEpochMs` 只被当成闹钟到点时的**校验 token**：
 * 一旦不相等就静默丢弃，而且全项目没有任何「从 DB 读结束时刻 → 重新排闹钟」的路径。
 * 于是闹钟被厂商 ROM 清掉、精确闹钟权限被收回、进程被强停、设置开关变化、
 * 或是别的会话调了一次 `cancel()`，这一轮的提醒就永久消失了 —— 表现就是
 * 「倒计时结束不响铃」，要等下一次完成一组才重新有闹钟，即「响但不及时」。
 *
 * 现在凡是「系统状态可能变、DB 里的休息却没变」的时机，都调用 [rescheduleFromDb]
 * 把闹钟重新注册到**上一组完成时写入的那个绝对时刻**，绝不重算时间：
 *  - 应用冷启动（[com.fitnesspro.FitnessProApplication]）
 *  - 进入训练页 / 训练设置发生变化（WorkoutViewModel）
 *  - 设备重启后（BootCompletedReceiver）
 *  - 闹钟到点但 DB 显示「还没到点」（旧闹钟被提前投递）
 */
@Singleton
class RestAlarmRecovery @Inject constructor(
    private val sessionManager: WorkoutSessionManager,
    private val alarmScheduler: RestAlarmScheduler,
) {

    /**
     * 按 DB 里持久化的结束时刻重排闹钟。幂等，可安全频繁调用。
     *
     * 已过期 / 已暂停 / 没有活跃休息时什么都不做：
     * 过期的情况交给训练页的「休息已结束」提示，不在用户几小时后打开 App 时突然补响；
     * 也不能在这里 cancel()，否则用户回到 App 时正在响的铃声会被掐掉。
     */
    suspend fun rescheduleFromDb() {
        val snapshot = runCatching { sessionManager.activeRestSnapshot() }
            .onFailure { Timber.w(it, "读取活跃休息状态失败，跳过闹钟重排") }
            .getOrNull() ?: return

        if (snapshot.pausedRemainingMs != null) return
        val endsAt = snapshot.endsAtEpochMs ?: return
        if (endsAt <= System.currentTimeMillis()) return

        alarmScheduler.schedule(
            endsAtEpochMs = endsAt,
            exerciseName = snapshot.exerciseName,
            nextSetHint = snapshot.nextSetHint,
        )
    }
}
