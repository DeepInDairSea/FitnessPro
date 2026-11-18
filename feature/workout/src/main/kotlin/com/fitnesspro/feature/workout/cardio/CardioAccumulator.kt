package com.fitnesspro.feature.workout.cardio

import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.core.model.CardioMeasurement
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 一个原始定位点。elapsedMs 用 `SystemClock.elapsedRealtime()` 相对值，不受用户改系统时间影响。 */
data class GeoFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val elapsedMs: Long,
    val provider: String,
)

/** 训练页 HUD 与「完成这组」要读的实时数据。全部是校准后的值，不含原始 GPS 噪声。 */
data class CardioSnapshot(
    val isTracking: Boolean = false,
    val isPaused: Boolean = false,
    val activity: CardioActivity? = null,
    val workoutExerciseId: Long? = null,
    val distanceMeters: Double = 0.0,
    val elapsedMs: Long = 0L,
    val currentSpeedMps: Double = 0.0,
    val averageSpeedMps: Double = 0.0,
    val maxSpeedMps: Double = 0.0,
    val steps: Int = 0,
    val accuracyMeters: Float? = null,
    val hasGpsFix: Boolean = false,
    /** true = 距离由步数×步幅估算（室内无 GPS），不是实测轨迹 */
    val distanceIsEstimated: Boolean = false,
    /**
     * 是否判定为「正在移动」。静止时为 false：HUD 不给配速、服务冻结步数，
     * 避免原地站着时各项数字还在自己往上涨。
     */
    val isMoving: Boolean = false,
    /** 当前配速（秒/公里），由平滑后的瞬时速度反算；静止或速度过低时为 null */
    val currentPaceSecPerKm: Int? = null,
) {
    /** 平均配速：秒/公里。静止、距离不足或时长为 0 时不给数 */
    val paceSecPerKm: Int?
        get() = if (!isMoving || distanceMeters < 10.0 || elapsedMs <= 0L) null
        else (elapsedMs / 1000.0 / (distanceMeters / 1000.0)).toInt()
            .takeIf { it in 1..3_600 }

    /** 计量维度由运动类型决定：跳绳按次数、划船机/游泳只按时长，其余按距离 */
    val measurement: CardioMeasurement
        get() = activity?.measurement ?: CardioMeasurement.DISTANCE

    /**
     * 次数类项目的成绩。跳绳没有专用转数传感器，用计步传感器的增量差分估算跳数
     * （每次落地产生一次加速度峰值），因此 UI 必须标明「估算」，不能当精确计数。
     */
    val measuredReps: Int?
        get() = if (measurement == CardioMeasurement.REPS) steps else null

    /** 次数类项目的频率（次/分），时长太短时不给数，避免开头几秒爆出天文数字 */
    val repsPerMinute: Int?
        get() = measuredReps?.takeIf { it > 0 && elapsedMs >= 10_000L }
            ?.let { (it * 60_000.0 / elapsedMs).toInt() }
}

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_008.8

    /** Haversine 大圆距离（米）；比平面近似在长距离上误差小得多 */
    fun haversineMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun haversineMeters(a: GeoFix, b: GeoFix): Double =
        haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)

    /** 小范围内线性插值足够用；只用于让停留簇心缓慢跟随定位收敛，不参与距离计算 */
    fun blend(a: GeoFix, b: GeoFix, t: Double): GeoFix = b.copy(
        latitude = a.latitude + (b.latitude - a.latitude) * t,
        longitude = a.longitude + (b.longitude - a.longitude) * t,
        accuracyMeters = b.accuracyMeters,
        elapsedMs = b.elapsedMs,
    )
}

/**
 * 把 `TYPE_STEP_COUNTER` 的**开机累计值**换算成本次训练的步数。
 *
 * 该传感器返回的是自上次重启以来的累计值，不是本次增量；直接显示会得到一个
 * 几十万的数字。基线必须在开始记录时取一次。设备重启 / 传感器重置时计数会变小，
 * 这时要重新取基线而不是给出负数。
 *
 * @return 本次步数 与 应继续使用的基线
 */
object StepCounter {
    fun delta(current: Float, baseline: Float?): Pair<Int, Float> {
        if (current < 0f || !current.isFinite()) return 0 to (baseline ?: 0f)
        val c = current.toLong()
        val b = baseline?.toLong()
        return when {
            b == null -> 0 to current
            c < b -> 0 to current
            else -> (c - b).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() to baseline
        }
    }
}

