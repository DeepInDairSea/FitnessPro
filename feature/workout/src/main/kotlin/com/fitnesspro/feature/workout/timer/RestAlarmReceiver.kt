package com.fitnesspro.feature.workout.timer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.fitnesspro.core.common.di.ApplicationScope
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.media.sound.AlarmSoundPlayer
import com.fitnesspro.core.model.UserSettings
import com.fitnesspro.feature.workout.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject

/**
 * 休息计时的全部用户操作入口。
 *
 * 通知上的"跳过/延长/暂停/停止响铃"都是**瞬时操作**，用接收器即可完成；
 * 倒计时也不依赖任何 Service（ADR-06）。唯一例外是到点后的**响铃**：
 * 自定义时长 + 默认循环需要长时间存活的播放载体，交给 [RestAlarmSoundService]。
 *
 * 所有分支都必须**幂等**：用户可能连点两次，闹钟可能与用户操作同时到达。
 * 幂等手段是 token（本次休息的 endsAtEpochMs）与数据库当前状态的比对。
 */
@AndroidEntryPoint
class RestAlarmReceiver : BroadcastReceiver() {

    @Inject lateinit var sessionManager: WorkoutSessionManager
    @Inject lateinit var notifier: RestTimerNotifier
    @Inject lateinit var alarmScheduler: RestAlarmScheduler
    @Inject lateinit var ttsAnnouncer: RestTtsAnnouncer
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var soundPlayer: AlarmSoundPlayer
    @Inject lateinit var alertController: RestAlertController
    @Inject lateinit var alarmRecovery: RestAlarmRecovery

    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            RestTimerActions.ACTION_SKIP -> {
                val pending = goAsync()
                applicationScope.launch {
                    try {
                        // 通知是全局单份：多会话并存时由"正在休息的会话"定位归属
                        sessionManager.activeRestSessionId()?.let { sessionManager.skipRest(it) }
                        alarmScheduler.cancel()
                        notifier.cancelRunning()
                    } catch (t: Throwable) {
                        Timber.w(t, "跳过休息失败")
                    } finally {
                        pending.finish()
                    }
                }
            }

            RestTimerActions.ACTION_EXTEND -> {
                val pending = goAsync()
                applicationScope.launch {
                    try {
                        sessionManager.activeRestSessionId()
                            ?.let { sessionManager.extendRest(it, EXTEND_SECONDS) }
                    } catch (t: Throwable) {
                        Timber.w(t, "延长休息失败")
                    } finally {
                        pending.finish()
                    }
                }
            }

            RestTimerActions.ACTION_PAUSE -> {
                val pending = goAsync()
                applicationScope.launch {
                    try {
                        sessionManager.activeRestSessionId()
                            ?.let { sessionManager.toggleRestPause(it) }
                    } catch (t: Throwable) {
                        Timber.w(t, "切换休息暂停失败")
                    } finally {
                        pending.finish()
                    }
                }
            }

            RestTimerActions.ACTION_STOP_SOUND -> {
                // 唯一的停止入口：声音、震动、语音、训练页浮层状态一起收掉。
                // 前台服务订阅 isAlerting，会在同一时刻 stopForeground + stopSelf；
                // 广播兜底路径则由等待 isAlerting 的协程立刻结束，不会白等到时长用尽。
                alertController.stop()
                notifier.cancelRinging()
            }

