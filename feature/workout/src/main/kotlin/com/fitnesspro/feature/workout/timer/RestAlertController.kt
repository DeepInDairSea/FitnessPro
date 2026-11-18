package com.fitnesspro.feature.workout.timer

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.fitnesspro.core.media.sound.AlarmSoundPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 「休息结束提示」的唯一状态源与唯一停止入口。
 *
 * 响铃、震动、语音三条提示可能由不同组件启动（前台服务 / 广播兜底），也可能由
 * 不同组件停止（状态栏按钮 / 训练页悬浮按钮 / 新一轮休息 / 开机清理）。
 * 之前每个入口各自 `soundPlayer.stop()`，训练页无从知道"现在到底还响不响"，
 * 也没有一个地方能同时掐掉震动与播报。
 *
 * 这里把**是否处于提示中**收敛成一个 [StateFlow]：
 *  - [isAlerting] 由 Hilt 单例持有，训练页 ViewModel 直接观察；
 *    页面重建、 Activity 重启、用户从状态栏点进来，都能立刻拿到当前值（不会丢状态）。
 *  - [begin] / [stop] 都是幂等的赋值，连点、连续两轮休息、快速显示隐藏都不会叠加，
 *    `StateFlow` 天然合并相同值，Compose 的 `AnimatedVisibility` 也能正确打断中途动画。
 *  - [stop] 一次掐掉声音、震动、语音与 duck 状态，避免"铃声停了但还在震/还在播报"。
 */
@Singleton
class RestAlertController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val soundPlayer: AlarmSoundPlayer,
    private val ttsAnnouncer: RestTtsAnnouncer,
) {

    private val _isAlerting = MutableStateFlow(false)
    val isAlerting: StateFlow<Boolean> = _isAlerting.asStateFlow()

    /**
     * 已经响过的那一轮休息的 endsAt。
     * 部分 ROM 会把一次性闹钟重复投递；用 DB 的结束时刻去重，避免响两遍或把
     * 前台服务的时长窗口刷新一次。`stop()` 不清空它 —— 用户手动停掉后也不该再响。
     */
    @Volatile
    private var lastFinishedEndsAt: Long? = null

    /** @return true = 这一轮休息第一次到点，可以响；false = 重复投递，忽略 */
    fun claimRestFinished(endsAt: Long): Boolean {
        if (lastFinishedEndsAt == endsAt) return false
        lastFinishedEndsAt = endsAt
        return true
    }

    /** 开始一轮提示。重复调用无副作用（新一轮服务起来时先 stop 再 begin）。 */
    fun begin() {
        _isAlerting.value = true
    }

    /** 唯一的停止入口：状态栏按钮、训练页悬浮按钮、新一轮休息、开机清理都走这里。 */
    fun stop() {
        _isAlerting.value = false
        soundPlayer.stop()
        soundPlayer.duck(false)
        ttsAnnouncer.stop()
        cancelVibration()
    }

    /** 单次震动波形；前台服务会按固定间隔重复调用，直到 [stop]。 */
    fun vibrateOnce() {
        runCatching {
            val device = vibrator() ?: return
            if (!device.hasVibrator()) return
            device.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, -1))
        }.onFailure { Timber.w(it, "震动失败") }
    }

    /** 立即掐断正在进行的震动（含系统排队中的波形）。 */
    fun cancelVibration() {
        runCatching { vibrator()?.cancel() }
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }

    private companion object {
        /** 一组 300ms 震 + 150ms 停 + 300ms 震；-1 表示不自动重复，重复由服务控制 */
        val VIBRATION_PATTERN = longArrayOf(0, 300, 150, 300)
    }
}
