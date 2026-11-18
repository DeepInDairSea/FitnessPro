package com.fitnesspro.core.media.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import com.fitnesspro.core.model.RestSoundRef
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import timber.log.Timber
import java.io.File
import javax.inject.Singleton

/**
 * 把用户选中的音频文件复制进 app 内部存储。
 *
 * 为什么不直接存 `content://` Uri：SAF 的读授权可能被用户撤销、也可能在备份恢复后失效，
 * 到点闹铃就变静音。复制一份到 filesDir 后，铃声与训练数据一样跟着应用走。
 */
object RestSoundStore {

    /** 覆盖 mp3 / m4a / aac / ogg / wav / flac / webm / 3gp 等 Android 常见可解码容器 */
    private val EXT_BY_MIME = mapOf(
        "audio/mpeg" to ".mp3",
        "audio/mp3" to ".mp3",
        "audio/mp4" to ".m4a",
        "audio/x-m4a" to ".m4a",
        "audio/aac" to ".aac",
        "audio/aac-adts" to ".aac",
        "audio/ogg" to ".ogg",
        "application/ogg" to ".ogg",
        "audio/wav" to ".wav",
        "audio/x-wav" to ".wav",
        "audio/flac" to ".flac",
        "audio/x-flac" to ".flac",
        "audio/webm" to ".webm",
        "audio/3gpp" to ".3gp",
        "audio/amr" to ".amr",
    )

    private val KNOWN_EXTENSIONS = listOf(
        ".mp3", ".m4a", ".aac", ".ogg", ".oga", ".opus", ".wav", ".flac",
        ".webm", ".3gp", ".amr", ".mp4",
    )

    /**
     * @return `RestSoundRef` 字符串 与 展示名。失败时返回 Result.failure，调用方据此提示用户。
     */
    fun import(context: Context, uri: Uri): Result<Pair<String, String>> = runCatching {
        val displayName = queryDisplayName(context, uri) ?: "自定义铃声"
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val ext = KNOWN_EXTENSIONS.firstOrNull { displayName.endsWith(it, ignoreCase = true) }
            ?: EXT_BY_MIME[mime.lowercase()]
            // MediaPlayer 主要按文件头嗅探编码，扩展名只作 hint；猜不出时给个通用容器名
            ?: ".mp3"

        val fileName = RestSoundRef.LOCAL_FILE_BASE + ext
        // 换铃声时先清掉旧的同前缀文件，避免反复选择后内部存储里堆一堆音频
        context.filesDir.listFiles()
            ?.filter { it.name.startsWith(RestSoundRef.LOCAL_FILE_BASE) }
            ?.forEach { runCatching { it.delete() } }

        val target = File(context.filesDir, fileName)
        val input = context.contentResolver.openInputStream(uri)
            ?: error("无法读取所选音频")
        input.use { source -> target.outputStream().use { sink -> source.copyTo(sink) } }
        require(target.length() > 0) { "所选音频为空文件" }

        RestSoundRef.local(fileName) to displayName
    }.onFailure { Timber.w(it, "导入自定义提示音失败") }

    /** 把 `local:<文件名>` 还原成内部存储文件；非本地来源返回 null */
    fun fileFor(context: Context, ref: String): File? =
        ref.takeIf(RestSoundRef::isLocal)
            ?.let { File(context.filesDir, RestSoundRef.fileName(it)) }
            // 防止备份/外部输入构造出 ../ 之类路径逃出 filesDir
            ?.takeIf { it.parentFile == context.filesDir }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            }
    }.getOrNull()
}

/**
 * 休息提示音播放器。
 *
 * 用平台 [MediaPlayer] 而不是 `Ringtone`：后者不支持循环，且无法自定义播放时长。
 * MediaPlayer 直接吃系统解码器，因此 mp3 / m4a / aac / ogg / wav / flac 等常见格式
 * 都无需引入第三方解码库。
 *
 * 同一实例由 Hilt 单例提供，训练页的前台服务与"停止响铃"广播接收器共用，
 * 后者才能真的把正在播的铃声掐掉。
 */
