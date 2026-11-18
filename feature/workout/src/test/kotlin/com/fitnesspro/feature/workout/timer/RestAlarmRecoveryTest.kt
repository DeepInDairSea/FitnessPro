package com.fitnesspro.feature.workout.timer

import com.fitnesspro.core.data.workout.ActiveRestSnapshot
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * 闹钟必须以「上一组完成时写进 DB 的绝对结束时刻」为唯一时间源重排。
 * 旧版没有这条路径，闹钟被 ROM 清掉 / 设置开关变化后就只剩静默丢弃，
 * 表现为「倒计时结束不响铃」「开关拨一下要等下一组才响」。
 */
class RestAlarmRecoveryTest {

    private val sessionManager = mockk<WorkoutSessionManager>()
    private val scheduler = mockk<RestAlarmScheduler>(relaxed = true)
    private val recovery = RestAlarmRecovery(sessionManager, scheduler)

    private fun snapshot(
        endsAt: Long?,
        pausedRemainingMs: Long? = null,
    ) = ActiveRestSnapshot(
        sessionId = 7L,
        endsAtEpochMs = endsAt,
        plannedSeconds = 90,
        pausedRemainingMs = pausedRemainingMs,
        exerciseName = "卧推",
        nextSetHint = "110.23 lb × 8",
    )

    @Test
    fun `活跃休息按 DB 的绝对结束时刻重排 不重算时间`() {
        val endsAt = System.currentTimeMillis() + 90_000L
        coEvery { sessionManager.activeRestSnapshot() } returns snapshot(endsAt)

        runBlocking { recovery.rescheduleFromDb() }

        verify(exactly = 1) {
            scheduler.schedule(endsAt, "卧推", "110.23 lb × 8")
        }
    }

    @Test
    fun `已过期的休息不补排 避免几小时后打开 App 突然响`() {
        val endsAt = System.currentTimeMillis() - 5_000L
        coEvery { sessionManager.activeRestSnapshot() } returns snapshot(endsAt)

        runBlocking { recovery.rescheduleFromDb() }

        verify(exactly = 0) { scheduler.schedule(any(), any(), any()) }
    }

    @Test
    fun `暂停中的休息不排闹钟`() {
        coEvery { sessionManager.activeRestSnapshot() } returns
            snapshot(System.currentTimeMillis() + 90_000L, pausedRemainingMs = 45_000L)

        runBlocking { recovery.rescheduleFromDb() }

        verify(exactly = 0) { scheduler.schedule(any(), any(), any()) }
    }

    @Test
    fun `没有活跃休息时不排也不取消 免得掐掉正在响的提示`() {
        coEvery { sessionManager.activeRestSnapshot() } returns null

        runBlocking { recovery.rescheduleFromDb() }

        verify(exactly = 0) { scheduler.schedule(any(), any(), any()) }
        verify(exactly = 0) { scheduler.cancel() }
    }
}
