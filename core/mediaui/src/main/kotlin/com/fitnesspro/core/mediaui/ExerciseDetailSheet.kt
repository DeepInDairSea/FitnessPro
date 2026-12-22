package com.fitnesspro.core.mediaui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import com.fitnesspro.core.designsystem.R as DesignSystemR
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fitnesspro.core.designsystem.component.VerticalBarChart
import com.fitnesspro.core.designsystem.theme.FitnessTheme
import com.fitnesspro.core.designsystem.theme.muscleColor
import com.fitnesspro.core.designsystem.labelRes
import com.fitnesspro.core.model.Exercise
import com.fitnesspro.core.model.ExerciseTrendPoint
import com.fitnesspro.core.model.MediaRef
import com.fitnesspro.core.model.UnitConversion
import com.fitnesspro.core.model.WeightUnit
import com.fitnesspro.core.domain.repository.ExerciseDaySet
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 图表时间范围。周/月按天画，季按周聚合，年按月聚合，保证柱子数量始终可读 */
private enum class ChartRange(val days: Int) {
    WEEK(7),
    MONTH(30),
    QUARTER(90),
    YEAR(365),
}

private fun ChartRange.labelRes() = when (this) {
    ChartRange.WEEK -> R.string.exercise_detail_range_week
    ChartRange.MONTH -> R.string.exercise_detail_range_month
    ChartRange.QUARTER -> R.string.exercise_detail_range_quarter
    ChartRange.YEAR -> R.string.exercise_detail_range_year
}

/** 重量图的可切换口径：单次最大重量 vs 加权平均重量 */
private enum class WeightMetric { MAX, AVERAGE }

private data class TrendBucket(
    val day: Long,
    val maxWeightKg: Double?,
    val avgWeightKg: Double?,
    val volumeKg: Double,
)

/**
 * 把历史点按时间范围聚合成柱。
 *
 * **只保留真正练过的那几天**：以前把没练的日期也补成空桶，30 天里 26 天空着，
 * 柱子被压得又细又矮，数值还得靠右边的峰值自己换算。现在一根柱子就是一次训练，
 * 每根柱子头顶直接标数值，一眼就能看出"上次多重、做了多少容量"。
 */
private fun buildTrendBuckets(
    trend: List<ExerciseTrendPoint>,
    range: ChartRange,
): List<TrendBucket> {
    val today = LocalDate.now().toEpochDay()
    val start = today - range.days + 1
    val bucketStart: (Long) -> Long = { day ->
        when (range) {
            ChartRange.WEEK, ChartRange.MONTH -> day
            ChartRange.QUARTER -> day - day % 7
            ChartRange.YEAR -> LocalDate.ofEpochDay(day).withDayOfMonth(1).toEpochDay()
        }
    }
    val byBucket = trend
        .filter { it.epochDay in start..today }
        .groupBy { point -> bucketStart(point.epochDay) }
    return byBucket.keys
        .sorted()
        .mapNotNull { key ->
            val points = byBucket[key].orEmpty()
            if (points.isEmpty()) return@mapNotNull null
            val withReps = points.filter { it.totalReps > 0 }
            val reps = withReps.sumOf { it.totalReps }
            TrendBucket(
                day = key,
                maxWeightKg = points.mapNotNull { it.bestWeightKg }.maxOrNull(),
                // 平均重量按次数加权，和这一段的容量/次数口径一致
                avgWeightKg = if (reps > 0) {
                    withReps.sumOf { it.volumeKg } / reps
                } else {
                    null
                },
                volumeKg = points.sumOf { it.volumeKg },
            )
        }
}

