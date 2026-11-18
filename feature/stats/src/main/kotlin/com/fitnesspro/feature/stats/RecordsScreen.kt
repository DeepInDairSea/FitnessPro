package com.fitnesspro.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fitnesspro.core.designsystem.R
import com.fitnesspro.core.designsystem.component.FitnessTopAppBar
import com.fitnesspro.core.designsystem.component.SoftCard
import com.fitnesspro.core.designsystem.formatWeightCompact
import com.fitnesspro.core.designsystem.formatWeightFromKg
import com.fitnesspro.core.designsystem.formatWeightNumberFromKg
import com.fitnesspro.core.designsystem.labelRes
import com.fitnesspro.core.designsystem.theme.FitnessTheme
import com.fitnesspro.core.designsystem.theme.NumericSize
import com.fitnesspro.core.designsystem.theme.numericTextStyle
import com.fitnesspro.core.domain.repository.ExerciseBestRecord
import com.fitnesspro.core.domain.repository.PersonalRecordRepository
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.repository.WorkoutRepository
import com.fitnesspro.core.model.PersonalRecord
import com.fitnesspro.core.model.PrType
import com.fitnesspro.core.model.SessionSummary
import com.fitnesspro.core.model.WeightUnit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

import com.fitnesspro.feature.stats.R as StatsR

/**
 * 独立"训练记录"页：只回答"我的最好成绩是什么"，
 * 详细复盘仍然留给历史记录页 —— 两个页面职责不混。
 */
data class RecordsUiState(
    val isLoading: Boolean = true,
    val bestRecords: List<ExerciseBestRecord> = emptyList(),
    val durationRanking: List<SessionSummary> = emptyList(),
    val prTimeline: List<PersonalRecord> = emptyList(),
    val weightUnit: WeightUnit = WeightUnit.KG,
) {
    val isEmpty: Boolean
        get() = bestRecords.isEmpty() && durationRanking.isEmpty() && prTimeline.isEmpty()
}

@HiltViewModel
class RecordsViewModel @Inject constructor(
    workoutRepository: WorkoutRepository,
    prRepository: PersonalRecordRepository,
    settings: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<RecordsUiState> = combine(
        workoutRepository.observeBestRecordsByExercise(),
        workoutRepository.observeHistory(query = "", limit = 300),
        prRepository.observeAll(),
        settings.settings,
    ) { best, history, prs, userSettings ->
        RecordsUiState(
            isLoading = false,
            // 纪录榜只留有实际成绩的动作，按最大重量从高到低
            bestRecords = best.values
                .filter {
                    it.bestWeightKg != null ||
                        (it.bestDistanceMeters ?: 0.0) > 0.0 ||
                        (it.bestReps ?: 0) > 0
                }
                .sortedWith(
                    compareByDescending<ExerciseBestRecord> { it.bestWeightKg ?: 0.0 }
                        .thenByDescending { it.bestVolumeKg ?: 0.0 },
                ),
            // 时长排行按单次训练总时长，取前 10
            durationRanking = history
                .filter { it.durationSeconds > 0 }
                .sortedByDescending { it.durationSeconds }
                .take(10),
            prTimeline = prs.take(30),
            weightUnit = userSettings.weightUnit,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordsUiState())
}

@Composable
fun RecordsScreen(
    onNavigateBack: () -> Unit,
    viewModel: RecordsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            FitnessTopAppBar(
                title = { Text(stringResource(StatsR.string.records_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(FitnessTheme.spacing.m),
            verticalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s),
        ) {
            if (state.isEmpty) {
                item(key = "empty") {
                    Text(
                        stringResource(StatsR.string.records_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@LazyColumn
            }

            item(key = "best-title") {
                SectionTitle(stringResource(StatsR.string.records_section_best))
            }
            itemsIndexed(state.bestRecords, key = { index, _ -> "best-$index" }) { _, record ->
                SoftCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(FitnessTheme.spacing.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            record.exerciseName.ifBlank { "—" },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            bestText(record, state.weightUnit),
                            style = numericTextStyle(NumericSize.Small),
                            color = FitnessTheme.colors.prHighlight,
                        )
                    }
                }
            }

            item(key = "duration-title") {
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                SectionTitle(stringResource(StatsR.string.records_section_duration))
            }
            items(state.durationRanking, key = { "duration-${it.id}" }) { session ->
                SoftCard {
                    Column(Modifier.padding(FitnessTheme.spacing.m)) {
                        Text(
                            session.planName.ifBlank { dateLabel(session.startedAt) },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            stringResource(
                                StatsR.string.records_duration_line,
                                dateLabel(session.startedAt),
                                session.durationSeconds / 60,
                                session.totalSets,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "timeline-title") {
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                SectionTitle(stringResource(StatsR.string.records_section_timeline))
            }
            items(state.prTimeline, key = { "pr-${it.id}" }) { record ->
                SoftCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(FitnessTheme.spacing.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                record.exerciseName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(record.prType.labelRes()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            when (record.prType) {
                                PrType.MAX_REPS -> "${record.value.toInt()} 次"
                                else -> formatWeightFromKg(record.value, state.weightUnit)
                            },
                            style = numericTextStyle(NumericSize.Small),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

/** 纪录口径随项目类型变化：重量 → 距离 → 次数 */
@Composable
private fun bestText(record: ExerciseBestRecord, unit: WeightUnit): String {
    val weight = record.bestWeightKg
    val distance = record.bestDistanceMeters
    val reps = record.bestReps
    return when {
        weight != null -> stringResource(
            StatsR.string.records_best_weight,
            formatWeightNumberFromKg(weight, unit),
            if (unit == WeightUnit.LB) "lb" else "kg",
            reps ?: 0,
        )
        (distance ?: 0.0) > 0.0 -> stringResource(
            StatsR.string.records_best_distance,
            formatWeightCompact(distance ?: 0.0),
        )
        else -> stringResource(StatsR.string.records_best_reps, reps ?: 0)
    }
}

private fun dateLabel(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
