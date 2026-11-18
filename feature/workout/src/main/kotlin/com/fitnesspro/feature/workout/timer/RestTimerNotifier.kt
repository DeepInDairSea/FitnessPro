package com.fitnesspro.feature.workout.timer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fitnesspro.core.model.RestState
import com.fitnesspro.feature.workout.R
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 休息计时的通知。
 *
 * 核心技巧：`setUsesChronometer(true)` + `setChronometerCountDown(true)` + `setWhen(endsAt)`
 * 让 **SystemUI 自己每秒重绘倒计时**，应用不需要常驻进程、不需要每秒刷新通知。
 * 这是"倒计时期间零前台服务"能成立的关键（ADR-06）。
 *
 * 到点之后的**响铃**另有一个短命前台服务（见 `RestAlarmSoundService`）：它只在铃声播放期间存在，
 * 不是常驻计时服务。倒计时本身依旧完全由 SystemUI 绘制。
 */
@Singleton
class RestTimerNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val actions: RestTimerActions,
    private val alertController: RestAlertController,
) {

    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RUNNING,
                context.getString(R.string.channel_rest_running_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.channel_rest_running_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
        )

        // 结束渠道升级为 v2（静音）：提示音与振动由 RestAlarmReceiver 显式负责 ——
        // 渠道声音只在首次创建时注册，之后设置开关改不动它，且部分厂商 ROM 会静默渠道提示音。
        // IMPORTANCE_HIGH 保留：横幅弹出（heads-up）由重要级决定，与是否有声音无关。
        // 旧渠道直接删除，避免用户在系统设置里看到两个"组间休息结束"。
        nm.deleteNotificationChannel(LEGACY_CHANNEL_FINISHED)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_FINISHED,
                context.getString(R.string.channel_rest_finished_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_rest_finished_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
        )

        // 响铃期间的常驻通知（前台服务用）。必须静音：声音由 AlarmSoundPlayer 显式播放，
        // 渠道声音只在创建时注册一次，之后用户换铃声改不动它。
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RINGING,
                context.getString(R.string.channel_rest_ringing_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_rest_ringing_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REMINDER,
                context.getString(R.string.channel_reminder_name),
                // HIGH：训练提醒需要横幅弹出（heads-up）—— 吉祥物被压成一条静默通知就没有存在感了
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_reminder_desc)
                enableVibration(true)
            }
        )

        // 以下四个渠道补齐 PRD §2.10 的七渠道清单（PR / 久未训练 / 体重记录提醒 / 媒体清理建议）。
        // 渠道在此统一注册，保证用户在系统设置里能看到并单独控制通知开关。
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PR,
                context.getString(R.string.channel_pr_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_pr_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_INACTIVITY,
                context.getString(R.string.channel_inactivity_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_inactivity_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BODY_REMINDER,
                context.getString(R.string.channel_body_reminder_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_body_reminder_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MEDIA_CLEANUP,
                context.getString(R.string.channel_media_cleanup_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.channel_media_cleanup_desc)
                setShowBadge(false)
            }
        )
    }

    fun showRunning(state: RestState.Running) {
        // 新一轮休息开始时先收掉上一轮的"休息结束"通知：
        // 否则状态栏会同时挂着一条旧的结束提示和一条新的倒计时
        runCatching { manager.cancel(NOTIFICATION_ID_FINISHED) }
        // 用户在结束通知上点"+30 秒"重新进入休息时，上一轮铃声/震动/语音都要停，
        // 训练页的"停止"悬浮按钮也必须跟着隐藏 —— 统一走状态控制器。
        alertController.stop()
        val notification = buildRunning(state)
        notifySafely(NOTIFICATION_ID_RUNNING, notification)
    }

    fun showFinished(exerciseName: String, nextSetHint: String) {
        cancelRunning()
        val text = if (nextSetHint.isNotBlank()) {
            context.getString(R.string.rest_finished_next_set_hint, nextSetHint)
        } else {
            exerciseName
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_FINISHED)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.rest_finished_title))
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(actions.openWorkoutIntent())
            .addAction(0, context.getString(R.string.rest_stop_sound), actions.stopSoundIntent())
            .addAction(0, context.getString(R.string.rest_add_30s), actions.extendIntent())
            .build()
        notifySafely(NOTIFICATION_ID_FINISHED, notification)
    }

    /**
     * 前台服务在响铃期间挂的常驻通知：整条通知和按钮都是"停止响铃"。
     * 用独立 ID，撤掉它时不会连带清掉"休息结束 / 下一组"那条信息。
     */
    fun buildRingingNotification(): Notification {
        ensureChannels()
        val stop = actions.stopSoundIntent()
        return NotificationCompat.Builder(context, CHANNEL_RINGING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.rest_ringing_title))
            .setContentText(context.getString(R.string.rest_ringing_text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setContentIntent(stop)
            .addAction(0, context.getString(R.string.rest_stop_sound), stop)
            .build()
    }

    fun cancelRinging() = runCatching { manager.cancel(NOTIFICATION_ID_RINGING) }

    fun cancelRunning() = runCatching { manager.cancel(NOTIFICATION_ID_RUNNING) }

    fun cancelAll() {
        alertController.stop()
        runCatching {
            manager.cancel(NOTIFICATION_ID_RUNNING)
            manager.cancel(NOTIFICATION_ID_FINISHED)
            manager.cancel(NOTIFICATION_ID_RINGING)
        }
    }

    /**
     * 休息倒计时通知。
     *
     * 公开出来是为了让前台服务用同一份通知挂 `startForeground`：
     * 通知 id 相同 → 前台通知直接替换普通通知，状态栏里仍然只有一条。
     */
    fun buildRunning(state: RestState.Running): Notification {
        val isRunning = !state.isPaused
        // 通知正文只构建一次、之后不会每秒重发，所以只能写**固定**信息。
        // 之前写"剩余 1:30"用的是初始总时长，用户息屏回来看到的还是 1:30，
        // 而顶部 Chronometer 已经是 00:18，两条数字对不上，看起来像计时器坏了。
        val totalSeconds = state.plannedSeconds.coerceAtLeast(1)
        val builder = NotificationCompat.Builder(context, CHANNEL_RUNNING)
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle(context.getString(R.string.rest_timer_title))
            .setContentText(
                if (isRunning) {
                    context.getString(
                        R.string.rest_timer_total_format,
                        totalSeconds / 60,
                        totalSeconds % 60,
                    )
                } else {
                    context.getString(R.string.rest_timer_paused)
                }
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setContentIntent(actions.openWorkoutIntent())
            .addAction(0, context.getString(R.string.rest_skip), actions.skipIntent())
            .addAction(0, context.getString(R.string.rest_add_30s), actions.extendIntent())

        if (isRunning) {
            // 系统自绘倒计时：应用无需后台刷新
            builder.setWhen(state.endsAtEpochMs)
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(true)
            // Chronometer 越过 0 会继续显示负数。闹钟若被厂商省电策略延迟、或进程已被杀，
            // 没有谁能按时来撤通知 —— 交给 SystemUI 自己到点撤销（API 26+，本项目 minSdk 26）。
            // 留 300ms 余量，避免结束通知还没发出来就先闪一下空白。
            val remainingMs = (state.endsAtEpochMs - System.currentTimeMillis()).coerceAtLeast(0L)
            builder.setTimeoutAfter(remainingMs + 300L)
            builder.addAction(
                0,
                context.getString(R.string.rest_pause),
                actions.pauseIntent(),
            )
        } else {
            builder.setShowWhen(false)
            builder.addAction(
                0,
                context.getString(R.string.rest_resume),
                actions.pauseIntent(),
            )
        }

        return builder.build()
    }

    /**
     * 通知权限可能被拒绝。这里必须吞掉 SecurityException：
     * 没有通知权限时，应用内倒计时与提示音仍然照常工作（PRD FR-12 的降级要求）。
     */
    private fun notifySafely(id: Int, notification: Notification) {
        if (!manager.areNotificationsEnabled()) {
            Timber.w("通知权限未授予，跳过休息通知 id=%d", id)
            return
        }
        runCatching { manager.notify(id, notification) }
            .onFailure { Timber.w(it, "发布休息通知失败 id=%d", id) }
    }

    companion object {
        const val CHANNEL_RUNNING = "rest_running"

        /** v2：改为静音渠道前的旧 ID，启动时删除 */
        const val LEGACY_CHANNEL_FINISHED = "rest_finished"
        const val CHANNEL_FINISHED = "rest_finished_v2"

        /** 响铃期间前台服务的常驻通知渠道 */
        const val CHANNEL_RINGING = "rest_alarm_ringing"

        /** 训练提醒（每日计划提醒） */
        const val CHANNEL_REMINDER = "workout_reminder"
        const val CHANNEL_PR = "pr_achievement"
        const val CHANNEL_INACTIVITY = "inactivity_reminder"
        const val CHANNEL_BODY_REMINDER = "body_reminder"
        const val CHANNEL_MEDIA_CLEANUP = "media_cleanup"
        const val NOTIFICATION_ID_RUNNING = 1001
        const val NOTIFICATION_ID_FINISHED = 1002
        const val NOTIFICATION_ID_RINGING = 1003
    }
}

/**
 * 通知上的三个按钮对应的 PendingIntent。
 *
 * 全部指向 RestAlarmReceiver（普通广播接收器）而不是前台服务 —— 这正是 ADR-06
 * "零前台服务"的落地方式：跳过/延长/暂停都不需要启动任何 Service。
 */
@Singleton
class RestTimerActions @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun skipIntent() = broadcast(ACTION_SKIP)
    fun extendIntent() = broadcast(ACTION_EXTEND)
    fun pauseIntent() = broadcast(ACTION_PAUSE)
    /** 停止响铃：走广播，前台服务与"广播内兜底播放"两条路径都能被同一个单例播放器掐断 */
    fun stopSoundIntent() = broadcast(ACTION_STOP_SOUND)

    fun openWorkoutIntent(): PendingIntent {
        val intent = Intent().apply {
            setClassName(context.packageName, LAUNCHER_ACTIVITY)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // 明确告诉 app「用户是从休息/响铃通知点进来的」：
            // 收到这个标记就直接落到训练页，而不是先跳首页再弹"继续/丢弃未完成训练"
            // 的对话框 —— 用户从通知回来只是想接着练，不是来做选择的。
            putExtra(EXTRA_OPEN_WORKOUT, true)
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun broadcast(action: String): PendingIntent {
        val intent = Intent(context, RestAlarmReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_SKIP = "com.fitnesspro.action.REST_SKIP"
        const val ACTION_EXTEND = "com.fitnesspro.action.REST_EXTEND"
        const val ACTION_PAUSE = "com.fitnesspro.action.REST_PAUSE"
        const val ACTION_FINISHED = "com.fitnesspro.action.REST_FINISHED"
        const val ACTION_STOP_SOUND = "com.fitnesspro.action.REST_STOP_SOUND"
        const val EXTRA_ENDS_AT = "extra_ends_at"
        const val EXTRA_EXERCISE_NAME = "extra_exercise_name"
        const val EXTRA_NEXT_SET_HINT = "extra_next_set_hint"

        /** 从休息通知点进来时带上的标记：app 据此直接打开训练页 */
        const val EXTRA_OPEN_WORKOUT = "extra_open_workout"

        const val REQUEST_REST_ALARM = 2001
        private const val REQUEST_OPEN = 2002

        /** 主 Activity 的全限定名。用字符串避免 feature 反向依赖 app 模块。 */
        private const val LAUNCHER_ACTIVITY = "com.fitnesspro.MainActivity"
    }
}