/**
 * GPS 轨迹累加器：这一层决定「数据准不准」。
 *
 * **静止检测是这里最重要的部分。** 旧实现用「相邻点 <4m 不计距离，但锚点跟着挪」，
 * 实际站着不动时 GPS 会随机游走：每个点都在动、每次跨过阈值就累加并更新锚点，
 * 十分钟能凭空多出几百米；配速、平均速度、步数估算跟着一起失真。
 *
 * 现在改用成熟运动 App 的「停留簇（dwell cluster）」：
 *  - 维护一个**簇心**，静止期间簇心不跟着漂移点跑；
 *  - 只有新点**离开簇的半径**才算移动，且只计「从簇心到新点」这一段，
 *    而不是把途中的抖动逐段累加 —— 随机游走无论怎么绕都不会累积距离；
 *  - 半径随当前 GPS 精度动态放大（`max(6m, 2×accuracy)`）：精度 20m 时
 *    用 40m 半径，室内多路径的假位移就进不来；
 *  - 再加**移动速度下限**：离簇但算出来比走路还慢，判为定位缓慢收敛/漂移，不计；
 *  - 速度上限（跑步 8m/s、骑行 22m/s）掐掉瞬移，且瞬移点绝不推动簇心。
 *
 * 其余校准沿用：精度过滤、单调时间、EMA 速度平滑、静止衰减、室内步幅兜底。
 */
