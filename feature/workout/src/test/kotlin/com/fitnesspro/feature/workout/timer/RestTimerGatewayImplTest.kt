package com.fitnesspro.feature.workout.timer

import android.content.Context
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * 跳过 / 暂停 / 结束休息时，上一轮到点提示必须一起停掉，
 * 否则训练页会一直挂着"停止响铃"按钮、铃声还在后台循环。
 *
 * 另外锁住「到点提醒走前台服务」这条主路径：休息一开始就要把服务拉起来，
 * 否则又退回不可靠的 AlarmManager 调度（用户报"响铃不是每次都触发"）。
 */
class RestTimerGatewayImplTest {

    @Test
    fun `cancel 同时停止统一提示状态`() {
        val context = mockk<Context>(relaxed = true)
        val notifier = mockk<RestTimerNotifier>(relaxed = true)
        val scheduler = mockk<RestAlarmScheduler>(relaxed = true)
        val alert = mockk<RestAlertController>(relaxed = true)
        val gateway = RestTimerGatewayImpl(context, notifier, scheduler, alert)

        runBlocking { gateway.cancel() }

        verify(exactly = 1) { alert.stop() }
        verify(exactly = 1) { notifier.cancelRinging() }
        verify(exactly = 1) { scheduler.cancel() }
    }

    @Test
    fun `start 不掐断正在响的提示 由新一轮休息的通知逻辑负责`() {
        val context = mockk<Context>(relaxed = true)
        val notifier = mockk<RestTimerNotifier>(relaxed = true)
        val scheduler = mockk<RestAlarmScheduler>(relaxed = true)
        val alert = mockk<RestAlertController>(relaxed = true)
        val gateway = RestTimerGatewayImpl(context, notifier, scheduler, alert)

        runBlocking {
            gateway.start(
                com.fitnesspro.core.model.RestState.Running(
                    endsAtEpochMs = System.currentTimeMillis() + 90_000,
                    plannedSeconds = 90,
                ),
            )
        }

        verify(exactly = 1) { notifier.showRunning(any()) }
        verify(exactly = 0) { alert.stop() }
        // 闹钟仍然注册：当进程被系统杀掉时靠它兜底
        verify(exactly = 1) { scheduler.schedule(any(), any(), any()) }
    }
}
