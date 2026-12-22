package com.fitnesspro.core.domain.calculator

import com.fitnesspro.core.model.OneRmFormula
import com.fitnesspro.core.model.PrType
import com.fitnesspro.core.model.SetRecord
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.UnitConversion

/**
 * 个人纪录判定 —— 口径只有一句话：
 *
 * **每项纪录 = 该动作全部历史正式组中，同一指标的最大值；严格变大才算新纪录。**
 *
 * 具体指标（每一项都单独取 max，互不拼接）：
 *  - 最大重量：max(weightKg)，需至少 1 次
 *  - 最多次数：max(totalReps)，**不设重量门槛**（用户要的就是简单比较；
 *    展示时带出同一组的重量，避免"5kg×30 当作大重量选手的次数纪录"的歧义）
 *  - 单组最大容量：max(该组容量，按动作容量口径)
 *  - 最大估算 1RM：max(estimate)，次数超过可靠上限时不算
 *  - 最远距离 / 最长时长 / 最高平均速度：有氧三项
 *
 * 三条硬规则（都在单元测试里锁住）：
 *  1. 只有**正式组**参与判定 —— 热身组重量往往很低不会误报，但递减组会误报，因此一并排除
 *  2. 只有**已完成**的组参与 —— 跳过/失败的组不算
 *  3. 1RM 估算在次数 > [OneRmCalculator.MAX_RELIABLE_REPS] 时返回 null，不参与判定
 *
 * 纪录表（`personal_record`）只是这份计算的**缓存**，不是判定依据；
 * 任何历史改动都要用本类重算对账（见 PersonalRecordRepository.rebuildAll）。
 */
class PersonalRecordDetector {

    sealed interface Result {
        data class Hit(
            val prType: PrType,
            val value: Double,
            val previousValue: Double?,
            val reps: Int? = null,
            /**
             * false = **只落库、不提示**。
             *
             * 用于 1RM 这类估算值：它由公式推算，不是真实纪录，首次产生一个估算值
             * 不该弹"新纪录"。但仍然要写进纪录表，否则永远没有基线、以后也永远不会
             * 触发"超过历史 1RM"的提示。
             */
            val announce: Boolean = true,
        ) : Result
    }

