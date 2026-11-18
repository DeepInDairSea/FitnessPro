package com.fitnesspro.core.model

/**
 * 休息结束提示音在 DataStore 里的存储表示。
 *
 * 只有三种形态，全部用一个可空字符串表达，避免为了"用户选过几次铃声"做数据库迁移：
 *  - `null`：系统默认闹铃音（`RingtoneManager.getDefaultUri(TYPE_ALARM)`）
 *  - `content://...`：手机自带铃声，由系统铃声选择器返回，直接交给播放器读取
 *  - `local:<文件名>`：从文件管理器选的 mp3/m4a/ogg/wav 等，已**复制**进 app 内部存储
 *
 * 选本地音频时复制而不是保存 `content://` Uri，是为了不依赖 SAF 的持久授权：
 * 用户清了"允许访问"或换设备恢复备份后，Uri 会失效，闹铃就变成静音。
 */
object RestSoundRef {
    const val LOCAL_PREFIX = "local:"

    /** 内部存储音频的固定文件名前缀；换铃声时先删掉同前缀的旧文件 */
    const val LOCAL_FILE_BASE = "rest_alarm_sound"

    fun local(fileName: String): String = "$LOCAL_PREFIX$fileName"

    fun isLocal(raw: String?): Boolean = raw != null && raw.startsWith(LOCAL_PREFIX)

    fun fileName(raw: String): String = raw.removePrefix(LOCAL_PREFIX)
}
