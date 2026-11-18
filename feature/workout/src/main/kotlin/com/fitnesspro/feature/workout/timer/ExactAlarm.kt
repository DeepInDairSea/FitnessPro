package com.fitnesspro.feature.workout.timer

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import timber.log.Timber

/**
 * 精确闹钟权限的检查与引导。
 *
 * Android 12 起，`setAlarmClock` / `setExactAndAllowWhileIdle` 都需要
 * `SCHEDULE_EXACT_ALARM`；而 Android 13 起这个权限**默认不授予**，必须由用户
 * 在系统设置里手动开启。没开时调用直接抛 SecurityException —— 于是闹钟注册失败，
 * 或者被降级成非精确闹钟（Doze 下可能晚几分钟甚至不响）。
 * 这正是用户说的「响铃不是每次都触发」。
 *
 * 现在到点提醒的**主路径**是前台服务自己等到点（进程活着就必响，见
 * [RestAlarmSoundService]），这个权限只影响「进程被系统杀掉」时的兜底路径，
 * 所以不阻塞训练，只提示一次并给一个跳转入口。
 */
object ExactAlarm {

    /** 是否已拿到精确闹钟权限 */
    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    /** 跳到系统的「闹钟和提醒」授权页 */
    fun request(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }.onFailure { Timber.w(it, "打开精确闹钟授权页失败") }
    }
}
