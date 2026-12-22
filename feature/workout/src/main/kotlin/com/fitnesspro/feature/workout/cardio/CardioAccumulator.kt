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
     * 是否判定为「正在移动」。只影响配速等展示，不用于冻结步数 ——
     * 散步时 GPS 出点很慢，用这个标志停计步会把正常走路的步数吞掉。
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
    /**
     * 一次传感器回调里最多接受多少步。
     *
     * `TYPE_STEP_COUNTER` 返回的是开机累计值，个别 ROM 会偶发吐出一个跳变的巨大值
     * （或者传感器重置），直接相减就会把"一步"显示成几百步。超过这个上限一律
     * 当成基线失效：本次记 0，把当前值当作新基线。正常散步/跑步即便传感器批量
     * 上报，几秒内也远到不了这个数。
     */
    const val MAX_DELTA_PER_EVENT = 50

    fun delta(current: Float, baseline: Float?): Pair<Int, Float> {
        if (current < 0f || !current.isFinite()) return 0 to (baseline ?: 0f)
        val c = current.toLong()
        val b = baseline?.toLong()
        return when {
            b == null -> 0 to current
            c < b -> 0 to current
            c - b > MAX_DELTA_PER_EVENT -> 0 to current
            else -> (c - b).toInt() to baseline
        }
    }
}

/**
 * 步数速率闸门。
 *
 * 单次增量上限（[StepCounter.MAX_DELTA_PER_EVENT]）挡不住另一种常见情况：
 * 某些 ROM 把一大段累计值**分批**吐出来，每批都小于 50，逐次校验全部通过，
 * 结果 27 秒记了 351 步（13 步/秒，生理上不可能）。这里再按时间窗口限总速率。
 */
