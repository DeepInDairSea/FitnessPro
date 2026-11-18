package com.fitnesspro.feature.workout.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.model.ActiveExercise
import com.fitnesspro.core.model.UnitConversion
import com.fitnesspro.core.model.WeightUnit
import com.fitnesspro.feature.workout.R
import com.fitnesspro.feature.workout.timer.RestTtsAnnouncer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 训练语音教练：按**事件**在关键节点各播一句，而不是持续解说。
 *
 * 事件与文案（对齐 Keep / 乐刻的口径，句子短、单句只带一个动作指令）：
 *  1. 进入某个动作 → 「卧推，共 4 组。上次 50 kg × 8 次。现在开始第 1 组」
 *  2. 完成一组     → 「第 1 组完成，休息 90 秒」
 *  3. 后续组开始   → 「现在开始第 2 组」（与 2 相隔足够久才播，避免连珠炮）
 *
 * 与闹铃的关系：休息结束那一句由 [RestTtsAnnouncer] 以 QUEUE_FLUSH + STREAM_ALARM
 * 播放，属于最高优先级；教练短句用 QUEUE_ADD + STREAM_MUSIC 排队，绝不抢闹铃。
 *
 * 音频焦点用 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`：用户放着音乐训练时，系统会把
 * 音乐压低而不是被语音盖住，播完自动恢复 —— 这是导航/健身语音的标准做法。
 * 焦点只在「有句子在播」期间持有，全部播完立刻释放。
 */
@Singleton
class WorkoutVoiceCoach @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val announcer: RestTtsAnnouncer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gate = VoiceCueGate()
    private val inFlight = AtomicInteger(0)

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null

    /** 进入训练页时预热 TTS 引擎，避免第一次休息提示要等引擎异步初始化 */
    fun warmUp() = announcer.warmUp()

    /** 切换会话时重置去重集合，避免"上次训练"的 key 影响这一场 */
    fun onSessionChanged(sessionId: Long) {
        if (sessionId != currentSessionId) {
            currentSessionId = sessionId
            gate.reset()
        }
    }

    @Volatile
    private var currentSessionId: Long = -1L

    fun onExerciseStarted(sessionId: Long, exercise: ActiveExercise, setNumber: Int) {
        cue(sessionId, exercise, setNumber, Kind.EXERCISE_INTRO, force = true)
    }

    fun onSetStarted(sessionId: Long, exercise: ActiveExercise, setNumber: Int) {
        cue(sessionId, exercise, setNumber, Kind.SET_START, force = false)
    }

    fun onSetCompleted(
        sessionId: Long,
        exercise: ActiveExercise,
        setNumber: Int,
        restSeconds: Int,
    ) {
        cue(sessionId, exercise, setNumber, Kind.SET_DONE, force = false, restSeconds = restSeconds)
    }

    /**
     * 退出训练页时归还音频焦点。
     * 刻意**不**调 `announcer.stop()`：播放器是休息闹铃与教练共用的单例，
     * 关页面时把休息结束那一句也掐掉会造成"到点没提示"。教练短句本身很短，
     * 让它们自然播完即可。
     */
    fun stop() {
        inFlight.set(0)
        releaseFocus()
    }

    private fun cue(
        sessionId: Long,
        exercise: ActiveExercise,
        setNumber: Int,
        kind: Kind,
        force: Boolean,
        restSeconds: Int = 0,
    ) {
        scope.launch {
            val prefs = runCatching { settings.current() }.getOrNull() ?: return@launch
            if (!prefs.voiceCoachEnabled) return@launch
            val enabled = when (kind) {
                Kind.EXERCISE_INTRO -> prefs.voiceCoachExerciseIntro
                Kind.SET_START -> prefs.voiceCoachSetIntro
                Kind.SET_DONE -> prefs.voiceCoachRestCue
            }
            if (!enabled) return@launch

            onSessionChanged(sessionId)
            val key = "$sessionId:${exercise.id}:$setNumber:$kind"
            if (!gate.shouldSpeak(key, System.currentTimeMillis(), force)) return@launch

            val unit = exercise.weightUnit ?: prefs.weightUnit
            val text = when (kind) {
                Kind.EXERCISE_INTRO -> introText(exercise, setNumber, unit)
                Kind.SET_START -> context.getString(R.string.voice_set_start, setNumber)
                Kind.SET_DONE -> if (restSeconds > 0) {
                    context.getString(R.string.voice_set_done_rest, setNumber, restSeconds)
                } else {
                    context.getString(R.string.voice_set_done_no_rest, setNumber)
                }
            }
            speak(text, flush = force, duck = prefs.voiceCoachDuckMusic)
        }
    }

    private fun introText(exercise: ActiveExercise, setNumber: Int, unit: WeightUnit): String {
        val total = exercise.plannedSetCount
        val last = exercise.lastSessionSets.lastOrNull()?.let { record ->
            val weight = record.weightKg
            val reps = record.reps
            when {
                weight != null && reps != null -> context.getString(
                    R.string.voice_last_record_with_weight,
                    UnitConversion.formatWeightFromKg(weight, unit),
                    reps,
                )
                weight != null -> UnitConversion.formatWeightFromKg(weight, unit)
                reps != null -> context.getString(R.string.voice_last_record_reps, reps)
                record.distanceMeters != null -> context.getString(
                    R.string.voice_last_record_distance,
                    "%.2f".format(record.distanceMeters!! / 1000.0),
                )
                else -> null
            }
        }
        return if (last == null) {
            context.getString(
                R.string.voice_exercise_intro_no_history,
                exercise.exercise.name,
                total,
                setNumber,
            )
        } else {
            context.getString(
                R.string.voice_exercise_intro,
                exercise.exercise.name,
                total,
                last,
                setNumber,
            )
        }
    }

    private fun speak(text: String, flush: Boolean, duck: Boolean) {
        if (duck) acquireFocus()
        inFlight.incrementAndGet()
        announcer.announce(
            text = text,
            flush = flush,
            stream = AudioManager.STREAM_MUSIC,
        ) {
            if (inFlight.decrementAndGet() <= 0) {
                inFlight.set(0)
                releaseFocus()
            }
        }
    }

    private fun acquireFocus() {
        val manager = audioManager ?: return
        runCatching {
            val request = focusRequest ?: AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setWillPauseWhenDucked(false)
                .build()
                .also { focusRequest = it }
            manager.requestAudioFocus(request)
        }.onFailure { Timber.w(it, "申请语音音频焦点失败，继续播报") }
    }

    private fun releaseFocus() {
        val manager = audioManager ?: return
        runCatching { focusRequest?.let { manager.abandonAudioFocusRequest(it) } }
            .onFailure { Timber.w(it, "释放语音音频焦点失败") }
    }

    private enum class Kind { EXERCISE_INTRO, SET_START, SET_DONE }
}
