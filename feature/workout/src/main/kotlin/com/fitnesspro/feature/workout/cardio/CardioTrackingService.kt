package com.fitnesspro.feature.workout.cardio

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.fitnesspro.core.designsystem.labelRes
import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.core.model.CardioMeasurement
import com.fitnesspro.feature.workout.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * 有氧运动采集前台服务（GPS / 步数 / 速度）。
 *
 * 为什么必须是前台服务 + `foregroundServiceType="location"`：
 * 息屏或切到别的 App 时，普通组件拿不到持续定位；Android 8+ 会限制后台位置更新，
 * Android 12+ 更是要求"使用期间"位置权限下必须有可见通知才能持续取点。
 * 这是 Keep / 步道乐跑等所有运动记录 App 的共同做法。
 *
 * 为什么用平台 [LocationManager] 而不是 `FusedLocationProviderClient`：
 * 本工程离线构建、Gradle 缓存里没有 Google Play Services，硬上 GMS 会直接编译失败；
 * 而 Android 12+ 平台自身提供 `LocationManager.FUSED_PROVIDER`，已经融合了
 * GPS / Wi-Fi / 基站 / 传感器，精度与 GMS 的 Fused 接近。低版本退回 GPS_PROVIDER。
 *
 * 数据准确性由 [CardioAccumulator] 负责（精度过滤、最小位移、瞬移截断、速度平滑、
 * 静止衰减）；本服务只负责**可靠地拿到原始点**并按时喂给它。
 */
@AndroidEntryPoint
class CardioTrackingService : Service(), LocationListener, SensorEventListener {

    @Inject lateinit var trackerState: CardioTrackerState

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tickerJob: Job? = null

    private var accumulator: CardioAccumulator? = null
    private var activity: CardioActivity = CardioActivity.OUTDOOR_RUN
    private var exerciseId: Long = 0L

    private var startedElapsedMs = 0L
    private var pausedTotalMs = 0L
    private var pausedAtElapsedMs: Long? = null

    private var stepBaseline: Float? = null
    /** 设备没有 TYPE_STEP_COUNTER 时退化到 TYPE_STEP_DETECTOR（每次事件 = 一步） */
    private var usingStepDetector = false
    private var steps = 0
    /** 上次步数事件时刻。用步频本身判断静止，绝不用 GPS 的 moving（散步会被误冻） */
    private var lastStepEventElapsedMs = Long.MIN_VALUE
    /** 单次增量合法但整段速率离谱（27 秒 351 步）时，还要按时间窗口限总速率 */
    private val stepRateLimiter = StepRateLimiter()
    private var latestAccuracy: Float? = null
    private var running = false

