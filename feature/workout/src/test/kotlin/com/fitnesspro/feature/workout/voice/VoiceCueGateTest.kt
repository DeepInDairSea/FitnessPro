package com.fitnesspro.feature.workout.voice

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