/**
 * 动作详情底部弹层：训练页与计划编辑页共用的"查看动作说明"入口。
 *
 * 种子数据里每个动作都带 instructions（分号分隔的要领 + 变式）、器械、肌群、
 * 默认组数/次数/休息，但训练与做计划时一直没有入口能看到 —— 这里把它们集中呈现。
 *
 * 布局顺序按"训练中最常查什么"排：**历史数据在最上面**（上次多重、做了多少容量），
 * 其次才是处方默认值与动作要领。点柱子后当天各组直接出现在图表正下方，
 * 不需要回到顶部再往下翻。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseDetailSheet(
    exercise: Exercise?,
    onDismiss: () -> Unit,
    onPlayMedia: (MediaRef) -> Unit = {},
    /** 该动作的历史趋势（按天聚合，已排除热身组与非完成会话） */
    trend: List<ExerciseTrendPoint> = emptyList(),
    /** 图表主色；默认跟随动作主肌群身份色 */
    accentColor: Color? = null,
    /** 重命名动作；计划与历史的名称快照由仓库层同步 */
    onRename: (String) -> Unit = {},
    /** 点柱子：把该日明细查出来 */
    onSelectDay: (Long) -> Unit = {},
    /** 当前选中的日期（epochDay） */
    selectedDay: Long? = null,
    /** 选中日期实际完成的各组；0 次的记录已被过滤掉 */
    daySets: List<ExerciseDaySet> = emptyList(),
    weightUnit: WeightUnit = WeightUnit.KG,
) {
    // remember 必须在早退之前，避免 exercise 从 null 变成非 null 时组合结构变化
    var editingName by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }
    // 滚动状态提到弹层外面：点柱子会让内容变高，状态跟着弹层内容重建就会跳回顶部
    val scrollState = rememberScrollState()
    val dayDetailBringIntoView = remember { BringIntoViewRequester() }
    if (exercise == null) return
    LaunchedEffect(exercise.id) {
        nameInput = exercise.name
        editingName = false
    }
    // 选中某天后把明细滚进可视区：明细就长在图表下面，但图表可能已经贴着屏幕下沿
    LaunchedEffect(selectedDay, daySets.size) {
        if (selectedDay != null) runCatching { dayDetailBringIntoView.bringIntoView() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = FitnessTheme.spacing.l)
                .padding(bottom = FitnessTheme.spacing.xl),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExerciseMedia(
                    media = exercise.media,
                    size = 64.dp,
                    onClick = { exercise.media?.let(onPlayMedia) },
                )
                Spacer(Modifier.width(FitnessTheme.spacing.m))
                Column(Modifier.weight(1f)) {
                    if (editingName) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it.take(40) },
                            singleLine = true,
                            label = { Text(stringResource(R.string.exercise_detail_rename)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs)) {
                            TextButton(
                                onClick = {
                                    val next = nameInput.trim()
                                    if (next.isNotBlank() && next != exercise.name) {
                                        onRename(next)
                                    }
                                    editingName = false
                                },
                            ) {
                                Text(stringResource(DesignSystemR.string.common_save))
                            }
                            TextButton(onClick = { editingName = false }) {
                                Text(stringResource(DesignSystemR.string.common_cancel))
                            }
                        }
                    } else {
                        Text(
                            exercise.name,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        TextButton(onClick = { editingName = true }) {
                            Text(stringResource(R.string.exercise_detail_rename))
                        }
                    }
                    Spacer(Modifier.height(FitnessTheme.spacing.xs))
                    Text(
                        buildString {
                            append(stringResource(exercise.primaryMuscle.labelRes()))
                            exercise.subGroup?.let { append(" · ").append(it) }
                            append(" · ").append(stringResource(exercise.equipment.labelRes()))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(FitnessTheme.spacing.m))

            // ---------------- 历史数据：训练中最常查的部分，放最上面 ----------------
            val accent = accentColor ?: muscleColor(exercise.primaryMuscle)
            var chartRange by remember { mutableStateOf(ChartRange.MONTH) }
            var weightMetric by remember { mutableStateOf(WeightMetric.MAX) }
            val buckets = buildTrendBuckets(trend, chartRange)
            val dayLabel = DateTimeFormatter.ofPattern("M/d")
            val monthLabel = DateTimeFormatter.ofPattern("M月")
            val formatBucketDay: (Long) -> String = { day ->
                if (chartRange == ChartRange.YEAR) {
                    LocalDate.ofEpochDay(day).format(monthLabel)
                } else {
                    LocalDate.ofEpochDay(day).format(dayLabel)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs)) {
                ChartRange.entries.forEach { range ->
                    FilterChip(
                        selected = chartRange == range,
                        onClick = { chartRange = range },
                        label = { Text(stringResource(range.labelRes())) },
                    )
                }
            }
            Spacer(Modifier.height(FitnessTheme.spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs)) {
                FilterChip(
                    selected = weightMetric == WeightMetric.MAX,
                    onClick = { weightMetric = WeightMetric.MAX },
                    label = { Text(stringResource(R.string.exercise_detail_metric_max)) },
                )
                FilterChip(
                    selected = weightMetric == WeightMetric.AVERAGE,
                    onClick = { weightMetric = WeightMetric.AVERAGE },
                    label = { Text(stringResource(R.string.exercise_detail_metric_avg)) },
                )
            }
            Spacer(Modifier.height(FitnessTheme.spacing.m))

            // 季/年是按周/月聚合的，一根柱子对应多天，无法对应到"某天做了哪几组"。
            // 只有按天画的周/月才允许点开明细。
            val clickable = chartRange == ChartRange.WEEK || chartRange == ChartRange.MONTH

            VerticalBarChart(
                title = stringResource(R.string.exercise_detail_chart_weight),
                samples = buckets.map { bucket ->
                    val value = when (weightMetric) {
                        WeightMetric.MAX -> bucket.maxWeightKg
                        WeightMetric.AVERAGE -> bucket.avgWeightKg
                    } ?: 0.0
                    // 图表按用户当前单位画：设置成磅时不该还显示 kg
                    bucket.day to UnitConversion.fromKg(value, weightUnit).toFloat()
                },
                color = accent,
                valueFormatter = { "%.1f".format(it) },
                emptyText = stringResource(R.string.exercise_detail_chart_empty),
                dateFormatter = formatBucketDay,
                maxBars = 400,
                onBarClick = if (clickable) onSelectDay else null,
                selectedDay = selectedDay.takeIf { clickable },
            )
            Spacer(Modifier.height(FitnessTheme.spacing.m))
            VerticalBarChart(
                title = stringResource(R.string.exercise_detail_chart_volume),
                samples = buckets.map { bucket ->
                    bucket.day to UnitConversion.fromKg(bucket.volumeKg, weightUnit).toFloat()
                },
                color = accent,
                valueFormatter = { "%.0f".format(it) },
                emptyText = stringResource(R.string.exercise_detail_chart_empty),
                dateFormatter = formatBucketDay,
                maxBars = 400,
                onBarClick = if (clickable) onSelectDay else null,
                selectedDay = selectedDay.takeIf { clickable },
            )

            if (!clickable) {
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Text(
                    stringResource(R.string.exercise_detail_chart_aggregated_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 当天各组：紧跟在两张图下面，点哪根柱子就在这儿展开
            if (clickable && selectedDay != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = FitnessTheme.spacing.m)
                        .bringIntoViewRequester(dayDetailBringIntoView),
                ) {
                    Text(
                        stringResource(
                            R.string.exercise_detail_day_sets_title,
                            LocalDate.ofEpochDay(selectedDay).format(dayLabel),
                            daySets.size,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.xs))
                    if (daySets.isEmpty()) {
                        Text(
                            stringResource(R.string.exercise_detail_day_sets_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        daySets.forEachIndexed { index, set ->
                            Text(
                                stringResource(
                                    R.string.exercise_detail_day_set_row,
                                    index + 1,
                                    set.weightKg?.let {
                                        UnitConversion.formatWeightFromKg(it, weightUnit)
                                    } ?: "—",
                                    set.totalReps,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            // ---------------- 处方默认值 ----------------
            Spacer(Modifier.height(FitnessTheme.spacing.l))
            Text(
                stringResource(
                    R.string.exercise_detail_defaults,
                    exercise.defaultSets,
                    exercise.defaultReps ?: "-",
                    exercise.defaultRestSeconds,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )

            // ---------------- 动作要领 ----------------
            Spacer(Modifier.height(FitnessTheme.spacing.l))
            Text(
                stringResource(R.string.exercise_detail_instructions_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(FitnessTheme.spacing.s))

            val steps = exercise.instructions
                ?.split("\n")
                ?.firstOrNull()
                ?.split(';')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            if (steps.isEmpty()) {
                Text(
                    stringResource(R.string.exercise_detail_no_instructions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s)) {
                    steps.forEachIndexed { index, step ->
                        Row {
                            Text(
                                "${index + 1}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(FitnessTheme.spacing.s))
                            Text(step, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            // 变式说明：instructions 第二段以"变式："开头
            val variation = exercise.instructions
                ?.split("\n")
                ?.firstOrNull { it.startsWith("变式") }
            if (variation != null) {
                Spacer(Modifier.height(FitnessTheme.spacing.m))
                Text(
                    variation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