    private val locationManager get() = getSystemService(LocationManager::class.java)
    private val sensorManager get() = getSystemService(SensorManager::class.java)
    private val notificationManager get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                finish()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                if (pausedAtElapsedMs == null) pausedAtElapsedMs = SystemClock.elapsedRealtime()
                publish()
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                pausedAtElapsedMs?.let { pausedTotalMs += SystemClock.elapsedRealtime() - it }
                pausedAtElapsedMs = null
                publish()
                return START_NOT_STICKY
            }
        }

        val key = intent?.getStringExtra(EXTRA_ACTIVITY).orEmpty()
        activity = CardioActivity.fromKey(key) ?: CardioActivity.OUTDOOR_RUN
        exerciseId = intent?.getLongExtra(EXTRA_EXERCISE_ID, 0L) ?: 0L

        resetSession()
        // startForegroundService 要求 5 秒内挂通知，先挂再注册传感器
        val ok = runCatching { startAsForeground() }
            .onFailure { Timber.w(it, "启动有氧采集前台服务失败") }
            .isSuccess
        if (!ok) {
            trackerState.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        registerSensors()
        registerLocation()
        tickerJob = scope.launch {
            while (isActive) {
                publish()
                delay(TICK_MS)
            }
        }
        return START_NOT_STICKY
    }

    private fun resetSession() {
        unregisterAll()
        tickerJob?.cancel()
        tickerJob = null
        accumulator = CardioAccumulator(activity)
        startedElapsedMs = SystemClock.elapsedRealtime()
        pausedTotalMs = 0L
        pausedAtElapsedMs = null
        stepBaseline = null
        usingStepDetector = false
        steps = 0
        lastStepEventElapsedMs = Long.MIN_VALUE
        stepRateLimiter.reset()
        latestAccuracy = null
        running = true
        publish()
    }

    private fun startAsForeground() {
        createChannel()
        val notification = buildNotification(CardioSnapshot())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerLocation() {
        if (!activity.usesGps) return
        if (!hasLocationPermission()) {
            Timber.w("没有定位权限，本次只记录时长与步数")
            return
        }
        val manager = locationManager ?: return
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
        }
        val provider = candidates.firstOrNull {
            runCatching { manager.isProviderEnabled(it) }.getOrDefault(false)
        }
        if (provider == null) {
            Timber.w("没有可用的定位提供者，请检查系统定位开关")
            return
        }
        runCatching {
            // 1 秒 / 2 米只是「取点频率」，真正是否计入距离由 CardioAccumulator 判定
            manager.requestLocationUpdates(provider, LOCATION_MIN_TIME_MS, LOCATION_MIN_DISTANCE_M, this)
        }.onFailure { Timber.w(it, "注册定位更新失败") }
    }

    private fun registerSensors() {
        if (!activity.countsSteps) return
        val manager = sensorManager ?: return
        // 首选累计计步器（省电、系统已做防误判）；少数设备没有它时退到
        // 步伐检测器：每触发一次就是一步，同样由硬件/系统滤波，不用自己碰加速度计。
        val counter = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        val detector = if (counter == null) {
            manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        } else {
            null
        }
        val sensor = counter ?: detector
        if (sensor == null) {
            Timber.w("设备没有硬件计步器，步数保持 0")
            return
        }
        usingStepDetector = counter == null
        // API 29+ 需要 ACTIVITY_RECOGNITION；未授予时静默降级，不能让整个记录崩掉
        runCatching {
            manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }.onFailure { Timber.w(it, "注册计步传感器失败（多半是未授予 ACTIVITY_RECOGNITION）") }
    }

    override fun onLocationChanged(location: Location) {
        if (!running || pausedAtElapsedMs != null) return
        val acc = accumulator ?: return
        // Location.getElapsedRealtimeNanos() 才是定位点真正产生的时刻；
        // 用"收到回调的时刻"会把线程排队延迟算进速度，低速时误差尤其大。
        val reportedElapsedMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            location.elapsedRealtimeNanos / 1_000_000L
        } else {
            0L
        }
        // 部分厂商 ROM 会填 0 或明显不合理的旧值；这时退回"收到回调"的
        // elapsedRealtime，否则 isPlausible 会把之后所有点判成时间倒退全部丢掉。
        val nowElapsed = SystemClock.elapsedRealtime()
        val fixElapsedMs = if (reportedElapsedMs in 1..nowElapsed) {
            reportedElapsedMs
        } else {
            nowElapsed
        }
        // 部分 ROM 的 Location 不带 accuracy 或填 0。累加器会拒掉 accuracy<=0 的点，
        // 结果就是距离永远 0。给一个保守的默认值，宁可精度差也不要没数据。
        // HUD 必须显示**同一个**清洗后的值，否则会出现「距离 0、精度 ±0m」这种
        // 自相矛盾的数字（真实定位不可能有 0 米误差）。
        val accuracy = if (location.hasAccuracy() && location.accuracy > 0f) {
            location.accuracy
        } else {
            10f
        }
        val accepted = acc.accept(
            GeoFix(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = accuracy,
                elapsedMs = fixElapsedMs,
                provider = location.provider.orEmpty(),
            ),
        )
        latestAccuracy = accuracy
        if (accepted) publish()
    }

    /**
     * 用**步频**而不是 GPS 判静止。
     *
     * 旧逻辑：GPS 判定静止就冻结步数。散步每秒都在走、但 GPS 每 5–8 秒才出一次
     * 有效位移，于是走路的步数被当成"原地晃动"吞掉大半 —— 这是步数不准的主因。
     * 现在只看传感器自己：超过 5 秒没有事件后的孤立一步视为口袋晃动丢弃，
     * 后续间隔恢复正常的步照常计。累计式传感器的 baseline 无论如何都要更新。
     */
    private fun shouldCountStep(nowElapsedMs: Long): Boolean {
        val last = lastStepEventElapsedMs
        lastStepEventElapsedMs = nowElapsedMs
        if (last == Long.MIN_VALUE) return true
        return nowElapsedMs - last <= STEP_IDLE_MS
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running || pausedAtElapsedMs != null) return
        val nowElapsedMs = SystemClock.elapsedRealtime()
        if (usingStepDetector && event.sensor.type == Sensor.TYPE_STEP_DETECTOR) {
            if (shouldCountStep(nowElapsedMs)) steps += stepRateLimiter.accept(1, nowElapsedMs)
            return
        }
        val raw = event.values.firstOrNull() ?: return
        val (delta, baseline) = StepCounter.delta(raw, stepBaseline)
        stepBaseline = baseline
        if (shouldCountStep(nowElapsedMs)) {
            steps += stepRateLimiter.accept(delta, nowElapsedMs)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    @Suppress("DEPRECATION")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun elapsedMs(): Long {
        val now = SystemClock.elapsedRealtime()
        val paused = pausedTotalMs + (pausedAtElapsedMs?.let { now - it } ?: 0L)
        return (now - startedElapsedMs - paused).coerceAtLeast(0L)
    }

    private fun publish() {
        val acc = accumulator ?: return
        val now = SystemClock.elapsedRealtime()
        val base = acc.snapshot(elapsedMs(), steps, now)
        val snapshot = base.copy(
            workoutExerciseId = exerciseId,
            accuracyMeters = latestAccuracy ?: base.accuracyMeters,
            isTracking = running,
            isPaused = pausedAtElapsedMs != null,
        )
        trackerState.update(snapshot)
        runCatching { notificationManager?.notify(NOTIFICATION_ID, buildNotification(snapshot)) }
            .onFailure { Timber.w(it, "刷新有氧采集通知失败") }
    }

    private fun finish() {
        running = false
        unregisterAll()
        tickerJob?.cancel()
        tickerJob = null
        trackerState.stop()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun unregisterAll() {
        runCatching { locationManager?.removeUpdates(this) }
        runCatching { sensorManager?.unregisterListener(this) }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.cardio_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.cardio_channel_desc)
            setSound(null, null)
            enableVibration(false)
        }
        notificationManager?.createNotificationChannel(channel)
    }

    private fun buildNotification(s: CardioSnapshot): android.app.Notification {
        val km = s.distanceMeters / 1000.0
        val minutes = s.elapsedMs / 60_000
        val seconds = (s.elapsedMs / 1000) % 60
        val durationText = "%02d:%02d".format(minutes, seconds)
        // 通知也要跟着计量维度走：跳绳显示跳数、划船机/游泳只显示时长，
        // 否则锁屏上会出现"跳绳 · 0.00 km"这种一眼就错的数字
        val title = when (s.measurement) {
            CardioMeasurement.DISTANCE -> getString(
                R.string.cardio_notification_title,
                stringForActivity(activity),
                "%.2f".format(km),
            )
            CardioMeasurement.REPS -> getString(
                R.string.cardio_notification_title_reps,
                stringForActivity(activity),
                s.measuredReps ?: 0,
            )
            CardioMeasurement.TIME -> getString(
                R.string.cardio_notification_title_time,
                stringForActivity(activity),
                durationText,
            )
        }
        val body = when (s.measurement) {
            CardioMeasurement.DISTANCE -> getString(
                R.string.cardio_notification_body,
                durationText,
                "%.1f".format(s.currentSpeedMps * 3.6),
                s.steps,
            ) + if (s.distanceIsEstimated) getString(R.string.cardio_estimated_suffix) else ""

            CardioMeasurement.REPS -> getString(
                R.string.cardio_notification_body_reps,
                durationText,
                s.repsPerMinute ?: 0,
            )

            CardioMeasurement.TIME -> getString(
                R.string.cardio_notification_body_time,
                durationText,
            )
        }

        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, REQ_OPEN, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val stop = PendingIntent.getService(
            this,
            REQ_STOP,
            Intent(this, CardioTrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(body)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.cardio_stop), stop)
            .build()
    }

    private fun stringForActivity(a: CardioActivity): String =
        getString(a.labelRes())

    override fun onDestroy() {
        running = false
        unregisterAll()
        tickerJob?.cancel()
        scope.cancel()
        trackerState.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.fitnesspro.cardio.START"
        const val ACTION_STOP = "com.fitnesspro.cardio.STOP"
        const val ACTION_PAUSE = "com.fitnesspro.cardio.PAUSE"
        const val ACTION_RESUME = "com.fitnesspro.cardio.RESUME"
        const val EXTRA_ACTIVITY = "cardio_activity"
        const val EXTRA_EXERCISE_ID = "workout_exercise_id"

        const val CHANNEL_ID = "cardio_tracking"
        const val NOTIFICATION_ID = 4201
        /** 超过这么久没步数事件，下一孤立一步判为口袋晃动 */
        const val STEP_IDLE_MS = 5_000L
        private const val REQ_OPEN = 4202
        private const val REQ_STOP = 4203

        private const val TICK_MS = 1_000L
        private const val LOCATION_MIN_TIME_MS = 1_000L
        private const val LOCATION_MIN_DISTANCE_M = 2f

        /** 运行时需要申请的权限；ACTIVITY_RECOGNITION 只影响步数，拒绝后仍可 GPS 记录 */
        val REQUIRED_PERMISSIONS: Array<String> = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACTIVITY_RECOGNITION,
        )

        fun start(context: Context, activity: CardioActivity, workoutExerciseId: Long) {
            val intent = Intent(context, CardioTrackingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ACTIVITY, activity.name)
                putExtra(EXTRA_EXERCISE_ID, workoutExerciseId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, CardioTrackingService::class.java).setAction(ACTION_STOP),
            )
        }

        fun setPaused(context: Context, paused: Boolean) {
            context.startService(
                Intent(context, CardioTrackingService::class.java)
                    .setAction(if (paused) ACTION_PAUSE else ACTION_RESUME),
            )
        }
    }
}