    /**
     * @param set           本次完成的组
     * @param bodyWeightKg  自身体重，用于自重动作的单组容量
     * @param existing      该动作当前已存在的 PR（key = PrType，value = 数值）
     * @param oneRmFormula  估算公式（跟随用户设置）
     * @param includeDropAndFailure 递减组/力竭组是否参与判定，默认不参与
     */
    fun detect(
        set: SetRecord,
        bodyWeightKg: Double?,
        existing: Map<PrType, Double>,
        oneRmFormula: OneRmFormula = OneRmFormula.AUTO,
        includeDropAndFailure: Boolean = false,
    ): List<Result> {
        if (!isEligible(set, includeDropAndFailure)) return emptyList()

        val results = mutableListOf<Result>()

        // 1) 单组最大重量（必须有有效次数，否则"空杆放上去"也算纪录了）
        val weight = set.weightKg
        val totalReps = set.totalReps
        if (weight != null && weight > 0.0 && totalReps >= 1) {
            val previous = existing[PrType.MAX_WEIGHT]
            if (previous == null || weight > previous) {
                results += Result.Hit(PrType.MAX_WEIGHT, weight, previous, totalReps)
            }
        }

        // 1b) 单组最多次数 = 单纯的历史最大次数。
        // 之前额外要求"重量不低于历史最大重量"，导致 40kg×8 存在时 30kg×12 不报次数纪录，
        // 用户看到的就是"明明 12 比 8 多却不更新"。按统一口径去掉这个隐藏条件，
        // 该动作的负重上下文由 Hits 的 weightKg/reps 带出展示，不参与比较。
        if (totalReps >= 1) {
            val previous = existing[PrType.MAX_REPS]
            if (previous == null || totalReps > previous) {
                results += Result.Hit(PrType.MAX_REPS, totalReps.toDouble(), previous, totalReps)
            }
        }

        // 2) 单组最大容量
        val volume = VolumeCalculator.setVolume(set, bodyWeightKg, includeWarmup = false)
        if (volume > 0.0) {
            val previous = existing[PrType.MAX_VOLUME_SET]
            if (previous == null || volume > previous) {
                results += Result.Hit(PrType.MAX_VOLUME_SET, UnitConversion.round2(volume), previous, totalReps)
            }
        }

        // 3) 最大估算 1RM
        // 注意：单侧动作用单侧次数，不能用左右之和（会算高一倍）
        val estimationReps = set.repsForEstimation
        if (weight != null && estimationReps != null) {
            val estimated = OneRmCalculator.estimate(weight, estimationReps, oneRmFormula)
            if (estimated != null) {
                val previous = existing[PrType.MAX_E1RM]
                // **首次产生估算值不提示**。
                // 这是用户报"15kg×12 次也算新纪录"的根因：
                // 1RM 在 >12 次时不可靠、返回 null，于是 15kg×15 那组根本没产出 1RM；
                // 紧接着的 15kg×12 反而是第一次能算出 1RM，previous 为空 → 被判成"新纪录"。
                // 用户看到的就是"15 次没记录、12 次反而记录了"，完全无法理解。
                // 现在首次只写库（announce = false）作为基线，之后真的超过它才提示。
                val announce = previous != null
                if (previous == null || estimated > previous) {
                    results += Result.Hit(PrType.MAX_E1RM, estimated, previous, estimationReps, announce)
                }
            }
        }

        // 4) 有氧纪录：距离 / 时长 / 平均速度。
        // 有氧组没有重量和次数，前面四种力量口径都不会命中；不在这里补上，
        // 用户跑得再远也永远看不到新纪录。
        val distance = set.distanceMeters
        if (distance != null && distance > 0.0) {
            val previous = existing[PrType.MAX_DISTANCE]
            if (previous == null || distance > previous) {
                results += Result.Hit(PrType.MAX_DISTANCE, distance, previous)
            }
        }
        val duration = set.durationSeconds
        if (duration != null && duration > 0) {
            val previous = existing[PrType.MAX_DURATION]
            if (previous == null || duration > previous) {
                results += Result.Hit(PrType.MAX_DURATION, duration.toDouble(), previous)
            }
        }
        if (distance != null && duration != null && duration >= 1 && distance > 0.0) {
            val speed = distance * 1000.0 / duration
            val previous = existing[PrType.MAX_SPEED]
            if (previous == null || speed > previous) {
                results += Result.Hit(PrType.MAX_SPEED, speed, previous)
            }
        }

        return results
    }

    private fun isEligible(set: SetRecord, includeDropAndFailure: Boolean): Boolean {
        if (!set.isWorkingAndCompleted) return false
        if (includeDropAndFailure) return true
        return set.setType == SetType.NORMAL || set.setType == SetType.AMRAP
    }

    /**
     * 只返回"最重要的那一条"，避免同一次完成弹三个 PR 提示。
     * 优先级：最大重量 > 估算 1RM > 单组容量。
     *
     * 只在**要提示**的命中里选：announce = false 的（首次 1RM 基线）不该弹提示。
     */
    fun primaryHit(results: List<Result>): Result.Hit? =
        results.filterIsInstance<Result.Hit>()
            .filter { it.announce }
            .maxByOrNull { importance(it.prType) }

    private fun importance(type: PrType): Int = when (type) {
        PrType.MAX_WEIGHT -> 7
        PrType.MAX_E1RM -> 6
        PrType.MAX_VOLUME_SET -> 5
        PrType.MAX_REPS -> 4
        PrType.MAX_DISTANCE -> 3
        PrType.MAX_DURATION -> 2
        PrType.MAX_SPEED -> 1
    }
}