class StepRateLimiter(
    private val maxStepsPerSecond: Double = 3.5,
    private val windowMs: Long = 1_000L,
) {
    private var windowStartMs = Long.MIN_VALUE
    private var acceptedInWindow = 0

    fun accept(delta: Int, nowElapsedMs: Long): Int {
        if (delta <= 0) return 0
        if (windowStartMs == Long.MIN_VALUE || nowElapsedMs - windowStartMs >= windowMs) {
            windowStartMs = nowElapsedMs
            acceptedInWindow = 0
        }
        // 窗口开头先给 1 秒额度：1Hz 的传感器一次就可能上报 1~3 步
        val budget = (maxStepsPerSecond * (nowElapsedMs - windowStartMs + windowMs) / 1000.0)
            .toInt() - acceptedInWindow
        val allowed = delta.coerceAtMost(budget.coerceAtLeast(0))
        acceptedInWindow += allowed
        return allowed
    }

    fun reset() {
        windowStartMs = Long.MIN_VALUE
        acceptedInWindow = 0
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
    /**
     * 停留半径下限。旧值 6m 配上 2×accuracy 的系数，在精度 5m 的手机上半径是 10m：
     * 散步每秒才走 1.4m，要 8 秒才出圈，期间步数被误冻、距离被吞。
     * 现在降到 4m，并改用「连续两点同向」确认来挡静止漂移（见 [pendingExit]）。
     */
    private val minDisplacementMeters: Double = 4.0,
    /** 只拒掉离谱的精度值；高楼区 30–50m 很常见，一律拒会让距离直接是 0 */
    private val maxAccuracyMeters: Float = 60f,
    private val minFixIntervalMs: Long = 900L,
    /** 多久没有新的有效位移认为已停下。散步低频出点，8 秒太短，配速会频繁变 null */
    private val stationaryAfterMs: Long = 20_000L,
    /** 0.35m/s ≈ 1.26km/h，比这还慢才当定位漂移；正常散步轻松通过 */
    private val minMovingSpeedMps: Double = 0.35,
    /** 半径 = max(最小位移, 该倍数 × 当前精度)。1.0 而不是 2.0，慢速才不会被吞 */
    private val accuracyRadiusFactor: Double = 1.0,
    private val smoothingFactor: Double = 0.3,
) {
    /** 最近 30 秒的「时刻 → 累计距离」，用于算稳定配速（不是单点的瞬时速度） */
    private val paceWindow = ArrayDeque<Pair<Long, Double>>()

    /** 第一次离开停留半径的点。要等下一个点同向确认才算真实移动，挡住 GPS 随机游走 */
    private var pendingExit: GeoFix? = null
    /** 停留簇中心：静止期间不随漂移点移动 */
    private var clusterCenter: GeoFix? = null
    /**
     * 簇心建立的时刻。
     *
     * 速度必须按「离簇心已经过去了多久」算，不能按「距上一个定位点多久」算：
     * 停留区里的点不会推动簇心，但会刷新 lastFixElapsedMs。用后者当分母，
     * 一个以 3m/s 正常跑步的人在第 4 秒离簇 12m 时会算出 12m/s，被瞬移过滤
     * 永远拒掉，距离永远停在 0；配速也会突然跳到荒唐的快。
     */
    private var clusterCenterElapsedMs = Long.MIN_VALUE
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
            clusterCenterElapsedMs = fix.elapsedMs
            anchor = fix
            startedElapsedMs = fix.elapsedMs
            lastFixElapsedMs = fix.elapsedMs
            lastStationaryElapsedMs = fix.elapsedMs
            accuracyMeters = fix.accuracyMeters
            paceWindow.addLast(fix.elapsedMs to 0.0)
            return false
        }

        val dtMs = fix.elapsedMs - lastFixElapsedMs
        if (dtMs < minFixIntervalMs) return false
        lastFixElapsedMs = fix.elapsedMs

        val radius = dwellRadius(fix)
        val leap = GeoMath.haversineMeters(center, fix)
        // dtMs 只用于"定位回调是否过于频繁"；算速度必须用簇心存在的时间。
        // 停留区里的点不推动簇心但会刷新 lastFixElapsedMs，用后者当分母会让
        // 离簇瞬间速度虚高，正常跑步被瞬移过滤器永久拒绝。
        val centerAgeMs = fix.elapsedMs - clusterCenterElapsedMs
        val speedMps = if (centerAgeMs > 0L) leap * 1000.0 / centerAgeMs else 0.0

        if (leap < radius || speedMps > activity.maxPlausibleSpeedMps ||
            speedMps < minMovingSpeedMps
        ) {
            pendingExit = null
            markStationary(fix)
            return false
        }

        // **连续两点同向确认**：半径从 10m 缩到 ~5m 后，静止游走偶尔会有一个点冒出去。
        // 真实行走方向稳定，第二个点必然同向；随机游走方向来回变，第二个点会反向。
        // 这样既能让散步/慢跑正常出圈，又不会把原地抖动记成距离。
        val first = pendingExit
        if (first == null) {
            pendingExit = fix
            markStationary(fix)
            return false
        }
        val dot = (first.latitude - center.latitude) * (fix.latitude - center.latitude) +
            (first.longitude - center.longitude) * (fix.longitude - center.longitude)
        if (dot <= 0.0) {
            pendingExit = fix
            markStationary(fix)
            return false
        }

        pendingExit = null
        // 真实移动：计「从簇心到当前点」的净位移，中间被压掉的点不会重复累加
        totalDistanceMeters += leap
        smoothedSpeedMps = if (acceptedCount == 0) {
            speedMps
        } else {
            smoothingFactor * speedMps + (1 - smoothingFactor) * smoothedSpeedMps
        }
        if (smoothedSpeedMps > maxSpeedMps) maxSpeedMps = smoothedSpeedMps
        acceptedCount++
        clusterCenter = fix
        clusterCenterElapsedMs = fix.elapsedMs
        anchor = fix
        moving = true
        lastMoveElapsedMs = fix.elapsedMs
        lastStationaryElapsedMs = Long.MIN_VALUE
        accuracyMeters = minAccuracy(accuracyMeters, fix.accuracyMeters)
        paceWindow.addLast(fix.elapsedMs to totalDistanceMeters)
        trimPaceWindow(fix.elapsedMs)
        return true
    }

    private fun trimPaceWindow(nowElapsedMs: Long) {
        val cutoff = nowElapsedMs - PACE_WINDOW_MS
        while (paceWindow.isNotEmpty() && paceWindow.first().first < cutoff) {
            paceWindow.removeFirst()
        }
    }

    private fun markStationary(fix: GeoFix) {
        moving = false
        smoothedSpeedMps *= 0.5
        lastStationaryElapsedMs = fix.elapsedMs
        accuracyMeters = minAccuracy(accuracyMeters, fix.accuracyMeters)
    }

    private fun dwellRadius(fix: GeoFix): Double =
        minOf(
            MAX_DWELL_RADIUS_M,
            maxOf(minDisplacementMeters, accuracyRadiusFactor * fix.accuracyMeters),
        )

    /**
     * 是否长时间没有有效位移。
     *
     * 注意：这个判定**不再用于冻结步数**。散步时 GPS 每 5–8 秒才出一次有效位移，
     * 用 GPS 判静止去冻步数会把正常走路的步数吞掉大半。步数冻结改由服务层按
     * 「步传感器自己有没有新事件」判断（见 CardioTrackingService）。
     */
    fun isStationary(nowElapsedMs: Long): Boolean {
        val reference = if (lastMoveElapsedMs != Long.MIN_VALUE) {
            lastMoveElapsedMs
        } else {
            startedElapsedMs
        }
        if (reference == Long.MIN_VALUE) return false
        return nowElapsedMs - reference >= stationaryAfterMs
    }

    fun snapshot(elapsedMs: Long, steps: Int, nowElapsedMs: Long): CardioSnapshot {
        val stride = activity.strideMeters
        val indoorEstimated =
            !activity.usesGps && acceptedCount == 0 && stride != null && steps > 0
        // 户外也照样会没信号（室内起步、楼宇遮挡、定位权限被拒）。
        // 有步数却一直 0.00 km 比"估算值"更糟：宁可明确标注估算，也不要让人以为白练了。
        val gpsFallback = activity.usesGps && stride != null && steps > 0 &&
            totalDistanceMeters <= 0.0 && elapsedMs >= 10_000L
        val estimated = indoorEstimated || gpsFallback
        val distance = if (estimated && stride != null) steps * stride else totalDistanceMeters
        val avg = if (elapsedMs > 0) distance * 1000.0 / elapsedMs else 0.0
        // 用「距上次有效位移多久」而不是瞬时 moving 标志：散步时每秒都被判为
        // 停留区（moving=false），但人确实一直在走，配速不该因此变 null。
        val effectiveMoving = if (activity.usesGps) {
            (lastMoveElapsedMs != Long.MIN_VALUE &&
                nowElapsedMs - lastMoveElapsedMs <= stationaryAfterMs) || gpsFallback
        } else {
            steps > 0
        }
        val currentSpeed = when {
            estimated && smoothedSpeedMps <= 0.0 -> avg
            effectiveMoving -> smoothedSpeedMps
            else -> 0.0
        }
        trimPaceWindow(nowElapsedMs)
        val currentPace = if (effectiveMoving) {
            stabilizedPaceSecPerKm(nowElapsedMs, currentSpeed)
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

    /**
     * 用最近 30 秒窗口的「距离增量 ÷ 时间增量」算配速，而不是某个点反算的瞬时速度。
     *
     * 散步每 5–8 秒才有一个有效位移，单点速度忽高忽低甚至 null；窗口里累积了
     * 几个点之后配速就稳定了，而且拐弯/停顿也不会让数字乱跳。
     * 窗口还没攒够两个点时退回平滑速度，避免刚开始几十秒完全没配速。
     */
    private fun stabilizedPaceSecPerKm(nowElapsedMs: Long, fallbackSpeed: Double): Int? {
        if (paceWindow.size >= 2) {
            val first = paceWindow.first()
            val last = paceWindow.last()
            val dt = last.first - first.first
            val dd = last.second - first.second
            if (dt >= 5_000L && dd > 1.0) {
                return (dt / 1000.0 / (dd / 1000.0)).toInt()
                    .takeIf { it in 60..1_800 }
            }
        }
        return if (fallbackSpeed >= minMovingSpeedMps) {
            (1000.0 / fallbackSpeed).toInt().takeIf { it in 60..1_800 }
        } else {
            null
        }
    }

    private companion object {
        const val PACE_WINDOW_MS = 30_000L
        /** 精度再差也不让停留半径无限变大 —— 否则散步要几分钟才出圈 */
        const val MAX_DWELL_RADIUS_M = 15.0
    }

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
