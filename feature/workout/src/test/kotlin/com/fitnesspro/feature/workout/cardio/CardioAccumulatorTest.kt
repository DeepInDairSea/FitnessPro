package com.fitnesspro.feature.workout.cardio

import com.fitnesspro.core.model.CardioActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「数据准确」的回归测试：GPS 漂移、静止抖动、瞬移、传感器重启都要被挡住，
 * 否则 5 公里会被记成 8 公里，或者慢走一公里被记成 0 米。
 */
class CardioAccumulatorTest {

    private fun fix(
        lat: Double,
        elapsed: Long,
        accuracy: Float = 5f,
        lon: Double = 121.0,
    ) = GeoFix(lat, lon, accuracy, elapsed, "gps")

    // 赤道附近 1° 纬度 ≈ 111.195 km（Haversine 用平均地球半径）
    @Test
    fun `Haversine 距离与已知大地测量值一致`() {
        val d = GeoMath.haversineMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111_195.0, d, 2.0)
        val e = GeoMath.haversineMeters(0.0, 0.0, 0.0, 1.0)
        assertEquals(111_195.0, e, 2.0)
        assertEquals(0.0, GeoMath.haversineMeters(31.0, 121.0, 31.0, 121.0), 0.0001)
    }

    @Test
    fun `第一个定位点只做锚点 不把开始前的位移算进来`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        assertFalse(acc.accept(fix(31.0, 0L)))
        assertEquals(0, acc.acceptedFixCount())
        assertEquals(0.0, acc.snapshot(0L, 0, 0L).distanceMeters, 0.0001)
    }

    @Test
    fun `静止抖动不计距离 但锚点不跟着挪 慢走仍能累计`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        // 1.1m：远小于停留半径（精度 5m → 10m），视为 GPS 抖动
        assertFalse(acc.accept(fix(31.00001, 2_000L)))
        assertEquals(0.0, acc.snapshot(2_000L, 0, 2_000L).distanceMeters, 0.0001)

        // 关键是锚点还在 31.0：真实走了 11m 时不会只算 10m
        assertTrue(acc.accept(fix(31.0001, 4_000L)))
        val expected = GeoMath.haversineMeters(31.0, 121.0, 31.0001, 121.0)
        assertEquals(expected, acc.snapshot(4_000L, 0, 4_000L).distanceMeters, 0.0001)
    }

    @Test
    fun `精度差 无效坐标 时间倒退的点全部丢弃`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        assertFalse(acc.accept(fix(31.0, 0L, accuracy = 100f)))
        assertFalse(acc.accept(fix(0.0, 0L, lon = 0.0)))
        assertFalse(acc.accept(fix(31.0, 0L, accuracy = 0f)))

        acc.accept(fix(31.0, 5_000L))
        assertFalse(acc.accept(fix(31.0001, 4_000L))) // elapsedRealtime 倒退
        assertEquals(0, acc.acceptedFixCount())
    }

    @Test
    fun `一次 GPS 瞬移不会把 5 公里跑成 8 公里`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        // 2 秒内跳 1.1km = 556 m/s，远超跑步生理上限
        assertFalse(acc.accept(fix(31.01, 2_000L)))
        assertEquals(0.0, acc.snapshot(2_000L, 0, 2_000L).distanceMeters, 0.0001)

        // 骑行上限更宽，同样这一段仍不该通过（22 m/s 上限）
        val bike = CardioAccumulator(CardioActivity.CYCLING)
        bike.accept(fix(31.0, 0L))
        assertFalse(bike.accept(fix(31.001, 2_000L))) // 111m / 2s = 55m/s > 22
        bike.accept(fix(31.0001, 3_000L)) // 11m / 3s ≈ 3.7m/s，正常
        assertTrue(bike.acceptedFixCount() == 1)
    }

    @Test
    fun `超过 8 秒没有有效位移 当前速度归零`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        assertTrue(acc.accept(fix(31.0001, 2_000L)))
        assertTrue(acc.snapshot(3_000L, 0, 3_000L).currentSpeedMps > 0.0)
        assertEquals(0.0, acc.snapshot(20_000L, 0, 20_000L).currentSpeedMps, 0.0001)
    }

    @Test
    fun `室内无 GPS 时用步数估距离 并明确标记为估算`() {
        val acc = CardioAccumulator(CardioActivity.TREADMILL)
        val s = acc.snapshot(60_000L, steps = 1_000, nowElapsedMs = 60_000L)
        assertEquals(780.0, s.distanceMeters, 0.0001)
        assertTrue(s.distanceIsEstimated)
        assertFalse(s.hasGpsFix)
        assertEquals(76, s.paceSecPerKm)
    }

    @Test
    fun `室内一旦拿到有效 GPS 点 就不再用步幅估算`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        acc.accept(fix(31.0001, 2_000L))
        val s = acc.snapshot(2_000L, steps = 1_000, nowElapsedMs = 2_000L)
        assertFalse(s.distanceIsEstimated)
        assertTrue(s.distanceMeters > 0.0 && s.distanceMeters < 100.0)
    }

    @Test
    fun `距离不足 10 米时不给配速 避免 0 或天文数字`() {
        assertNull(CardioSnapshot(distanceMeters = 5.0, elapsedMs = 60_000L).paceSecPerKm)
        assertNull(CardioSnapshot(distanceMeters = 1000.0, elapsedMs = 0L).paceSecPerKm)
    }

    @Test
    fun `步数传感器是开机累计值 取增量而不是直接显示`() {
        assertEquals(0 to 100f, StepCounter.delta(100f, null))
        assertEquals(50 to 100f, StepCounter.delta(150f, 100f))
    }

    @Test
    fun `设备重启导致计数归零时重新取基线 不出现负步数`() {
        assertEquals(0 to 8f, StepCounter.delta(8f, 100_000f))
        assertEquals(0 to 0f, StepCounter.delta(-1f, null))
    }

    @Test
    fun `平均速度用累计距离除以时长 不是瞬时速度`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        acc.accept(fix(31.0001, 2_000L))
        val s = acc.snapshot(10_000L, 0, 2_000L)
        assertEquals(s.distanceMeters * 1000.0 / 10_000.0, s.averageSpeedMps, 0.000_001)
    }

    // ---- 「原地不动数字还在涨」的回归 ----

    @Test
    fun `原地不动时 GPS 随机游走十分钟 距离保持为 0`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        // 每 2 秒一个点，在 ±8m 内来回游走；旧实现每次跨过 4m 就累加并挪锚点，
        // 十分钟能凭空多出几百米。新实现的簇心不动，这些点始终没离开停留半径。
        val offsets = doubleArrayOf(
            0.00005, -0.00002, 0.00006, -0.00005, 0.00001,
            0.00007, -0.00006, 0.00003, -0.00001, 0.00004,
        )
        var t = 2_000L
        repeat(50) { i ->
            acc.accept(fix(31.0 + offsets[i % offsets.size], t))
            t += 2_000L
        }
        val s = acc.snapshot(t, 0, t)
        assertEquals(0.0, s.distanceMeters, 0.0001)
        assertEquals(0, acc.acceptedFixCount())
        assertEquals(0.0, s.currentSpeedMps, 0.0001)
        assertNull(s.currentPaceSecPerKm)
        assertNull(s.paceSecPerKm)
        assertFalse(s.isMoving)
        assertTrue("稳定静止后服务应冻结步数", acc.isStationary(t))
    }

    @Test
    fun `精度差时停留半径随 accuracy 放大 多路径噪声不算移动`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L, accuracy = 5f))
        // 精度 20m → 半径 40m；15m 的跳动是典型室内多路径噪声，不该计距离
        acc.accept(fix(31.00015, 2_000L, accuracy = 20f))
        assertEquals(0.0, acc.snapshot(2_000L, 0, 2_000L).distanceMeters, 0.0001)
    }

    @Test
    fun `定位冷启动缓慢收敛不算移动 也不会在收敛完成时补一截假距离`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        // 30 秒才漂 12m（0.4 m/s），离簇但远低于移动速度下限
        acc.accept(fix(31.00011, 30_000L))
        assertEquals(0.0, acc.snapshot(30_000L, 0, 30_000L).distanceMeters, 0.0001)
    }

    @Test
    fun `真正走出停留区后恢复移动 且配速有合理值`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        // 3 秒走 11m ≈ 3.7 m/s（跑步），离开簇半径且未超上限
        assertTrue(acc.accept(fix(31.0001, 3_000L)))
        val s = acc.snapshot(3_000L, 120, 3_000L)
        assertTrue(s.distanceMeters > 0.0)
        assertTrue(s.isMoving)
        assertTrue(s.currentSpeedMps > 0.0)
        assertNotNullPace(s.currentPaceSecPerKm)
        assertFalse("已判定移动，步数不该被冻结", acc.isStationary(3_000L))
    }
}

private fun assertNotNullPace(pace: Int?) {
    assertTrue("移动时应给出当前配速", pace != null && pace in 60..1_800)
}
