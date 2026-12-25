package com.fitnesspro.core.data.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Health Connect 的唯一入口（DEV 文档 §11）。
 *
 * 读写能力（2026-12 扩容）：
 *  - **读**：体重、体脂率、身高、静息心率、骨量 —— 全部按"天"聚合成快照
 *  - **写**：手动保存的身体记录回写体重/体脂率/身高，
 *    用 clientRecordId 幂等去重（同一天同时段重复保存是更新而不是堆叠）
 *
 * 腰围/臀围不在其中：connect-client 1.1.0 没有对应记录类型（升级 SDK 前只能本地录入）。
 * 不写训练会话（WRITE_EXERCISE 的隐私弹窗与审核成本远高于价值）。
 * 所有方法都假设调用方已处理权限；这里只负责"能不能用"与"读/写数据"两件事。
 * 任何 Health Connect 异常都收敛为空结果 / false —— 健康数据是可选增强，
 * 它的任何失败都不允许影响本地功能的正确性。
 */
@Singleton
class HealthConnectManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    sealed interface Availability {
        data object Available : Availability
        data object UpdateRequired : Availability
        data object NotInstalled : Availability
        data object Unsupported : Availability
    }

    fun availability(): Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Availability.Available
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.UpdateRequired
        HealthConnectClient.SDK_UNAVAILABLE -> Availability.NotInstalled
        else -> Availability.Unsupported
    }

    suspend fun hasPermissions(permissions: Set<String>): Boolean = runCatching {
        HealthConnectClient.getOrCreate(context)
            .permissionController
            .getGrantedPermissions()
            .containsAll(permissions)
    }.getOrDefault(false)

    /** 某一天的各指标快照；[timeEpochMs] 是该天各指标里最晚的一次测量时间 */
    data class HealthBodySnapshot(
        val timeEpochMs: Long,
        val weightKg: Double? = null,
        val bodyFatPercent: Double? = null,
        val heightCm: Double? = null,
        val restingHeartRate: Double? = null,
        val boneMassKg: Double? = null,
    ) {
        /** 有至少一项数据（空快照不会出现在返回结果里） */
        val hasAny: Boolean
            get() = weightKg != null || bodyFatPercent != null || heightCm != null ||
                restingHeartRate != null || boneMassKg != null
    }

    /**
     * 读取 [fromEpochMs] 之后全部 5 类身体数据，按"天"聚合。
     *
     * 同一天同一指标可能有多条（智能秤一天称好几次）→ 每项取**当天最后一次**；
     * 各指标来源独立（心率可能来自手环、体重来自体脂秤）。
     * 返回空 Map 表示没有任何新数据。
     */
    suspend fun readDailySnapshots(fromEpochMs: Long): Map<Long, HealthBodySnapshot> = runCatching {
        val zone = ZoneId.systemDefault()
        val range = TimeRangeFilter.between(Instant.ofEpochMilli(fromEpochMs), Instant.now())

        // 每类记录独立读，统一折算成 (epochDay -> 字段 -> (测量时间ms, 值))，同天同字段后值覆盖前值
        val merged = mutableMapOf<Long, MutableMap<String, Pair<Long, Double>>>()
        fun put(field: String, time: Instant, value: Double) {
            val day = time.atZone(zone).toLocalDate().toEpochDay()
            val timeMs = time.toEpochMilli()
            merged.getOrPut(day) { mutableMapOf() }[field] = timeMs to value
        }
        val client = HealthConnectClient.getOrCreate(context)

        client.readRecords(ReadRecordsRequest(WeightRecord::class, range)).records
            .sortedBy { it.time.toEpochMilli() }
            .forEach { put(FIELD_WEIGHT, it.time, it.weight.inKilograms) }
        client.readRecords(ReadRecordsRequest(BodyFatRecord::class, range)).records
            .sortedBy { it.time.toEpochMilli() }
            .forEach { put(FIELD_BODY_FAT, it.time, it.percentage.value) }
        client.readRecords(ReadRecordsRequest(HeightRecord::class, range)).records
            .sortedBy { it.time.toEpochMilli() }
            .forEach { put(FIELD_HEIGHT, it.time, it.height.inMeters * 100.0) }
        client.readRecords(ReadRecordsRequest(RestingHeartRateRecord::class, range)).records
            .sortedBy { it.time.toEpochMilli() }
            .forEach { put(FIELD_RESTING_HR, it.time, it.beatsPerMinute.toDouble()) }
        client.readRecords(ReadRecordsRequest(BoneMassRecord::class, range)).records
            .sortedBy { it.time.toEpochMilli() }
            .forEach { put(FIELD_BONE_MASS, it.time, it.mass.inKilograms) }

        merged.mapValues { (_, fields) ->
            HealthBodySnapshot(
                timeEpochMs = fields.values.maxOf { it.first },
                weightKg = fields[FIELD_WEIGHT]?.second,
                bodyFatPercent = fields[FIELD_BODY_FAT]?.second,
                heightCm = fields[FIELD_HEIGHT]?.second,
                restingHeartRate = fields[FIELD_RESTING_HR]?.second,
                boneMassKg = fields[FIELD_BONE_MASS]?.second,
            )
        }.filterValues { it.hasAny }
    }.onFailure { Timber.w(it, "读取 Health Connect 身体数据失败") }
        .getOrDefault(emptyMap())

    /**
     * 把一条手动身体记录回写到 Health Connect。
     *
     * clientRecordId 形如 `fitnesspro:weight:<epochDay>:<slot>` ——
     * 同一天同时段重复保存时 Health Connect 会**替换**旧记录而不是堆叠，天然幂等。
     * 返回 true 表示至少写入了一条。
     */
    suspend fun writeMeasurements(
        epochDay: Long,
        slot: String,
        recordedAtMs: Long,
        weightKg: Double?,
        bodyFatPercent: Double?,
        heightCm: Double?,
    ): Boolean = runCatching {
        val time = Instant.ofEpochMilli(recordedAtMs)
        val records = buildList {
            weightKg?.let {
                add(
                    WeightRecord(
                        time = time,
                        zoneOffset = null,
                        weight = Mass.kilograms(it),
                        metadata = metadata(epochDay, slot, FIELD_WEIGHT),
                    ),
                )
            }
            bodyFatPercent?.let {
                add(
                    BodyFatRecord(
                        time = time,
                        zoneOffset = null,
                        percentage = Percentage(it),
                        metadata = metadata(epochDay, slot, FIELD_BODY_FAT),
                    ),
                )
            }
            heightCm?.let {
                add(
                    HeightRecord(
                        time = time,
                        zoneOffset = null,
                        height = Length.meters(it / 100.0),
                        metadata = metadata(epochDay, slot, FIELD_HEIGHT),
                    ),
                )
            }
        }
        if (records.isEmpty()) return@runCatching false
        HealthConnectClient.getOrCreate(context).insertRecords(records)
        Timber.d("回写 Health Connect：epochDay=%d %d 条", epochDay, records.size)
        true
    }.onFailure { Timber.w(it, "回写 Health Connect 失败") }
        .getOrDefault(false)

    private fun metadata(epochDay: Long, slot: String, field: String): Metadata =
        Metadata.manualEntry("$CLIENT_RECORD_PREFIX:$field:$epochDay:$slot")

    companion object {
        private const val FIELD_WEIGHT = "weight"
        private const val FIELD_BODY_FAT = "bodyFat"
        private const val FIELD_HEIGHT = "height"
        private const val FIELD_RESTING_HR = "restingHeartRate"
        private const val FIELD_BONE_MASS = "boneMass"
        private const val CLIENT_RECORD_PREFIX = "fitnesspro"

        /**
         * 权限用字符串常量而不是 `HealthPermission.getPermission(...)`：
         * 字符串就是 Manifest 声明的那批，两处对照即可发现不一致，
         * 还避开了 connect-client 各版本间权限 API 的签名漂移。
         */
        const val READ_WEIGHT_PERMISSION = "android.permission.health.READ_WEIGHT"
        const val READ_BODY_FAT_PERMISSION = "android.permission.health.READ_BODY_FAT"
        const val READ_HEIGHT_PERMISSION = "android.permission.health.READ_HEIGHT"
        const val READ_RESTING_HR_PERMISSION = "android.permission.health.READ_RESTING_HEART_RATE"
        const val READ_BONE_MASS_PERMISSION = "android.permission.health.READ_BONE_MASS"
        const val WRITE_WEIGHT_PERMISSION = "android.permission.health.WRITE_WEIGHT"
        const val WRITE_BODY_FAT_PERMISSION = "android.permission.health.WRITE_BODY_FAT"
        const val WRITE_HEIGHT_PERMISSION = "android.permission.health.WRITE_HEIGHT"

        /** 读取集：5 类身体数据 */
        val READ_PERMISSIONS: Set<String> = setOf(
            READ_WEIGHT_PERMISSION,
            READ_BODY_FAT_PERMISSION,
            READ_HEIGHT_PERMISSION,
            READ_RESTING_HR_PERMISSION,
            READ_BONE_MASS_PERMISSION,
        )

        /** 写入集：手动录入回写 3 类（心率/骨量不回写 —— 手环/秤自己的测量更权威） */
        val WRITE_PERMISSIONS: Set<String> = setOf(
            WRITE_WEIGHT_PERMISSION,
            WRITE_BODY_FAT_PERMISSION,
            WRITE_HEIGHT_PERMISSION,
        )

        /** 一次请求全部读写权限，避免用户点一次同步弹一次窗 */
        val PERMISSIONS: Set<String> = READ_PERMISSIONS + WRITE_PERMISSIONS
    }
}
