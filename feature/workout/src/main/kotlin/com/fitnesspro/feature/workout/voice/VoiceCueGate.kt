package com.fitnesspro.feature.workout.voice

/**
 * 语音教练的「不啰嗦」闸门。
 *
 * 成熟健身 App（Keep / 乐刻 / 步道乐跑）的语音都不是逐个事件硬播，而是：
 *  - **去重**：同一个 (会话, 动作, 组, 事件) 只播一次。Compose 重组、Room Flow
 *    多次发射、页面重建都会让观察器重复收到同一个光标，不去重会连着念三遍；
 *  - **节流**：两个事件贴得太近（比如"完成一组"后面紧跟"下一组开始"）只播一句，
 *    避免一句话被另一句打断，也避免盖过用户正在听的音乐；
 *  - **优先级**：换动作是强意图，可以越过节流并打断上一句（force）。
 *
 * 纯 Kotlin、不依赖 Android，便于单测覆盖快速连点与来回切换。
 */
class VoiceCueGate(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val rememberedKeys: Int = 64,
) {

    private val spoken = LinkedHashSet<String>()
    private var lastSpokenAtMs = Long.MIN_VALUE

    /**
     * @param key 语义去重键，建议 `sessionId:exerciseId:setIndex:kind`
     * @param force 高优先级事件：跳过节流窗口（但不跳过去重）
     */
    @Synchronized
    fun shouldSpeak(key: String, nowMs: Long, force: Boolean = false): Boolean {
        if (key in spoken) return false
        if (!force && lastSpokenAtMs != Long.MIN_VALUE && nowMs - lastSpokenAtMs < minIntervalMs) {
            return false
        }
        remember(key)
        lastSpokenAtMs = nowMs
        return true
    }

    /** 新会话 / 总开关重新打开时清空，保证"这次训练"从头开始播 */
    @Synchronized
    fun reset() {
        spoken.clear()
        lastSpokenAtMs = Long.MIN_VALUE
    }

    private fun remember(key: String) {
        spoken.add(key)
        while (spoken.size > rememberedKeys) {
            val oldest = spoken.iterator().next()
            spoken.remove(oldest)
        }
    }

    companion object {
        /** 两句之间的最小间隔：一句话通常 2~4 秒，2.5 秒能挡住"完成→下一组"连播 */
        const val DEFAULT_MIN_INTERVAL_MS = 2_500L
    }
}
