package com.fitnesspro.core.domain.calculator

import com.fitnesspro.core.model.ExerciseType
import com.fitnesspro.core.model.PrType
import com.fitnesspro.core.model.SetRecord
import com.fitnesspro.core.model.SetStatus
import com.fitnesspro.core.model.SetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PR 判定测试，对应 T10 / T11 */
class PersonalRecordDetectorTest {

    private val detector = PersonalRecordDetector()

    private fun workingSet(weight: Double?, reps: Int?, type: SetType = SetType.NORMAL) = SetRecord(
        exerciseType = ExerciseType.WEIGHT_REPS,
        setType = type,
        status = SetStatus.COMPLETED,
        weightKg = weight,
        reps = reps,
    )

    @Test
    fun `有氧组也能产生距离时长与速度纪录`() {
        val cardio = SetRecord(
            exerciseType = ExerciseType.DISTANCE_TIME,
            status = SetStatus.COMPLETED,
            distanceMeters = 5_000.0,
            durationSeconds = 1_500,
        )
        val hits = detector.detect(cardio, bodyWeightKg = null, existing = emptyMap())
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        assertTrue(hits.any { it.prType == PrType.MAX_DISTANCE && it.value == 5_000.0 })
        assertTrue(hits.any { it.prType == PrType.MAX_DURATION && it.value == 1_500.0 })
        assertTrue(hits.any { it.prType == PrType.MAX_SPEED && it.value > 3.0 })

        // 更短更慢的一次不该重复报纪录
        val worse = cardio.copy(distanceMeters = 3_000.0, durationSeconds = 1_500)
        val existing = hits.associate { it.prType to it.value }
        assertFalse(
            detector.detect(worse, null, existing)
                .filterIsInstance<PersonalRecordDetector.Result.Hit>()
                .any { it.prType == PrType.MAX_DISTANCE },
        )
    }

    @Test
    fun `次数纪录只看次数大小_不与重量捆绑`() {
        val existing = mapOf(
            PrType.MAX_WEIGHT to 40.0,
            PrType.MAX_REPS to 8.0,
        )
        val hits = detector.detect(workingSet(30.0, 12), bodyWeightKg = 75.0, existing = existing)
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        assertTrue("12 > 8 就应该更新次数纪录", hits.any { it.prType == PrType.MAX_REPS })
        assertFalse("30kg < 40kg 不该拿到最大重量纪录", hits.any { it.prType == PrType.MAX_WEIGHT })

        // 反向：重量更大但次数更少，重量更新、次数不更新。两项独立比较，互不拼接。
        val other = detector.detect(workingSet(50.0, 6), bodyWeightKg = 75.0, existing = existing)
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        assertTrue(other.any { it.prType == PrType.MAX_WEIGHT })
        assertFalse(other.any { it.prType == PrType.MAX_REPS })
    }

    // T10: 首次记录 —— 没有历史时应命中，且 previousValue 为 null
    @Test
    fun `first ever set hits all applicable records`() {
        val hits = detector.detect(workingSet(60.0, 8), bodyWeightKg = 75.0, existing = emptyMap())
        val types = hits.filterIsInstance<PersonalRecordDetector.Result.Hit>().map { it.prType }
        assertTrue(types.contains(PrType.MAX_WEIGHT))
        assertTrue(types.contains(PrType.MAX_VOLUME_SET))
        assertTrue(types.contains(PrType.MAX_E1RM))
        val weightHit = hits.filterIsInstance<PersonalRecordDetector.Result.Hit>()
            .first { it.prType == PrType.MAX_WEIGHT }
        assertEquals(null, weightHit.previousValue)
    }

    // T11: 热身组不参与判定
    @Test
    fun `warmup set never produces a record`() {
        val hits = detector.detect(
            workingSet(100.0, 10, SetType.WARMUP),
            bodyWeightKg = 75.0,
            existing = emptyMap(),
        )
        assertTrue(hits.isEmpty())
    }

    @Test
    fun `drop and failure sets are excluded by default`() {
        assertTrue(detector.detect(workingSet(200.0, 5, SetType.DROP), 75.0, emptyMap()).isEmpty())
        assertTrue(detector.detect(workingSet(200.0, 5, SetType.FAILURE), 75.0, emptyMap()).isEmpty())
        // 显式开启后应参与
        assertFalse(
            detector.detect(
                workingSet(200.0, 5, SetType.DROP), 75.0, emptyMap(),
                includeDropAndFailure = true,
            ).isEmpty()
        )
    }

    @Test
    fun `skipped set never produces a record`() {
        val set = SetRecord(
            exerciseType = ExerciseType.WEIGHT_REPS,
            status = SetStatus.SKIPPED,
            weightKg = 200.0,
            reps = 5,
        )
        assertTrue(detector.detect(set, 75.0, emptyMap()).isEmpty())
    }

