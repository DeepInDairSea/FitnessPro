package com.fitnesspro.feature.workout.timer

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.media.sound.AlarmSoundPlayer
import com.fitnesspro.core.model.RestState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject

/**
 * 休息结束后的**响铃 / 震动 / 语音**前台服务。
 *
 * 为什么这次需要前台服务（此前 ADR-06 是"零前台服务"）：
 *  - 倒计时仍然完全由 SystemUI 的 Chronometer 绘制，这部分没有变化；
 *  - 但要求"响铃时长可自定义、默认循环"，播放可能持续数十秒甚至到用户手动停止。
 *    BroadcastReceiver.goAsync() 的存活窗口只有几秒，循环铃声会被系统连进程一起回收 ——
 *    这正是用户遇到的"只有两三秒"和"后台没响"。
 *  - 因此这里只在**提示期间**起一个 mediaPlayback 前台服务，停止就 stopSelf，非常驻。
 *
 * 三条提示的编排采用成熟闹钟方案：**闹铃先响抢注意力 → 语音播报时闹铃降音量（duck）→
 * 播完恢复**。提示音与语音绝不同时全音量播放（ALARM 流会把语音完全掩蔽）；
 * 震动与响铃同周期循环，用户点"停止"时三者一起停。
 *
 * 从后台精确闹钟广播启动 FGS 属于系统豁免场景；厂商 ROM 若仍拒绝，
 * [RestAlarmReceiver] 会退回广播内短时播放兜底（同样的编排）。
 */
@AndroidEntryPoint
class RestAlarmSoundService : Service() {

    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var notifier: RestTimerNotifier
    @Inject lateinit var soundPlayer: AlarmSoundPlayer
    @Inject lateinit var alertController: RestAlertController
    @Inject lateinit var ttsAnnouncer: RestTtsAnnouncer
    @Inject lateinit var alarmScheduler: RestAlarmScheduler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timeoutJob: Job? = null
    /** 等待到点的协程；与 timeoutJob 分开，否则到点播放时会被超时协程覆盖掉 */
    private var scheduleJob: Job? = null
    private var watchdogJob: Job? = null
    private var vibrationJob: Job? = null
    private var ttsJob: Job? = null
    private var stopSignalJob: Job? = null
    private var finished = false

    /** 本轮是否正在播报：服务自计时与闹钟兜底同时到点时用来去重 */
    @Volatile
    private var playing = false

    /** 语音还没播完：此时即使铃声自然播完也不能收掉服务，否则话会被掐断 */
    @Volatile
    private var awaitingSpeech = false

    /** 本次要播报的下一组文案；由广播带进来，服务不再反查数据库 */
    private var ttsText: String = ""

