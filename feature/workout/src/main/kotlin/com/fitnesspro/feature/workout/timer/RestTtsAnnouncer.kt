package com.fitnesspro.feature.workout.timer

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 休息结束的语音播报（设置里的"语音提示"开关）。
 *
 * TextToSpeech 的初始化是异步的，而播报发生在 AlarmReceiver / 短命前台服务里，
 * 因此这里**常驻引擎实例**（Application 级单例）而不是"用时创建、说完销毁"：
 * 用时创建的话，第一次播报几乎必然落在初始化完成之前，用户听不到。
 *
 * 与闹铃的配合（见 [RestAlarmSoundService]）：闹铃先响一小段抢注意力，随后把闹铃
 * 压低音量、播报下一组内容，播完 [onDone] 恢复音量。因此本类必须保证
 * **回调一定且只触发一次** —— 否则闹铃会被永久压成耳语或提前变回全音量。
 * 引擎不可用、speak 失败、用户提前停止、初始化失败，都会补一次回调。
 */
@Singleton
class RestTtsAnnouncer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private data class Speech(
        val text: String,
        val onDone: (() -> Unit)?,
        /** true = QUEUE_FLUSH（高优先级，打断积压）；false = QUEUE_ADD（排队） */
        val flush: Boolean,
        val stream: Int,
    )

    private var engine: TextToSpeech? = null
    private var ready = false
    private var pending: Speech? = null

    /** utteranceId → 播完回调；用 remove 保证「只触发一次」 */
    private val active = ConcurrentHashMap<String, () -> Unit>()

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = Unit
        override fun onDone(utteranceId: String) = finish(utteranceId)

        @Suppress("DEPRECATION")
        override fun onError(utteranceId: String) = finish(utteranceId)
        override fun onError(utteranceId: String, errorCode: Int) = finish(utteranceId)
    }

    /**
     * 播报 [text]，结束后（成功 / 失败 / 被停止）回调 [onDone]。
     *
     * 成熟语音教练的队列语义：
     *  - [flush] = true（默认）：高优先级事件（休息结束闹铃），用 QUEUE_FLUSH
     *    打断积压的教练短句，保证到点提示一定先出声；
     *  - [flush] = false：教练短句用 QUEUE_ADD 依次播，不互相打断、也不打断闹铃。
     *
     * [stream] 让两类语音分道：闹铃提示走 STREAM_ALARM（受闹铃音量控制），
     * 教练短句走 STREAM_MUSIC（可被 AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK duck）。
     */
    /**
     * 提前把 TTS 引擎初始化好（不播报）。
     *
     * `TextToSpeech` 的初始化是异步的，冷启动后第一次 `announce` 才创建引擎会
     * 让语音晚 1~3 秒才出声；息屏训练、进程被回收后闹钟到点正是这种场景，
     * 用户感受到的就是「响铃有时间差 / 语音慢半拍」。
     * 进入训练页或应用启动时调用本方法，把这段初始化挪到休息开始之前。
     */
    fun warmUp() {
        runCatching { ensureEngine() }
            .onFailure { Timber.w(it, "TTS 预热失败，播报时会自动重试") }
    }

    /** 懒创建唯一的引擎实例；初始化回调里负责设置语言并补播预热期间排队的请求 */
    private fun ensureEngine(): TextToSpeech? {
        engine?.let { return it }
        val created = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) {
                Timber.w("TTS 引擎初始化失败，跳过语音播报")
                pending?.onDone?.invoke()
                pending = null
                return@TextToSpeech
            }
            runCatching {
                engine?.language = Locale.SIMPLIFIED_CHINESE
                engine?.setOnUtteranceProgressListener(progressListener)
            }.onFailure { Timber.w(it, "TTS 初始化后设置语言失败") }
            pending?.let { speakNow(it) }
            pending = null
        }
        engine = created
        return created
    }

    fun announce(
        text: String,
        flush: Boolean = true,
        stream: Int = AudioManager.STREAM_ALARM,
        onDone: (() -> Unit)? = null,
    ) {
        val speech = Speech(text, onDone, flush, stream)
        runCatching {
            if (ensureEngine() == null) {
                onDone?.invoke()
                return
            }
            if (ready) {
                speakNow(speech)
            } else {
                // 新播报覆盖尚未播出的旧请求；旧请求的回调要补一次，别让音量卡在 duck
                pending?.onDone?.invoke()
                pending = speech
            }
        }.onFailure {
            Timber.w(it, "TTS 播报失败")
            onDone?.invoke()
        }
    }

    /** 立刻停掉播报，并把所有未触发的回调补齐（用于「停止响铃」与新一轮休息）。 */
    fun stop() {
        pending?.onDone?.invoke()
        pending = null
        active.values.toList().forEach { callback -> runCatching { callback() } }
        active.clear()
        runCatching { engine?.stop() }
    }

    private fun speakNow(speech: Speech) {
        val id = "tts_${System.nanoTime()}"
        speech.onDone?.let { active[id] = it }
        val params = Bundle().apply {
            @Suppress("DEPRECATION")
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, speech.stream)
        }
        val queueMode = if (speech.flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val result = engine?.speak(speech.text, queueMode, params, id)
        if (result != TextToSpeech.SUCCESS) {
            Timber.w("TTS speak 返回失败 result=%s", result)
            finishAll()
        } else if (speech.flush) {
            // QUEUE_FLUSH 会丢弃排队中的旧句：它们的回调不会再有 onDone，这里补掉
            active.keys.filter { it != id }.forEach(::finish)
        }
        // QUEUE_ADD 时旧句会各自正常 onDone，不能提前补回调，否则音频焦点会被过早释放
    }

    private fun finishAll() {
        active.keys.toList().forEach(::finish)
    }

    private fun finish(utteranceId: String) {
        active.remove(utteranceId)?.let { callback -> runCatching { callback() } }
    }
}