    @Test
    fun `no record when below existing`() {
        val existing = mapOf(
            PrType.MAX_WEIGHT to 100.0,
            PrType.MAX_E1RM to 120.0,
            PrType.MAX_VOLUME_SET to 900.0,
            PrType.MAX_REPS to 10.0,
        )
        val hits = detector.detect(workingSet(80.0, 8), 75.0, existing)
        assertTrue(hits.isEmpty())
    }

    @Test
    fun `beats previous weight but not estimated one rep max`() {
        // 上次 100kg × 1（e1RM 100）；本次 90kg × 12 → e1RM 126，两者都破
        val existing = mapOf(PrType.MAX_WEIGHT to 100.0, PrType.MAX_E1RM to 100.0)
        val hits = detector.detect(workingSet(90.0, 12), 75.0, existing)
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
            .map { it.prType }
        assertFalse(hits.contains(PrType.MAX_WEIGHT))
        assertTrue(hits.contains(PrType.MAX_E1RM))
    }

    @Test
    fun `high reps produce no one rep max record`() {
        val hits = detector.detect(workingSet(40.0, 20), 75.0, emptyMap())
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
            .map { it.prType }
        assertFalse(hits.contains(PrType.MAX_E1RM))
        // 但重量与容量仍然可以破纪录
        assertTrue(hits.contains(PrType.MAX_WEIGHT))
    }

    @Test
    fun `zero weight produces no weight record`() {
        val hits = detector.detect(workingSet(0.0, 10), 75.0, emptyMap())
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
            .map { it.prType }
        assertFalse(hits.contains(PrType.MAX_WEIGHT))
    }

    @Test
    fun `primary hit prefers max weight`() {
        val hits = detector.detect(workingSet(60.0, 8), 75.0, emptyMap())
        val primary = detector.primaryHit(hits)!!
        assertEquals(PrType.MAX_WEIGHT, primary.prType)
    }

    // ---- 用户报「15kg×12 次也算新纪录」的回归 ----

    /**
     * 同一场训练里：15kg×15 是新纪录，紧跟着的 15kg×12 **不是**。
     *
     * 之前会误判的原因是 1RM：>12 次时估算不可靠、返回 null，所以 15kg×15 那组
     * 根本没产出 1RM；接着 15kg×12 反而是第一次能算出 1RM，previous 为空 →
     * 被判成"新 1RM 纪录"。现在首次 1RM 只写库不提示。
     */
    @Test
    fun `同重量下次数更少的那组不算新纪录`() {
        val first = detector.detect(workingSet(15.0, 15), 75.0, emptyMap())
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        // 第一组是纪录
        assertTrue(first.any { it.announce })
        // 把第一组的结果当成已有纪录，再判定第二组
        val existing = first.associate { it.prType to it.value }
        val second = detector.detect(workingSet(15.0, 12), 75.0, existing)
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()

        assertTrue(
            "15kg×12 不该被判成新纪录，实际命中：${second.map { it.prType to it.announce }}",
            second.none { it.announce },
        )
    }

    @Test
    fun `首次 1RM 只写库不提示`() {
        val hits = detector.detect(workingSet(15.0, 8), 75.0, emptyMap())
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        val e1rm = hits.first { it.prType == PrType.MAX_E1RM }
        assertFalse("首次 1RM 不该弹提示", e1rm.announce)
        // 但仍然要产出，供上层写库作为基线
        assertTrue(e1rm.value > 0.0)
        // 提示列表里不能出现它
        assertTrue(detector.primaryHit(hits) != null)
        assertEquals(
            PrType.MAX_WEIGHT,
            detector.primaryHit(hits)!!.prType,
        )
    }

    @Test
    fun `超过历史 1RM 时才提示`() {
        // 12 次是 1RM 估算的可靠上限（>12 返回 null），Epley: 15×(1+12/30)=21
        val existing = mapOf(
            PrType.MAX_WEIGHT to 15.0,
            PrType.MAX_E1RM to 20.0,
            PrType.MAX_VOLUME_SET to 150.0,
            PrType.MAX_REPS to 12.0,
        )
        val hits = detector.detect(workingSet(15.0, 12), 75.0, existing)
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        val e1rm = hits.firstOrNull { it.prType == PrType.MAX_E1RM }
        assertTrue("超过了历史 1RM 就该提示", e1rm != null && e1rm.announce)
        assertEquals(21.0, e1rm!!.value, 0.01)
    }

    /** 超过 12 次时 1RM 估算不可靠（返回 null），这时不该产生任何 1RM 命中 */
    @Test
    fun `超过可靠次数上限时不产生 1RM 命中`() {
        val hits = detector.detect(workingSet(15.0, 15), 75.0, emptyMap())
            .filterIsInstance<PersonalRecordDetector.Result.Hit>()
        assertTrue(hits.none { it.prType == PrType.MAX_E1RM })
    }
}