    /**
     * 本轮休息的展示文案。
     *
     * 服务自己等到点时（不经过闹钟广播）也要在状态栏给出"休息结束"，
     * 否则通知栏会一直停在倒计时，用户只能靠声音判断休息是否结束。
     */
    private var finishExerciseName: String = ""
    private var finishNextSetHint: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRinging()
                return START_NOT_STICKY
            }
            // 休息一开始就进服务，服务自己等到点再发声 —— 这是"每次都响"的保证
            ACTION_SCHEDULE -> return schedule(intent)
        }

        // 广播兜底会在服务已经在响铃时再拉起一次（无 action）。这时绝不能重开：
        // 否则会把刚响起来的铃声掐掉再从头播，表现为"响到一半停了又响"。
        if (playing) {
            Timber.d("广播到点时服务已在响铃，忽略重复触发")
            return START_NOT_STICKY
        }

        // 重复闹钟 / 用户快速连做两组：先把上一轮的所有协程与播放收干净再开新一轮，
        // 否则旧的 timeoutJob 会在新一轮刚开始时把铃声掐掉，浮层也会闪一下消失。
        cancelJobs()
        alertController.stop()
        alertController.begin()
        ttsText = intent?.getStringExtra(EXTRA_TTS_TEXT).orEmpty()
        finished = false
        // 新的一轮响铃：把去重标志放开，否则会被上一轮残留的 playing 挡掉
        playing = false
        awaitingSpeech = false

        // startForegroundService 要求 5 秒内调用 startForeground：
        // 先把通知挂出去，再异步读 DataStore、prepareAsync 音频，避免超时被系统杀掉。
        val foregroundStarted = runCatching {
            val notification = notifier.buildRingingNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    RestTimerNotifier.NOTIFICATION_ID_RINGING,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(RestTimerNotifier.NOTIFICATION_ID_RINGING, notification)
            }
        }.onFailure { Timber.w(it, "启动响铃前台服务失败") }.isSuccess

        if (!foregroundStarted) {
            alertController.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        scope.launch { startPlayback() }
        return START_NOT_STICKY
    }

    /**
     * 休息开始时进入服务，服务自己等到点再发声。
     *
     * **为什么不让 AlarmManager 负责到点**：它不是可靠的到点源。
     *  - Android 12+ 的 `setAlarmClock` / `setExactAndAllowWhileIdle` 都需要
     *    `SCHEDULE_EXACT_ALARM`，而从 Android 13 起这个权限默认**不授予**、要用户手动去
     *    系统设置里开；没开时调用会抛 SecurityException，于是掉到
     *    `setAndAllowWhileIdle` —— 非精确闹钟在 Doze 下可能晚几分钟甚至不响。
     *  - 精确闹钟还有系统级限流（同一应用每分钟一次），代码看着"注册成功"，实际会迟到。
     *  这些都表现为用户说的"响铃不是每次都触发、经常有延迟"。
     *
     * 现在改成：休息一开始就把本服务拉起来（前台服务，进程活着就一定到点），
     * 服务内用协程等到 `endsAtEpochMs` 再走既有���声音/震动/语音编排；
     * AlarmManager 保留为**进程被杀时的兜底**（见 RestAlarmScheduler）。
     */
    private fun schedule(intent: Intent): Int {
        val endsAt = intent.getLongExtra(RestTimerActions.EXTRA_ENDS_AT, 0L)
        if (endsAt <= 0L) {
            stopSelf()
            return START_NOT_STICKY
        }
        val exerciseName = intent.getStringExtra(RestTimerActions.EXTRA_EXERCISE_NAME).orEmpty()
        val nextSetHint = intent.getStringExtra(RestTimerActions.EXTRA_NEXT_SET_HINT).orEmpty()
        val plannedSeconds = ((endsAt - System.currentTimeMillis()) / 1000L)
            .toInt()
            .coerceAtLeast(1)

        // 连续两组：先把上一轮的协程与播放收干净再开新一轮
        cancelJobs()
        alertController.stop()
        finished = false
        playing = false
        awaitingSpeech = false
        ttsText = intent.getStringExtra(EXTRA_TTS_TEXT).orEmpty()
        finishExerciseName = exerciseName
        finishNextSetHint = nextSetHint

        val state = RestState.Running(
            endsAtEpochMs = endsAt,
            plannedSeconds = plannedSeconds,
            exerciseName = exerciseName,
            nextSetHint = nextSetHint,
        )
        // 先用普通通知把上一轮的"休息结束"清掉，再用同一 id 挂前台通知
        notifier.showRunning(state)
        val foregroundStarted = runCatching {
            val notification = notifier.buildRunning(state)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    RestTimerNotifier.NOTIFICATION_ID_RUNNING,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(RestTimerNotifier.NOTIFICATION_ID_RUNNING, notification)
            }
        }.onFailure { Timber.w(it, "启动休息计时前台服务失败") }.isSuccess

        if (!foregroundStarted) {
            stopSelf()
            return START_NOT_STICKY
        }

        scheduleJob = scope.launch {
            val waitMs = endsAt - System.currentTimeMillis()
            if (waitMs > 0L) delay(waitMs)
            Timber.d("休息计时到点，开始响铃")
            startPlayback()
        }
        return START_STICKY
    }

    private suspend fun startPlayback() {
        // 幂等：服务自计时与闹钟兜底可能几乎同时到点，只允许播一次。
        // 否则会出现"响两遍"（一次是闹钟广播拉起的，一次是服务自己等的）。
        if (playing) {
            Timber.d("已在响铃中，忽略重复触发")
            return
        }
        playing = true

        // 状态栏也要给出"休息结束"：服务自计时到点不经过广播，
        // 若不在这里换通知，通知栏会一直停在倒计时上。
        notifier.showFinished(finishExerciseName, finishNextSetHint)
        // 闹钟兜底已经用不上了，撤掉以免多一次触发
        runCatching { alarmScheduler.cancel() }

        val current = runCatching { settings.current() }.getOrNull()
        if (current == null) {
            stopRinging()
            return
        }

        // 广播现在无条件拉起服务（为了不在到点链路上读 DataStore），
        // 所以"三个提示都关了"要在这里立刻收尾，避免挂一个空的前台服务。
        if (!current.restSoundEnabled && !current.restVibrationEnabled && !current.restTtsEnabled) {
            Timber.d("响铃/震动/语音全部关闭，服务直接收尾")
            stopRinging()
            return
        }

        // **主路径必须自己声明"正在提示"**。
        //
        // 以前只有广播兜底路径（RestAlarmReceiver.playAlertFallback）调 begin()，
        // 服务自计时这条主路径一直漏掉：isAlerting 保持 false，
        //  → 下面的 stopSignalJob 一收集到 false 就立刻 stopRinging() 掐掉铃声；
        //  → 震动循环条件 isAlerting=false，一次都不震；
        //  → TTS 的 isAlerting 判断也直接跳过。
        // 哪一轮由服务自计时先到点、哪一轮由广播先到点，就决定了"这组响不响"，
        // 这正是用户看到的"有时有闹铃和振动，有时没有"。
        if (!alertController.isAlerting.value) alertController.begin()

        awaitingSpeech = current.restTtsEnabled && ttsText.isNotBlank()

        // 到点了：把前台通知从"倒计时"换成"响铃中"，用户一眼能看出已经到点
        runCatching {
            val ringing = notifier.buildRingingNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    RestTimerNotifier.NOTIFICATION_ID_RINGING,
                    ringing,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(RestTimerNotifier.NOTIFICATION_ID_RINGING, ringing)
            }
        }.onFailure { Timber.w(it, "切换到响铃通知失败") }

        val soundStarted = if (current.restSoundEnabled) {
            val started = soundPlayer.play(current.restSoundUri, current.restSoundLoopEnabled) {
                // 关闭循环时铃声自然播完就收尾；但若语音还没播，先留着服务
                scope.launch { if (!awaitingSpeech) stopRinging() }
            }
            if (!started) Timber.w("提示音起播失败（系统无可用闹铃音）")
            started
        } else {
            false
        }

        // 震动与响铃同步循环：闹铃默认循环，震动也不能只抖一下就没了。
        // 循环条件读的是统一状态，用户点"停止"后下一轮立刻退出。
        if (current.restVibrationEnabled) {
            vibrationJob = scope.launch {
                while (isActive && alertController.isAlerting.value) {
                    alertController.vibrateOnce()
                    delay(VIBRATION_INTERVAL_MS)
                }
            }
        }

        // 语音：先让铃声完整响一小段，再压低音量播报，播完恢复。
        // 双层兜底：TTS 的 onDone 负责精确恢复，超时负责引擎卡死时恢复。
        if (awaitingSpeech) {
            val speechDone = CompletableDeferred<Unit>()
            ttsJob = scope.launch {
                try {
                    delay(TTS_LEAD_IN_MS)
                    if (!alertController.isAlerting.value) return@launch
                    soundPlayer.duck(true)
                    ttsAnnouncer.announce(ttsText) {
                        soundPlayer.duck(false)
                        speechDone.complete(Unit)
                    }
                    withTimeoutOrNull(TTS_MAX_MS) { speechDone.await() }
                    // 引擎卡死 / 回调丢失时仍能恢复音量
                    soundPlayer.duck(false)
                } finally {
                    awaitingSpeech = false
                    // 非循环铃声可能早就在语音结束前播完了，这时立即收尾，不等闹钟时长
                    if (soundStarted && !soundPlayer.isPlaying) stopRinging()
                }
            }
        }

        // 状态栏按钮 / 训练页悬浮按钮 / 新一轮休息都走 RestAlertController.stop()：
        // 直接观察状态变化，不用等看门狗 500ms 轮询，浮层与通知同步消失。
        stopSignalJob = scope.launch {
            alertController.isAlerting.collect { active ->
                if (!active) stopRinging()
            }
        }

        // 看门狗只负责"声音自己播完 / 解码出错"这类无人通知的收尾。
        // 声音没起来时不参与：那种情况下还要留时间给语音播报，交给超时收尾。
        // 语音播报期间也不能收尾：否则非循环短铃声播完会先把服务关掉、掐断 TTS。
        watchdogJob = scope.launch {
            while (isActive && !finished) {
                if (soundStarted && !soundPlayer.isPlaying && !awaitingSpeech) {
                    stopRinging()
                    break
                }
                delay(WATCHDOG_INTERVAL_MS)
            }
        }

        val seconds = if (soundStarted) {
            current.restSoundDurationSeconds
        } else {
            // 起播失败 / 只开震动语音时没有"响铃时长"概念：
            // 给个短窗口，别让服务因为用户设了"一直响"而无限挂着
            ALERT_WITHOUT_SOUND_SECONDS
        }
        if (seconds > 0) {
            timeoutJob = scope.launch {
                delay(seconds * 1000L)
                // 用户把响铃时长设得比一句话还短时，不能把语音掐在半句上：
                // 等播报结束再多留一小段兜底窗口，然后才收尾。
                if (awaitingSpeech) {
                    withTimeoutOrNull(TTS_MAX_MS) {
                        while (isActive && awaitingSpeech) delay(100L)
                    }
                }
                Timber.d("提示时长 %d 秒已到，自动停止", seconds)
                stopRinging()
            }
        }
        // seconds == 0：一直循环到用户点"停止响铃"，只靠 stopSignal 收尾
    }

    private fun stopRinging() {
        if (finished) return
        finished = true
        playing = false
        cancelJobs()
        alertController.stop()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        notifier.cancelRinging()
        // 倒计时那条普通通知也要收掉：前台通知撤掉后它会变成一条没有动作的残留
        notifier.cancelRunning()
        stopSelf()
    }

    private fun cancelJobs() {
        timeoutJob?.cancel()
        scheduleJob?.cancel()
        watchdogJob?.cancel()
        vibrationJob?.cancel()
        ttsJob?.cancel()
        stopSignalJob?.cancel()
        timeoutJob = null
        scheduleJob = null
        watchdogJob = null
        vibrationJob = null
        ttsJob = null
        stopSignalJob = null
    }

    override fun onDestroy() {
        alertController.stop()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.fitnesspro.action.REST_ALARM_SOUND_STOP"

        /** 休息开始：让服务进前台并自己等到点发声 */
        const val ACTION_SCHEDULE = "com.fitnesspro.action.REST_ALARM_SCHEDULE"

        /** 广播交给服务的播报文案（"下一组 35×15"） */
        const val EXTRA_TTS_TEXT = "extra_tts_text"

        private const val WATCHDOG_INTERVAL_MS = 500L

        /** 两个震动波形之间的间隔，略长于波形本身，避免连成一条长震动 */
        private const val VIBRATION_INTERVAL_MS = 1_200L

        /** 闹铃先完整响这一段，再开始语音播报 */
        const val TTS_LEAD_IN_MS = 1_200L

        /** 播报最长时间；超时强制恢复铃声音量，防止引擎卡死把闹铃永久压低 */
        const val TTS_MAX_MS = 8_000L

        const val ALERT_WITHOUT_SOUND_SECONDS = 10
    }
}
