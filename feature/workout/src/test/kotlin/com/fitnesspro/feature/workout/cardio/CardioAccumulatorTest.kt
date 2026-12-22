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

        // 关键是簇心还在 31.0：真实走远时不会只算半径内的那截。
        // 第一个出圈点只当候选，下一个同向点确认后才计距离（挡静止游走）。
        assertFalse(acc.accept(fix(31.0001, 4_000L)))
        assertTrue(acc.accept(fix(31.00015, 6_000L)))
        val expected = GeoMath.haversineMeters(31.0, 121.0, 31.00015, 121.0)
        assertEquals(expected, acc.snapshot(6_000L, 0, 6_000L).distanceMeters, 0.0001)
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
        assertFalse(bike.accept(fix(31.0001, 3_000L))) // 11m / 3s ≈ 3.7m/s，出圈候选
        assertTrue(bike.accept(fix(31.0002, 4_000L))) // 下一点同向，确认真实移动
        assertTrue(bike.acceptedFixCount() == 1)
    }

    @Test
    fun `超过 8 秒没有有效位移 当前速度归零`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        assertFalse(acc.accept(fix(31.0001, 2_000L))) // 出圈候选
        assertTrue(acc.accept(fix(31.0002, 3_000L))) // 同向确认
        assertTrue(acc.snapshot(3_000L, 0, 3_000L).currentSpeedMps > 0.0)
        // 判定静止的窗口从 8 秒放宽到 20 秒：散步低频出点不该被当成停下
        assertEquals(0.0, acc.snapshot(40_000L, 0, 40_000L).currentSpeedMps, 0.0001)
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
        assertFalse(acc.accept(fix(31.0001, 2_000L)))
        assertTrue(acc.accept(fix(31.0002, 3_000L)))
        val s = acc.snapshot(3_000L, steps = 1_000, nowElapsedMs = 3_000L)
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
    fun `停留区里连续被压掉的点不会让离簇速度虚高而误判瞬移`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        // 31° 纬度上 11.09m ≈ 0.0001°
        fun atMeters(m: Double) = 31.0 + m * 0.0001 / 11.09
        acc.accept(fix(31.0, 0L))

        // 以 3m/s 匀速跑：第 1 秒 3m 在 5m 半径内；第 2 秒出圈只做候选；
        // 第 3 秒同向确认后计入 9m。速度按「离簇心 3 秒」算，不是距上一点的 1 秒。
        assertFalse(acc.accept(fix(atMeters(3.0), 1_000L)))
        assertFalse(acc.accept(fix(atMeters(6.0), 2_000L)))
        assertTrue("以 9m ÷ 3s = 3m/s 应判定为真实移动", acc.accept(fix(atMeters(9.0), 3_000L)))
        val s = acc.snapshot(3_000L, 0, 3_000L)
        assertTrue("距离应累计 ${s.distanceMeters}m", s.distanceMeters in 7.0..11.0)
        assertTrue("速度应接近 3m/s，实际 ${s.currentSpeedMps}", s.currentSpeedMps in 2.0..4.5)
        assertNotNullPace(s.currentPaceSecPerKm)
    }

    @Test
    fun `步数分批暴涨时按速率限流_27秒不会冒出351步`() {
        val limiter = StepRateLimiter()
        var total = 0
        // 每批 50 步都低于单次上限，但连续 27 秒就是 1350 步 —— 生理上不可能
        for (second in 1..27) {
            total += limiter.accept(50, second * 1_000L)
        }
        assertTrue(
            "27 秒最多约 95 步，实际 $total；13 步/秒必须被限掉",
            total in 1..110,
        )
    }

    @Test
    fun `户外散步没有GPS位移但有步数时按步幅估算并标注`() {
        val acc = CardioAccumulator(CardioActivity.WALKING)
        acc.accept(fix(31.0, 0L))

        val s = acc.snapshot(15_000L, steps = 20, nowElapsedMs = 15_000L)
        assertTrue("有步数却一直 0.00 km 比估算值更糟", s.distanceMeters > 0.0)
        assertTrue(s.distanceIsEstimated)
        assertEquals(20 * 0.68, s.distanceMeters, 0.01)
        assertTrue(s.isMoving)
    }

    @Test
    fun `散步每秒1_4米连续30秒_距离持续增长且配速稳定`() {
        val acc = CardioAccumulator(CardioActivity.WALKING)
        // 31° 纬度上 11.09m ≈ 0.0001°
        fun atMeters(m: Double) = 31.0 + m * 0.0001 / 11.09
        acc.accept(fix(31.0, 0L, accuracy = 8f))

        for (sec in 1..30) {
            acc.accept(fix(atMeters(sec * 1.4), sec * 1_000L, accuracy = 8f))
        }
        val s = acc.snapshot(30_000L, 600, 30_000L)
        // 真实走了 42m。停留簇会有一个「当前半径」的固定滞后，
        // 但配速窗口看的是增量/时间，应稳定在 1.4m/s ≈ 714 秒/公里。
        assertTrue("距离 ${s.distanceMeters}m 应接近 42m", s.distanceMeters in 30.0..42.0)
        assertTrue("散步时 isMoving 不该被低频 GPS 判成静止", s.isMoving)
        assertNotNullPace(s.currentPaceSecPerKm)
        assertTrue(
            "散步配速应在 600~850 秒/公里，实际 ${s.currentPaceSecPerKm}",
            s.currentPaceSecPerKm!! in 600..850,
        )
    }

    @Test
    fun `计步器单次跳变不叠加到步数 而是重取基线`() {
        // 一次回调凭空多出 990 步 = 传感器跳变，绝不能让"一步显示成百步"
        assertEquals(0 to 1_000f, StepCounter.delta(1_000f, 10f))
        // 重新取基线后正常增量仍要照常计
        assertEquals(3 to 1_000f, StepCounter.delta(1_003f, 1_000f))
    }

    @Test
    fun `真正走出停留区后恢复移动 且配速有合理值`() {
        val acc = CardioAccumulator(CardioActivity.OUTDOOR_RUN)
        acc.accept(fix(31.0, 0L))
        // 3 秒走 11m ≈ 3.7 m/s：先出圈当候选，4 秒同向确认
        assertFalse(acc.accept(fix(31.0001, 3_000L)))
        assertTrue(acc.accept(fix(31.0002, 4_000L)))
        val s = acc.snapshot(4_000L, 120, 4_000L)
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
