package com.fitnesspro.feature.workout.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 休息到点闹钟。
 *
 * **唯一时间源**是 `workout_session_state.restTimerEndsAtEpochMs` —— 即「当前训练里
 * 上一组完成时、按那个动作自己的 restSeconds 算出来的绝对结束时刻」。
 * 本类只接收 [schedule] 的 `endsAtEpochMs`，**绝不**用
 * `System.currentTimeMillis() + plannedSeconds * 1000` 之类的相对时间重算：
 * 那样每次重新注册都会把终点往后推，正是「倒计时走完了才响 / 响得不及时」的根因。
 *
 * **优先 `setAlarmClock()`**：它是系统认可的「用户可见闹钟」，Doze 下也按点唤醒，
 * 且不需要 SCHEDULE_EXACT_ALARM 权限。
 *
 * 之前把 `setExactAndAllowWhileIdle()` 放在首位是「经常有延迟」的根因：
 * 该方法在设备进入 idle / 低电模式后会被系统**按应用限流**（同一应用每分钟最多
 * 一次，甚至被推迟到下一个维护窗口），而且不会抛任何异常 —— 代码看起来注册成功，
 * 实际到点要晚几十秒到几分钟。组间休息 90 秒、连续训练时尤其容易撞上这个限流。
 * 现在只在 setAlarmClock 被 ROM 拒绝时才退到精确闹钟，最后才是非精确兜底。
 */
@Singleton
class RestAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val actions: RestTimerActions,
) {

    fun schedule(endsAtEpochMs: Long, exerciseName: String, nextSetHint: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = buildPendingIntent(endsAtEpochMs, exerciseName, nextSetHint)
        // 1) setAlarmClock：不受 Doze 的 exact-alarm 限流，厂商 ROM 也给它最高优先级
        val viaAlarmClock = runCatching {
            setAlarmClock(alarmManager, endsAtEpochMs, pendingIntent)
            true
        }.onFailure {
            Timber.w(it, "setAlarmClock 被拒绝，回退到精确闹钟")
        }.getOrDefault(false)
        if (viaAlarmClock) return

        // 2) 精确闹钟兜底：只在 setAlarmClock 不可用、且系统允许精确闹钟时用
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        if (canExact) {
            val exact = runCatching {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    endsAtEpochMs,
                    pendingIntent,
                )
                true
            }.onFailure {
                Timber.w(it, "注册精确休息闹钟失败")
            }.getOrDefault(false)
            if (exact) return
        }

        // 3) 最后才是非精确闹钟：可能延迟，但总比完全不响好
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                endsAtEpochMs,
                pendingIntent,
            )
        }.onFailure { Timber.w(it, "注册休息闹钟失败") }
    }

    private fun setAlarmClock(
        alarmManager: AlarmManager,
        endsAtEpochMs: Long,
        pendingIntent: PendingIntent,
    ) {
        // showIntent 不能传 null：部分厂商 ROM 依赖它判断"这是用户可见闹钟"，
        // null 时会被降级成普通非精确闹钟，到点延迟数分钟。
        alarmManager.setAlarmClock(
            AlarmManager.AlarmClockInfo(endsAtEpochMs, actions.openWorkoutIntent()),
            pendingIntent,
        )
    }

    /**
     * 取消闹钟。
     *
     * 这里**绝不能**用 `buildPendingIntent(0L, "", "")` + FLAG_UPDATE_CURRENT：
     * `Intent.filterEquals()` 忽略 extras，那样会命中同一个 PendingIntentRecord
     * 并把 `EXTRA_ENDS_AT` 覆写成 0。厂商 ROM 里已排队的闹钟仍会带着这个被改坏的
     * token 投递，到点后幂等校验失败 → 静默丢弃 → 「倒计时结束不响铃」。
     *
     * 改成 FLAG_NO_CREATE 只取回已存在的记录再取消，取不到就什么都不做。
     */
    fun cancel() {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            val existing = PendingIntent.getBroadcast(
                context,
                RestTimerActions.REQUEST_REST_ALARM,
                baseIntent(),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (existing != null) alarmManager.cancel(existing)
        }.onFailure { Timber.w(it, "取消休息闹钟失败") }
    }

    /** 与 [buildPendingIntent] 同 action / 同类名；filterEquals 忽略 extras，可用于取回记录 */
    private fun baseIntent(): Intent =
        Intent(context, RestAlarmReceiver::class.java)
            .setAction(RestTimerActions.ACTION_FINISHED)

    private fun buildPendingIntent(
        endsAtEpochMs: Long,
        exerciseName: String,
        nextSetHint: String,
    ): PendingIntent {
        val intent = Intent(context, RestAlarmReceiver::class.java).apply {
            action = RestTimerActions.ACTION_FINISHED
            putExtra(RestTimerActions.EXTRA_ENDS_AT, endsAtEpochMs)
            putExtra(RestTimerActions.EXTRA_EXERCISE_NAME, exerciseName)
            putExtra(RestTimerActions.EXTRA_NEXT_SET_HINT, nextSetHint)
        }
        return PendingIntent.getBroadcast(
            context,
            RestTimerActions.REQUEST_REST_ALARM,
            intent,
            // FLAG_UPDATE_CURRENT 保证多次注册是覆盖而不是堆积；FLAG_IMMUTABLE 是 API 31+ 的强制要求
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
