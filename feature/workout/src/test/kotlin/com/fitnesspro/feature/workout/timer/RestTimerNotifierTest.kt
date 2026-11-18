package com.fitnesspro.feature.workout.timer

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fitnesspro.core.media.sound.AlarmSoundPlayer
import com.fitnesspro.core.model.RestState
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D18：RestTimerNotifier 测试（Robolectric 提供 Context / NotificationManager / 资源）。
 * 聚焦休息结束通知渠道的注册与调用不崩溃。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RestTimerNotifierTest {

    private lateinit var context: Context
    private lateinit var notifier: RestTimerNotifier

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val actions = mockk<RestTimerActions>(relaxed = true)
        val player = AlarmSoundPlayer(context)
        val alertController = RestAlertController(context, player, RestTtsAnnouncer(context))
        notifier = RestTimerNotifier(context, actions, alertController)
    }

    @Test
    fun showFinished_doesNotThrow() {
        notifier.showFinished("卧推", "下一组 12 次")
    }

    @Test
    fun cancelAll_doesNotThrow() {
        // 先触发结束通知，再清理，验证通知生命周期的两半都不崩溃
        notifier.showFinished("卧推", "下一组 12 次")
        notifier.cancelAll()
    }

    @Test
    fun `新一轮休息应撤掉上一轮的结束通知`() {
        notifier.ensureChannels()
        notifier.showFinished("卧推", "下一组 12 次")
        notifier.showRunning(
            RestState.Running(
                endsAtEpochMs = System.currentTimeMillis() + 90_000,
                plannedSeconds = 90,
            )
        )

        val nm = context.getSystemService(NotificationManager::class.java)
        val ids = nm.activeNotifications.map { it.id }
        assertFalse(
            "旧的『休息结束』通知不该与新的倒计时并存",
            RestTimerNotifier.NOTIFICATION_ID_FINISHED in ids,
        )
        assertTrue(
            "新的组间休息通知应该存在",
            RestTimerNotifier.NOTIFICATION_ID_RUNNING in ids,
        )
    }

    @Test
    fun `响铃通知带停止按钮且常驻不可滑掉`() {
        val notification = notifier.buildRingingNotification()
        assertNotNull("必须有『停止响铃』按钮", notification.actions)
        assertEquals(1, notification.actions.size)
        assertTrue(notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(RestTimerNotifier.CHANNEL_RINGING, notification.channelId)
    }

    @Test
    fun `休息结束通知也带停止响铃按钮`() {
        notifier.ensureChannels()
        notifier.showFinished("卧推", "下一组 12 次")
        val nm = context.getSystemService(NotificationManager::class.java)
        val finished = nm.activeNotifications
            .first { it.id == RestTimerNotifier.NOTIFICATION_ID_FINISHED }
            .notification
        assertEquals("停止响铃 + 延长 30 秒", 2, finished.actions.size)
    }

    @Test
    fun `cancelAll 会一并撤掉响铃通知`() {
        notifier.ensureChannels()
        notifier.buildRingingNotification().let {
            androidx.core.app.NotificationManagerCompat.from(context).notify(
                RestTimerNotifier.NOTIFICATION_ID_RINGING,
                it,
            )
        }
        notifier.cancelAll()
        val ids = context.getSystemService(NotificationManager::class.java)
            .activeNotifications.map { it.id }
        assertFalse(RestTimerNotifier.NOTIFICATION_ID_RINGING in ids)
    }
}
