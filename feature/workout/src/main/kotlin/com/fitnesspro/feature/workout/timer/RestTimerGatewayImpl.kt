package com.fitnesspro.feature.workout.timer

import android.content.Intent
import androidx.core.content.ContextCompat
import com.fitnesspro.core.domain.timer.RestTimerGateway
import com.fitnesspro.core.model.RestState
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 休息计时平台端口的实现。
 *
 * 职责分工（ADR-06 修订版）：
 *  - **显示**由通知承担，倒计时由 SystemUI 自绘，应用零后台刷新
 *  - **到点提醒**由**前台服务**承担：休息一开始就把 [RestAlarmSoundService] 拉起来，
 *    它自己等到 `endsAtEpochMs` 再发声。进程活着就一定响，不依赖任何系统调度器。
 *  - **进程被杀**时由 AlarmManager 一次性闹钟兜底（见 [RestAlarmScheduler]）
 *  - **正确性**由 :core:data 里持久化的 endsAtEpochMs 承担，与本类无关
 *
 * 为什么不再让 AlarmManager 独当一面：Android 12+ 的 `setAlarmClock` /
 * `setExactAndAllowWhileIdle` 都需要 `SCHEDULE_EXACT_ALARM`，而 Android 13 起该权限
 * 默认不授予、必须由用户手动去系统设置里开启。没开时调用直接抛 SecurityException，
 * 于是掉到非精确闹钟 —— Doze 下可能晚几分钟甚至完全不响。这正是用户说的
 * 「响铃不是每次都触发、经常有延迟」。服务常驻才是可靠解法。
 *
 * 因此本类中的所有操作都是"尽力而为"的副作用：即使全部失败，
 * 用户回到训练页看到的倒计时依然准确。
 */
@Singleton
class RestTimerGatewayImpl @Inject constructor(
    @ApplicationContext private val context: android.content.Context,
    private val notifier: RestTimerNotifier,
    private val alarmScheduler: RestAlarmScheduler,
    private val alertController: RestAlertController,
) : RestTimerGateway {

    override suspend fun start(state: RestState.Running) {
        notifier.showRunning(state)
        if (state.pausedRemainingMs == null) {
            scheduleService(state)
            // 兜底：进程被系统杀掉时，靠闹钟把广播送回来
            alarmScheduler.schedule(
                endsAtEpochMs = state.endsAtEpochMs,
                exerciseName = state.exerciseName,
                nextSetHint = state.nextSetHint,
            )
        } else {
            // 暂停状态下不应有活跃闹钟
            alarmScheduler.cancel()
            stopService()
        }
    }

    override suspend fun update(state: RestState.Running) {
        notifier.showRunning(state)
        if (state.pausedRemainingMs == null) {
            scheduleService(state)
            alarmScheduler.schedule(
                endsAtEpochMs = state.endsAtEpochMs,
                exerciseName = state.exerciseName,
                nextSetHint = state.nextSetHint,
            )
        } else {
            alarmScheduler.cancel()
            stopService()
        }
    }

    override suspend fun cancel() {
        // 跳过/暂停/结束休息时，上一轮到点提示不该继续响：
        // 统一停止入口同时收掉声音、震动、语音与训练页的悬浮按钮状态。
        alertController.stop()
        notifier.cancelRinging()
        alarmScheduler.cancel()
        notifier.cancelRunning()
        // 服务里的等待协程也要撤掉，否则它到点后还会响一次
        stopService()
    }

    override fun notifyFinished(token: Long, exerciseName: String, nextSetHint: String) {
        notifier.showFinished(exerciseName, nextSetHint)
    }

    /**
     * 把休息计时交给前台服务自己等到点。
     *
     * 起服务失败（后台启动限制、厂商 ROM 拦截）时静默降级：
     * AlarmManager 兜底仍然在，能响只是可能晚一点。
     */
    private fun scheduleService(state: RestState.Running) {
        val intent = Intent(context, RestAlarmSoundService::class.java).apply {
            action = RestAlarmSoundService.ACTION_SCHEDULE
            putExtra(RestTimerActions.EXTRA_ENDS_AT, state.endsAtEpochMs)
            putExtra(RestTimerActions.EXTRA_EXERCISE_NAME, state.exerciseName)
            putExtra(RestTimerActions.EXTRA_NEXT_SET_HINT, state.nextSetHint)
            putExtra(RestAlarmSoundService.EXTRA_TTS_TEXT, ttsTextOf(state))
        }
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { Timber.w(it, "启动休息计时服务失败，退回闹钟兜底") }
    }

    /** 语音播报文案与闹钟路径保持一致：说的是"下一组做什么" */
    private fun ttsTextOf(state: RestState.Running): String =
        if (state.nextSetHint.isNotBlank()) {
            context.getString(
                com.fitnesspro.feature.workout.R.string.rest_finished_tts,
                state.nextSetHint,
            )
        } else {
            context.getString(com.fitnesspro.feature.workout.R.string.rest_finished_title)
        }

    private fun stopService() {
        val intent = Intent(context, RestAlarmSoundService::class.java).apply {
            action = RestAlarmSoundService.ACTION_STOP
        }
        runCatching { context.startService(intent) }
            .onFailure { Timber.w(it, "停止休息计时服务失败") }
    }
}