class AlarmSoundPlayer(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var player: MediaPlayer? = null

    /** prepareAsync 期间也算"正在响"，否则前台服务的看门狗会在起播前就把自己关掉 */
    @Volatile
    private var starting = false

    val isPlaying: Boolean
        get() = starting || runCatching { player?.isPlaying == true }.getOrDefault(false)

    /**
     * 开始播放。
     *
     * 自定义铃声读不了（文件被删、URI 失效、编码不支持）时自动回退系统默认闹铃音：
     * 组间休息的提示宁可响"错"的铃声，也不能变成完全静音。
     *
     * @return 是否成功起播；false 表示连系统默认音都不可用。
     */
    fun play(ref: String?, loop: Boolean, onFinished: (() -> Unit)? = null): Boolean {
        stop()
        val mp = MediaPlayer()
        player = mp

        if (!runCatching { configureDataSource(mp, ref) }.isSuccess) {
            Timber.w("自定义提示音不可用，回退系统默认闹铃音")
            runCatching {
                mp.reset()
                mp.setDataSource(context, defaultAlarmUri() ?: error("系统无可用闹铃音"))
            }.onFailure {
                stop()
                return false
            }
        }

        starting = true
        return runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.isLooping = loop
            mp.setOnPreparedListener { prepared ->
                starting = false
                // prepare 完成时用户可能已经点了"停止响铃"，此时 player 已被置空
                runCatching { prepared.start() }.onFailure { stop() }
            }
            mp.setOnCompletionListener {
                // 只有非循环播放会走到这里；让调用方（前台服务）收尾、撤掉通知
                val callback = onFinished
                stop()
                callback?.invoke()
            }
            mp.setOnErrorListener { _, what, extra ->
                starting = false
                Timber.w("提示音播放出错 what=%d extra=%d", what, extra)
                true
            }
            // prepareAsync：content:// 来自别的应用时，同步 prepare 会卡住主线程
            mp.prepareAsync()
            true
        }.onFailure {
            Timber.w(it, "播放休息提示音失败")
            stop()
        }.getOrDefault(false)
    }

    fun stop() {
        starting = false
        val current = player ?: return
        player = null
        runCatching { if (current.isPlaying) current.stop() }
        runCatching { current.release() }
    }

    /**
     * 语音播报期间把闹铃压低（audio ducking），播完恢复。
     *
     * 闹铃走 USAGE_ALARM，音量本来就大，和 TTS 同时播会完全掩蔽语音内容。
     * 成熟做法是让后者请求 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`；但两个音源都在
     * 本应用手里，直接调 [MediaPlayer.setVolume] 更确定、也不受系统音频焦点策略影响。
     *
     * TTS 的完成回调跑在引擎的 binder 线程上，而 MediaPlayer 不该跨线程乱调，
     * 所以统一 post 回主线程；播放器已释放时 setVolume 会抛异常，吞掉即可。
     */
    fun duck(enabled: Boolean) {
        mainHandler.post {
            val volume = if (enabled) DUCK_VOLUME else 1f
            runCatching { player?.setVolume(volume, volume) }
        }
    }

    private fun configureDataSource(mp: MediaPlayer, ref: String?) {
        when {
            ref == null -> mp.setDataSource(context, defaultAlarmUri() ?: error("系统无可用闹铃音"))

            RestSoundRef.isLocal(ref) -> {
                val file = RestSoundStore.fileFor(context, ref)
                    ?.takeIf { it.exists() && it.length() > 0 }
                    ?: error("本地提示音文件不存在")
                mp.setDataSource(file.absolutePath)
            }

            else -> mp.setDataSource(context, Uri.parse(ref))
        }
    }

    private fun defaultAlarmUri(): Uri? =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    private companion object {
        /** 压低到 12%：仍能听见闹铃在响，但不会盖过语音内容 */
        const val DUCK_VOLUME = 0.12f
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AlarmSoundModule {

    @Provides
    @Singleton
    fun provideAlarmSoundPlayer(@ApplicationContext context: Context): AlarmSoundPlayer =
        AlarmSoundPlayer(context)
}
