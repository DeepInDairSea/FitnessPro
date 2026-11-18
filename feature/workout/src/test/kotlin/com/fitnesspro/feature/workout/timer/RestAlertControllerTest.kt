package com.fitnesspro.feature.workout.timer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fitnesspro.core.media.sound.AlarmSoundPlayer
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RestAlertControllerTest {

    private lateinit var context: Context
    private lateinit var player: AlarmSoundPlayer
    private lateinit var tts: RestTtsAnnouncer
    private lateinit var controller: RestAlertController

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        player = mockk(relaxed = true)
        tts = mockk(relaxed = true)
        controller = RestAlertController(context, player, tts)
    }

    @Test
    fun `初始状态不响 训练页不显示停止按钮`() = runBlocking {
        assertFalse(controller.isAlerting.first())
    }

    @Test
    fun `连续多轮 begin stop 状态不叠加 且最后一轮为准`() = runBlocking {
        controller.begin()
        assertTrue(controller.isAlerting.first())
        // 同一轮里重复 begin：连点两次闹钟也不能叠出两个浮层
        controller.begin()
        assertTrue(controller.isAlerting.first())

        controller.stop()
        assertFalse(controller.isAlerting.first())
        // 连点两次"停止"同样是幂等的
        controller.stop()
        assertFalse(controller.isAlerting.first())

        // 快速隐藏→再显示（用户刚停掉又开始下一组）：最终必须是显示
        controller.begin()
        assertTrue(controller.isAlerting.first())
    }

    @Test
    fun `stop 是唯一停止入口 会同时掐掉声音 语音与 duck`() {
        controller.begin()
        controller.stop()

        verify(exactly = 1) { player.stop() }
        verify(exactly = 1) { player.duck(false) }
        verify(exactly = 1) { tts.stop() }
    }

    @Test
    fun `从未开始提示时调用 stop 也不会抛异常`() {
        controller.stop()
        assertFalse(runBlocking { controller.isAlerting.first() })
    }

    @Test
    fun `同一轮休息的重复投递只认第一次`() {
        val endsAt = 1_700_000_000_000L
        assertTrue(controller.claimRestFinished(endsAt))
        assertFalse(controller.claimRestFinished(endsAt))
        // 用户手动停止后也不该再因重复投递响一遍
        controller.stop()
        assertFalse(controller.claimRestFinished(endsAt))
    }

    @Test
    fun `新一轮休息的 endsAt 不同 可以再次响`() {
        assertTrue(controller.claimRestFinished(1_700_000_000_000L))
        assertTrue(controller.claimRestFinished(1_700_000_180_000L))
    }
}
