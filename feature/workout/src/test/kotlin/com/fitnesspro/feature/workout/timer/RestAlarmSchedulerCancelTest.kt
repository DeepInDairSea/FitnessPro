package com.fitnesspro.feature.workout.timer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * 回归「倒计时结束不响铃」最直接的那一处 bug：
 * 旧版 `cancel()` 用 `buildPendingIntent(0L, "", "")` + FLAG_UPDATE_CURRENT，
 * Intent.filterEquals 忽略 extras，于是把同一个 PendingIntentRecord 的
 * EXTRA_ENDS_AT 改成了 0；厂商 ROM 里残留的闹钟到点带着错 token 投递，
 * 被接收器的严格相等校验静默丢弃。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RestAlarmSchedulerCancelTest {

    @Test
    fun `cancel 不会把已注册闹钟的 endsAt token 覆写成 0`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scheduler = RestAlarmScheduler(context, RestTimerActions(context))
        val endsAt = 1_700_000_000_000L

        scheduler.schedule(endsAt, "卧推", "110.23 lb × 8")
        val pendingIntent = existingAlarmIntent(context)
        assertNotNull("schedule 之后应该存在一个休息闹钟 PendingIntent", pendingIntent)
        assertEquals(endsAt, endsAtTokenOf(pendingIntent!!))

        scheduler.cancel()
        // 取消闹钟可以，但绝不能顺手改写它冻结的 extras
        assertEquals(endsAt, endsAtTokenOf(pendingIntent))
    }

    @Test
    fun `注册用 DB 的绝对结束时刻 且只保留一个闹钟`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scheduler = RestAlarmScheduler(context, RestTimerActions(context))
        val shadowAlarm = Shadows.shadowOf(
            context.getSystemService(android.app.AlarmManager::class.java),
        )
        val endsAt = System.currentTimeMillis() + 90_000L

        // 模拟 logSet + Recovery + 训练页进入重复调用 schedule：
        // 必须始终注册到同一个绝对时刻，绝不能 now + plannedSeconds 越推越晚。
        scheduler.schedule(endsAt, "卧推", "第 2 组")
        scheduler.schedule(endsAt, "卧推", "第 2 组")
        scheduler.schedule(endsAt, "卧推", "第 2 组")

        val alarm = shadowAlarm.nextScheduledAlarm
        assertNotNull("应该有已注册的休息闹钟", alarm)
        assertEquals(endsAt, alarm!!.triggerAtTime)
    }

    private fun existingAlarmIntent(context: Context): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            RestTimerActions.REQUEST_REST_ALARM,
            Intent(context, RestAlarmReceiver::class.java)
                .setAction(RestTimerActions.ACTION_FINISHED),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun endsAtTokenOf(pendingIntent: PendingIntent): Long =
        Shadows.shadowOf(pendingIntent).savedIntent
            .getLongExtra(RestTimerActions.EXTRA_ENDS_AT, -1L)
}