            RestTimerActions.ACTION_FINISHED -> {
                val token = intent.getLongExtra(RestTimerActions.EXTRA_ENDS_AT, -1L)
                val exerciseName = intent.getStringExtra(RestTimerActions.EXTRA_EXERCISE_NAME).orEmpty()
                val nextSetHint = intent.getStringExtra(RestTimerActions.EXTRA_NEXT_SET_HINT).orEmpty()
                val pending = goAsync()
                applicationScope.launch {
                    try {
                        onRestFinished(context, token, exerciseName, nextSetHint)
                    } catch (t: Throwable) {
                        Timber.w(t, "处理休息结束失败")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    /**
     * 到点处理 —— **DB 是唯一真理源**。
     *
     * 旧版把 PendingIntent 里冻结的 token 与 DB 的 endsAt 做严格相等比较，
     * 不一致就 `return`：既不响铃、也不按 DB 的时刻重排闹钟。而
     * `RestAlarmScheduler.cancel()` 当时又用 FLAG_UPDATE_CURRENT 把同一个
     * PendingIntent 的 `EXTRA_ENDS_AT` 覆写成了 0，于是残留/重复投递的闹钟
     * 带着错的 token 到点，被这道闸门静默吃掉 —— 这就是「倒计时结束不响铃」。
     *
     * 现在 token 只用于日志与去重，响不响完全看 DB 里「上一组完成时写入的
     * 绝对结束时刻」：还没到点就按 DB 重排，已到点就照常响（并补一次日志）。
     */
    private suspend fun onRestFinished(
        context: Context,
        token: Long,
        exerciseName: String,
        nextSetHint: String,
    ) {
        val snapshot = sessionManager.activeRestSnapshot(preferEndsAt = token)
        val dbEndsAt = snapshot?.endsAtEpochMs
        val now = System.currentTimeMillis()

        if (snapshot == null || dbEndsAt == null || snapshot.pausedRemainingMs != null) {
            // 真的没有活跃休息（跳过 / 暂停 / 结束训练）：不响，撤掉旧通知与闹钟
            Timber.d("休息已被跳过或暂停，忽略到点闹钟 token=%d", token)
            notifier.cancelRunning()
            alarmScheduler.cancel()
            return
        }

        if (dbEndsAt > now) {
            // DB 说还没到点：闹钟被 ROM 提前投递，或用户延长过休息。
            // 按 DB 的绝对结束时刻重排，绝不响、也绝不重算时间。
            Timber.d("闹钟提前投递（DB endsAt 尚有 %d ms），按 DB 重排", dbEndsAt - now)
            alarmRecovery.rescheduleFromDb()
            return
        }

        // 到这里 DB 明确记录「这一轮休息已经结束」——必须响，不能静默丢弃。
        if (!alertController.claimRestFinished(dbEndsAt)) {
            Timber.d("同一轮休息的重复投递，忽略 token=%d dbEndsAt=%d", token, dbEndsAt)
            return
        }
        if (token != dbEndsAt) {
            Timber.w("闹钟 token(%d) 与 DB endsAt(%d) 不一致，以 DB 为准补响", token, dbEndsAt)
        }

        // 文案也以 DB 为准：用户可能在这轮休息里改过下一组的重量单位/处方
        val effectiveName = snapshot.exerciseName.ifBlank { exerciseName }
        val effectiveHint = snapshot.nextSetHint.ifBlank { nextSetHint }
        notifier.showFinished(effectiveName, effectiveHint)
        alarmScheduler.cancel()

        // 语音播报说的是"下一组做什么"，比笼统的"休息结束"有用；没有提示时退回原标题
        val ttsText = if (effectiveHint.isNotBlank()) {
            context.getString(R.string.rest_finished_tts, effectiveHint)
        } else {
            context.getString(R.string.rest_finished_title)
        }

        // **到点链路必须最快出声**：这里刻意不读 `settings.current()`。
        // DataStore 是磁盘 I/O，冷启动/有写竞争时可能挡住几百毫秒到数秒，
        // 而它仅仅用来判断"提示音开关"——完全可以由前台服务自己读。
        // 无条件拉起服务（服务内部按设置决定响铃/震动/语音，全关时立即收尾），
        // 广播发完 Intent 就结束，不再阻塞在系统 I/O 上。
        if (startAlarmSoundService(context, ttsText)) {
            return
        }

        // 兜底：少数厂商 ROM 禁止后台启动前台服务。这时才读一次设置，
        // 编排顺序与服务完全一致，只是时长截短（广播进程存活窗口有限）。
        playAlertFallback(settings.current(), ttsText)
    }

    /** @return 服务是否成功拉起；false 时调用方必须自己播放 */
    private fun startAlarmSoundService(context: Context, ttsText: String): Boolean = runCatching {
        val intent = Intent(context, RestAlarmSoundService::class.java).apply {
            putExtra(RestAlarmSoundService.EXTRA_TTS_TEXT, ttsText)
        }
        ContextCompat.startForegroundService(context, intent)
        true
    }.onFailure {
        Timber.w(it, "后台启动响铃服务被拒，回退到广播内播放")
    }.getOrDefault(false)

    private suspend fun playAlertFallback(nowSettings: UserSettings, ttsText: String) {
        alertController.begin()
        val soundStarted = if (nowSettings.restSoundEnabled) {
            soundPlayer.play(nowSettings.restSoundUri, nowSettings.restSoundLoopEnabled)
        } else {
            false
        }
        if (nowSettings.restVibrationEnabled) alertController.vibrateOnce()

        // 闹铃先响一小段 → 压低音量 → 语音播报 → 播完恢复
        if (nowSettings.restTtsEnabled && ttsText.isNotBlank()) {
            delay(RestAlarmSoundService.TTS_LEAD_IN_MS)
            if (alertController.isAlerting.value) {
                soundPlayer.duck(true)
                ttsAnnouncer.announce(ttsText) { soundPlayer.duck(false) }
            }
        }

        // "一直响到手动停止"在广播里按上限处理，避免用户以为还在响、其实早被回收。
        val seconds = if (soundStarted) {
            when (val wanted = nowSettings.restSoundDurationSeconds) {
                0 -> FALLBACK_MAX_SECONDS
                else -> wanted.coerceAtMost(FALLBACK_MAX_SECONDS)
            }
        } else {
            FALLBACK_MAX_SECONDS.coerceAtMost(RestAlarmSoundService.ALERT_WITHOUT_SOUND_SECONDS)
        }
        // 等"被停止"或"时长用尽"：任何入口调用 alertController.stop() 都会立刻放行，
        // 不用傻等满 30 秒，goAsync 也能尽早 finish。
        withTimeoutOrNull(seconds * 1000L) {
            alertController.isAlerting.first { !it }
        }
        alertController.stop()
    }

    private companion object {
        const val EXTEND_SECONDS = 30

        /** 前台服务被 ROM 拒绝时，广播内兜底播放的最长秒数 */
        const val FALLBACK_MAX_SECONDS = 30
    }
}

/**
 * 设备重启后的清理与恢复。
 *
 * 系统会在重启时清掉所有 AlarmManager 闹钟。旧版假设「重启必然比 15 分钟休息还慢，
 * 所以只清理、不恢复」—— 但快速重启只要几十秒，90 秒的组间休息完全可能还没结束。
 * 现在先清掉已过期的残留状态，再按 DB 里持久化的结束时刻把仍在进行的一轮重排回来。
 */
@AndroidEntryPoint
class BootCompletedReceiver : BroadcastReceiver() {

    @Inject lateinit var sessionManager: WorkoutSessionManager
    @Inject lateinit var alarmScheduler: RestAlarmScheduler
    @Inject lateinit var notifier: RestTimerNotifier
    @Inject lateinit var alarmRecovery: RestAlarmRecovery
    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        applicationScope.launch {
            try {
                sessionManager.clearStaleRestStateOnBoot()
                alarmScheduler.cancel()
                notifier.cancelAll()
                // 仍然有效的那一轮：从 DB 的绝对结束时刻恢复，不重算、不改 DB
                alarmRecovery.rescheduleFromDb()
            } catch (t: Throwable) {
                Timber.w(t, "开机清理失败")
            } finally {
                pending.finish()
            }
        }
    }
}