class CardioAccumulator(
    private val activity: CardioActivity,
    private val minDisplacementMeters: Double = 6.0,
    private val maxAccuracyMeters: Float = 30f,
    private val minFixIntervalMs: Long = 900L,
    private val stationaryAfterMs: Long = 8_000L,
    /** 低于此速度视为没在动（0.6m/s ≈ 2.2km/h），慢走仍能通过 */
    private val minMovingSpeedMps: Double = 0.6,
    /** 半径 = max(最小位移, 该倍数 × 当前精度) */
    private val accuracyRadiusFactor: Double = 2.0,
    /** 判定静止多久后冻结步数，避免刚停下来就丢步 */
    private val stepFreezeAfterMs: Long = 3_000L,
    private val smoothingFactor: Double = 0.3,
) {
    /** 停留簇中心：静止期间不随漂移点移动 */
    private var clusterCenter: GeoFix? = null
    /** 最近一次确认移动后的位置，用于 HUD 与单测观察 */
    private var anchor: GeoFix? = null
    private var lastFixElapsedMs = Long.MIN_VALUE
    private var lastMoveElapsedMs = Long.MIN_VALUE
    private var lastStationaryElapsedMs = Long.MIN_VALUE
    private var startedElapsedMs = Long.MIN_VALUE
    private var totalDistanceMeters = 0.0
    private var smoothedSpeedMps = 0.0
    private var maxSpeedMps = 0.0
    private var acceptedCount = 0
    private var accuracyMeters: Float? = null
    private var moving = false

    /** @return 该点是否贡献了距离（false = 被过滤、仍处停留区或仅作为锚点） */
    fun accept(fix: GeoFix): Boolean {
        if (!isPlausible(fix)) return false
        val center = clusterCenter
        if (center == null) {
            // 第一个点只建立停留簇：从"上一次定位"到这里的位移不属于本次训练
            clusterCenter = fix
            anchor = fix
            startedElapsedMs = fix.elapsedMs
            lastFixElapsedMs = fix.elapsedMs
            lastStationaryElapsedMs = fix.elapsedMs
            accuracyMeters = fix.accuracyMeters
            return false
        }

        val dtMs = fix.elapsedMs - lastFixElapsedMs
        if (dtMs < minFixIntervalMs) return false
        lastFixElapsedMs = fix.elapsedMs

        val radius = dwellRadius(fix)
        val leap = GeoMath.haversineMeters(center, fix)
        val speedMps = leap * 1000.0 / dtMs

        if (leap < radius) {
            // 仍在原地停留区：不计距离、不移动簇心，速度衰减到 0
            markStationary(fix)
            return false
        }

        if (speedMps > activity.maxPlausibleSpeedMps) {
            // 瞬移：既不计数也不推动簇心，否则一次坏点会把"原地"整个搬走
            markStationary(fix)
            return false
        }

        if (speedMps < minMovingSpeedMps) {
            // 定位缓慢收敛（冷启动常见）而非真实移动：不计距离，
            // 但簇心小幅跟随，避免几十秒后收敛完成时一次性计入一截假距离
            clusterCenter = GeoMath.blend(center, fix, 0.15)
            markStationary(fix)
            return false
        }

        // 真实移动：只计「离开簇心」的这一段。途中那些抖动点从未进过累加器。
        totalDistanceMeters += leap
        smoothedSpeedMps = if (acceptedCount == 0) {
            speedMps
        } else {
            smoothingFactor * speedMps + (1 - smoothingFactor) * smoothedSpeedMps
        }
        if (smoothedSpeedMps > maxSpeedMps) maxSpeedMps = smoothedSpeedMps
        acceptedCount++
        clusterCenter = fix
        anchor = fix
        moving = true
        lastMoveElapsedMs = fix.elapsedMs
        lastStationaryElapsedMs = Long.MIN_VALUE
        accuracyMeters = minAccuracy(accuracyMeters, fix.accuracyMeters)
        return true
    }

    private fun markStationary(fix: GeoFix) {
        moving = false
        smoothedSpeedMps *= 0.5
        lastStationaryElapsedMs = fix.elapsedMs
        accuracyMeters = minAccuracy(accuracyMeters, fix.accuracyMeters)
    }

    private fun dwellRadius(fix: GeoFix): Double =
        maxOf(minDisplacementMeters, accuracyRadiusFactor * fix.accuracyMeters)

    /**
     * 是否已经稳定判定为静止。服务层据此冻结步数增量：
     * 硬件 `TYPE_STEP_COUNTER` 在手机放口袋里晃动也会加，原地站着不该涨步数。
     */
    fun isStationary(nowElapsedMs: Long): Boolean {
        if (moving) return false
        // 基准是「上次确认移动」或「本次开始」的时刻，不能是「上一个静止点」——
        // 静止点每 1~2 秒就来一个，用它算出来的静止时长永远凑不满阈值。
        val reference = if (lastMoveElapsedMs != Long.MIN_VALUE) {
            lastMoveElapsedMs
        } else {
            startedElapsedMs
        }
        if (reference == Long.MIN_VALUE) return false
        return nowElapsedMs - reference >= stepFreezeAfterMs
    }

    fun snapshot(elapsedMs: Long, steps: Int, nowElapsedMs: Long): CardioSnapshot {
        val stride = activity.strideMeters
        val estimated = !activity.usesGps && acceptedCount == 0 && stride != null && steps > 0
        val distance = if (estimated) steps * stride else totalDistanceMeters
        val avg = if (elapsedMs > 0) distance * 1000.0 / elapsedMs else 0.0
        // 从未移动过时 lastMoveElapsedMs 是 Long.MIN_VALUE，直接相减会 Long 溢出；
        // 显式判掉，也符合"还没动过就没有速度"的语义。
        val stale = lastMoveElapsedMs == Long.MIN_VALUE ||
            nowElapsedMs - lastMoveElapsedMs > stationaryAfterMs
        // 户外看 GPS 是否在动；室内没有 GPS，只要有步数就认为在动（跑步机上确实在跑）
        val effectiveMoving = if (activity.usesGps) moving && !stale else steps > 0
        val currentSpeed = if (effectiveMoving) smoothedSpeedMps else 0.0
        val currentPace = if (currentSpeed >= minMovingSpeedMps) {
            (1000.0 / currentSpeed).toInt().takeIf { it in 60..1_800 }
        } else {
            null
        }
        return CardioSnapshot(
            isTracking = true,
            activity = activity,
            distanceMeters = distance,
            elapsedMs = elapsedMs,
            currentSpeedMps = currentSpeed,
            averageSpeedMps = avg,
            maxSpeedMps = maxSpeedMps,
            steps = steps,
            accuracyMeters = accuracyMeters?.takeIf { it != Float.MAX_VALUE },
            hasGpsFix = acceptedCount > 0 || anchor != null,
            distanceIsEstimated = estimated,
            isMoving = effectiveMoving,
            currentPaceSecPerKm = currentPace,
        )
    }

    /** 暴露给单测 / HUD：原始点被接受了多少个 */
    fun acceptedFixCount(): Int = acceptedCount

    private fun minAccuracy(current: Float?, candidate: Float): Float =
        if (current == null || candidate < current) candidate else current

    private fun isPlausible(fix: GeoFix): Boolean {
        if (!fix.latitude.isFinite() || !fix.longitude.isFinite()) return false
        if (abs(fix.latitude) > 90.0 || abs(fix.longitude) > 180.0) return false
        // (0,0) 是无效定位的经典占位值
        if (fix.latitude == 0.0 && fix.longitude == 0.0) return false
        if (fix.accuracyMeters <= 0f || fix.accuracyMeters > maxAccuracyMeters) return false
        if (fix.elapsedMs < 0L) return false
        // 时间按"上一个点"而不是"上一个被接受的点"比较：静止期间也应该单调
        if (lastFixElapsedMs != Long.MIN_VALUE && fix.elapsedMs < lastFixElapsedMs) {
            return false
        }
        return true
    }
}
