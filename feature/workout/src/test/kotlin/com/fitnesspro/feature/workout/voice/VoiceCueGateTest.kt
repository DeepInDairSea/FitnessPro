package com.fitnesspro.feature.workout.voice

import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.feature.workout.cardio.guessCardioActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 语音教练的「不啰嗦」规则：同一事件只念一次，贴太近的两个事件只念一句。 */
class VoiceCueGateTest {

    @Test
    fun `同一个光标事件只播一次`() {
        val gate = VoiceCueGate()
        assertTrue(gate.shouldSpeak("s1:e1:0:INTRO", 1_000L))
        assertFalse(gate.shouldSpeak("s1:e1:0:INTRO", 9_000L))
    }

    @Test
    fun `完成一组紧跟下一组开始 只播前面那一句`() {
        val gate = VoiceCueGate(minIntervalMs = 2_500L)
        assertTrue(gate.shouldSpeak("s1:e1:0:DONE", 1_000L))
        assertFalse(gate.shouldSpeak("s1:e1:1:START", 1_100L))
        // 过了节流窗口，不同事件可以再播
        assertTrue(gate.shouldSpeak("s1:e1:1:START", 4_000L))
    }

    @Test
    fun `换动作是高优先级 可以越过节流但不越过去重`() {
        val gate = VoiceCueGate()
        assertTrue(gate.shouldSpeak("s1:e2:0:INTRO", 1_000L, force = true))
        assertFalse(gate.shouldSpeak("s1:e2:0:INTRO", 1_001L, force = true))
    }

    @Test
    fun `reset 后新会话从头开始播`() {
        val gate = VoiceCueGate()
        assertTrue(gate.shouldSpeak("s1:e1:0:INTRO", 1_000L, force = true))
        gate.reset()
        assertTrue(gate.shouldSpeak("s2:e1:0:INTRO", 1_001L))
    }

    @Test
    fun `LRU 只记住最近若干个 key`() {
        val gate = VoiceCueGate(minIntervalMs = 0L, rememberedKeys = 2)
        assertTrue(gate.shouldSpeak("a", 1L))
        assertTrue(gate.shouldSpeak("b", 2L))
        assertTrue(gate.shouldSpeak("c", 3L))
        // "a" 被挤出，允许再播；"c" 仍在窗口内
        assertTrue(gate.shouldSpeak("a", 4L))
        assertFalse(gate.shouldSpeak("c", 5L))
    }
}

/** 有氧类型猜测与标定参数：决定默认用不用 GPS、速度上限多宽。 */
class CardioActivityGuessTest {

    @Test
    fun `动作名能推断出默认有氧类型`() {
        assertEquals(CardioActivity.CYCLING, guessCardioActivity("骑行"))
        assertEquals(CardioActivity.WALKING, guessCardioActivity("散步 / 快走"))
        assertEquals(CardioActivity.HIKING, guessCardioActivity("登山徒步"))
        assertEquals(CardioActivity.TREADMILL, guessCardioActivity("跑步机"))
        assertEquals(CardioActivity.SWIMMING, guessCardioActivity("游泳"))
        assertEquals(CardioActivity.OUTDOOR_RUN, guessCardioActivity("户外跑步"))
        assertEquals(CardioActivity.OUTDOOR_RUN, guessCardioActivity("卧推"))
    }

    @Test
    fun `速度上限按运动类型区分 骑行比跑步宽`() {
        assertTrue(CardioActivity.CYCLING.maxPlausibleSpeedMps > CardioActivity.WALKING.maxPlausibleSpeedMps)
        assertTrue(CardioActivity.TREADMILL.usesStepFallback)
        assertFalse(CardioActivity.CYCLING.usesStepFallback)
        assertEquals(CardioActivity.HIKING, CardioActivity.fromKey("HIKING"))
        assertEquals(null, CardioActivity.fromKey("NOT_A_SPORT"))
    }
}
