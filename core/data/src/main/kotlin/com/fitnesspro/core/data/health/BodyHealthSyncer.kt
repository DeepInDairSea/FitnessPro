package com.fitnesspro.core.data.health

import com.fitnesspro.core.data.health.HealthConnectManager.Availability
import com.fitnesspro.core.domain.repository.BodyRepository
import com.fitnesspro.core.model.BodyMeasurement
import com.fitnesspro.core.model.BodySlot
import com.fitnesspro.core.model.DataSource
import com.fitnesspro.core.model.time.TimeProvider
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 身体数据 ↔ Health Connect 的双向同步编排。
 *
 * **手动优先**是唯一的合并规则：
 *  - 导入（HC → 本地）：本地已有值的一律不动，HC 只填补空缺字段；
 *    当天完全没有本地记录才整条新建（source = HEALTH_CONNECT）。
 *    手动录入是用户的主动行为，绝不允许被后台同步悄悄覆盖。
 *  - 回写（本地 → HC）：手动保存后把体重/体脂/身高写回（SDK 1.1.0 无腰臀围类型），
 *    HC 侧用 clientRecordId 幂等去重。
 *
 * 所有 HC 侧失败都静默降级（返回 0/false）—— 同步是可选增强。
 */
@Singleton
class BodyHealthSyncer @Inject constructor(
    private val healthConnectManager: HealthConnectManager,
    private val bodyRepository: BodyRepository,
    private val time: TimeProvider,
) {

    /**
     * 导入最近 [days] 天的 HC 身体数据。返回"新建或补全了字段"的天数。
     * 未装 HC / 未授权 / 无新数据都返回 0。
     */
    suspend fun importFromHealth(days: Long = DEFAULT_SYNC_DAYS): Int {
        if (healthConnectManager.availability() != Availability.Available) return 0
        if (!healthConnectManager.hasPermissions(HealthConnectManager.READ_PERMISSIONS)) return 0

        val sinceMs = time.nowEpochMs() - days * 24L * 60 * 60 * 1000
        val snapshots = healthConnectManager.readDailySnapshots(sinceMs)
        if (snapshots.isEmpty()) return 0

        // observeAll 按日期倒序；同一天可能有多条（早/晚），取第一条（最新）
        val existingByDay = bodyRepository.observeAll().first()
            .groupBy { it.epochDay }
            .mapValues { (_, sameDay) -> sameDay.first() }

        var touched = 0
        snapshots.forEach { (day, snapshot) ->
            val merged = mergeSnapshot(existingByDay[day], snapshot, day) ?: return@forEach
            bodyRepository.upsertByDay(merged)
            touched++
        }
        return touched
    }

    /** 手动保存后回写 HC。未装 HC / 未授权 / 无可写数据 / HC 失败都返回 false。 */    suspend fun writeToHealth(measurement: BodyMeasurement): Boolean {
        if (healthConnectManager.availability() != Availability.Available) return false
        if (!healthConnectManager.hasPermissions(HealthConnectManager.WRITE_PERMISSIONS)) return false
        val recordedAtMs = measurement.recordedAt.takeIf { it > 0 } ?: time.nowEpochMs()
        return healthConnectManager.writeMeasurements(
            epochDay = measurement.epochDay,
            slot = measurement.slot.name,
            recordedAtMs = recordedAtMs,
            weightKg = measurement.weightKg,
            bodyFatPercent = measurement.bodyFatPercent,
            heightCm = measurement.heightCm,
        )
    }

    companion object {
        const val DEFAULT_SYNC_DAYS = 180L

        /**
         * 手动优先合并：每个字段本地已有值就保留，空缺才用 HC 值补。
         * 返回 null 表示没有任何字段需要改动（不触发无谓的写库）。
         *
         * 纯函数，无副作用 —— 合并规则就在这里，别处不得再实现一份。
         */
        fun mergeSnapshot(
            existing: BodyMeasurement?,
            snapshot: HealthConnectManager.HealthBodySnapshot,
            epochDay: Long,
        ): BodyMeasurement? {
            fun merge(local: Double?, remote: Double?): Double? = local ?: remote

            val weightKg = merge(existing?.weightKg, snapshot.weightKg)
            val bodyFatPercent = merge(existing?.bodyFatPercent, snapshot.bodyFatPercent)
            val muscleMassKg = existing?.muscleMassKg
            val heightCm = merge(existing?.heightCm, snapshot.heightCm)
            val visceralFatLevel = existing?.visceralFatLevel
            val chestCm = existing?.chestCm
            val waistCm = existing?.waistCm
            val hipCm = existing?.hipCm
            val armCm = existing?.armCm
            val thighCm = existing?.thighCm
            val calfCm = existing?.calfCm
            val restingHeartRate = merge(existing?.restingHeartRate, snapshot.restingHeartRate)
            val boneMassKg = merge(existing?.boneMassKg, snapshot.boneMassKg)

            val changed = existing == null ||
                weightKg != existing.weightKg ||
                bodyFatPercent != existing.bodyFatPercent ||
                heightCm != existing.heightCm ||
                restingHeartRate != existing.restingHeartRate ||
                boneMassKg != existing.boneMassKg
            if (!changed) return null

            return BodyMeasurement(
                epochDay = epochDay,
                recordedAt = snapshot.timeEpochMs,
                slot = existing?.slot ?: BodySlot.ANY,
                weightKg = weightKg,
                bodyFatPercent = bodyFatPercent,
                muscleMassKg = muscleMassKg,
                heightCm = heightCm,
                visceralFatLevel = visceralFatLevel,
                chestCm = chestCm,
                waistCm = waistCm,
                hipCm = hipCm,
                armCm = armCm,
                thighCm = thighCm,
                calfCm = calfCm,
                restingHeartRate = restingHeartRate,
                boneMassKg = boneMassKg,
                // 新建才标记来源；补全已有记录时保留原来源（手动行不能被"洗"成同步行）
                source = existing?.source ?: DataSource.HEALTH_CONNECT,
            )
        }
    }
}
