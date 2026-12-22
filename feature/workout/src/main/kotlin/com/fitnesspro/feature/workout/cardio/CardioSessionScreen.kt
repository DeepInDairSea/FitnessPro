package com.fitnesspro.feature.workout.cardio

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitnesspro.core.designsystem.component.FitnessTopAppBar
import com.fitnesspro.core.designsystem.labelRes
import com.fitnesspro.core.designsystem.theme.FitnessTheme
import com.fitnesspro.core.designsystem.theme.NumericSize
import com.fitnesspro.core.designsystem.theme.numericTextStyle
import com.fitnesspro.core.model.CardioActivity
import com.fitnesspro.core.model.CardioMeasurement
import com.fitnesspro.feature.workout.R
import kotlinx.coroutines.launch

/**
 * 有氧运动**独立全屏页**：从训练页底部入口进入，开始记录后不再挤在动作卡里。
 *
 * 采集仍在 [CardioTrackingService] 前台服务里跑，本页只订阅 [CardioTrackerState]，
 * 所以息屏 / 切到别的 App / 旋转都不会丢数据。结束时把结果写回本次训练的一个
 * 「距离 + 时长」动作，走的是与训练页相同的落库路径。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardioSessionScreen(
    onNavigateBack: () -> Unit,
    viewModel: CardioSessionViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val initial = CardioActivity.fromKey(viewModel.initialActivityKey)
        ?: CardioActivity.OUTDOOR_RUN
    // 有氧清单来自动作库：内置 9 条 + 用户自建的有氧动作都能选，
    // 采集档位（GPS / 计步 / 计量维度）由动作的名字与类型推出来。
    val cardioExercises by viewModel.cardioExercises.collectAsStateWithLifecycle()
    // 动作库里的名字才是落库时要用的名字（addCardioExercise 按名字找动作定义），
    // 所以默认名用 seedName 而不是显示用的 label 文案
    val defaultName = initial.seedName
    var selectedActivity by remember { mutableStateOf(initial) }
    var selectedName by remember {
        mutableStateOf(viewModel.initialName.ifBlank { defaultName })
    }
    var pickerOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var askExit by remember { mutableStateOf(false) }

    val saveFailedText = stringResource(R.string.cardio_save_failed)
    val permissionDeniedText = stringResource(R.string.cardio_permission_denied)

    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        // 拒绝定位也不阻断：退化为「只记时长 / 步数」，仍可手动填写距离
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] != true) {
            scope.launch { snackbar.showSnackbar(permissionDeniedText) }
        }
        CardioTrackingService.start(context, selectedActivity, 0L)
    }

    fun leave() {
        CardioTrackingService.stop(context)
        onNavigateBack()
    }

    fun finish() {
        if (saving) return
        val result = viewModel.snapshot.value
        saving = true
        scope.launch {
            val ok = runCatching { viewModel.saveResult(selectedName, result) }
                .getOrDefault(false)
            CardioTrackingService.stop(context)
            if (ok) {
                onNavigateBack()
            } else {
                saving = false
                snackbar.showSnackbar(saveFailedText)
            }
        }
    }

    // 正在记录时返回键不能直接把页面丢掉：服务还在后台跑，用户会以为记录没了
    BackHandler(enabled = snapshot.isTracking) { askExit = true }

    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text(stringResource(R.string.cardio_exit_title)) },
            text = { Text(stringResource(R.string.cardio_exit_body)) },
            confirmButton = {
                TextButton(onClick = { askExit = false; leave() }) {
                    Text(stringResource(com.fitnesspro.core.designsystem.R.string.common_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { askExit = false }) {
                    Text(stringResource(com.fitnesspro.core.designsystem.R.string.common_cancel))
                }
            },
        )
    }

    Scaffold(
        topBar = {
            FitnessTopAppBar(
                title = { Text(stringResource(R.string.cardio_session_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (snapshot.isTracking) askExit = true else leave()
                    }) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(
                                com.fitnesspro.core.designsystem.R.string.common_close,
                            ),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FitnessTheme.spacing.m, vertical = FitnessTheme.spacing.m),
        ) {
            // 运动类型：开始后不可改，避免中途换标定参数导致距离口径不一致
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.cardio_pick_activity),
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                OutlinedButton(
                    onClick = { pickerOpen = true },
                    enabled = !snapshot.isTracking && !saving,
                ) { Text(selectedName) }
                DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                    cardioExercises.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.name) },
                            onClick = {
                                selectedName = option.name
                                selectedActivity = resolveCardioActivity(option.name, option.type)
                                pickerOpen = false
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(FitnessTheme.spacing.m))

            Spacer(Modifier.height(FitnessTheme.spacing.m))

            // 主指标：跟着运动类型换计量维度。
            // 跳绳按跳数、划船机/游泳只报时长，绝不再显示"0.00 km"这种假距离。
            val measurement = snapshot.measurement
            val minutes = snapshot.elapsedMs / 60_000
            val seconds = (snapshot.elapsedMs / 1000) % 60
            val durationText = "%02d:%02d".format(minutes, seconds)

            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(FitnessTheme.spacing.l),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = when (measurement) {
                            CardioMeasurement.DISTANCE -> stringResource(R.string.cardio_hud_distance)
                            CardioMeasurement.REPS -> stringResource(R.string.cardio_hud_reps)
                            CardioMeasurement.TIME -> stringResource(R.string.cardio_hud_duration)
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = when (measurement) {
                            CardioMeasurement.DISTANCE -> stringResource(
                                R.string.cardio_distance_km,
                                "%.2f".format(snapshot.distanceMeters / 1000.0),
                            )
                            CardioMeasurement.REPS -> stringResource(
                                R.string.cardio_reps_value,
                                snapshot.measuredReps ?: 0,
                            )
                            CardioMeasurement.TIME -> durationText
                        },
                        style = numericTextStyle(NumericSize.Large),
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.xs))
                    Text(
                        when {
                            !snapshot.isTracking -> stringResource(R.string.cardio_waiting_gps)
                            snapshot.isPaused -> stringResource(R.string.cardio_pause)
                            snapshot.isMoving -> stringResource(R.string.cardio_status_moving)
                            else -> stringResource(R.string.cardio_status_still)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Spacer(Modifier.height(FitnessTheme.spacing.m))

            val pace = (snapshot.currentPaceSecPerKm ?: snapshot.paceSecPerKm)?.let {
                stringResource(R.string.cardio_pace_value, it / 60, it % 60)
            } ?: "—"
            val accuracy = snapshot.accuracyMeters?.toInt()?.let {
                stringResource(R.string.cardio_accuracy_value, it)
            } ?: stringResource(R.string.cardio_waiting_gps)

            when (measurement) {
                CardioMeasurement.DISTANCE -> {
                    CardioStatRow(
                        stringResource(R.string.cardio_hud_duration) to durationText,
                        stringResource(R.string.cardio_session_pace) to pace,
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.s))
                    CardioStatRow(
                        stringResource(R.string.cardio_hud_speed) to stringResource(
                            R.string.cardio_speed_kmh,
                            "%.1f".format(snapshot.currentSpeedMps * 3.6),
                        ),
                        stringResource(R.string.cardio_hud_steps) to snapshot.steps.toString(),
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.s))
                    CardioStatRow(
                        stringResource(R.string.cardio_hud_accuracy) to accuracy,
                        stringResource(R.string.cardio_session_max_speed) to stringResource(
                            R.string.cardio_speed_kmh,
                            "%.1f".format(snapshot.maxSpeedMps * 3.6),
                        ),
                    )
                    if (snapshot.distanceIsEstimated) {
                        Spacer(Modifier.height(FitnessTheme.spacing.s))
                        Text(
                            stringResource(R.string.cardio_estimated_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                CardioMeasurement.REPS -> {
                    CardioStatRow(
                        stringResource(R.string.cardio_hud_duration) to durationText,
                        stringResource(R.string.cardio_hud_cadence) to (
                            snapshot.repsPerMinute?.let {
                                stringResource(R.string.cardio_cadence_value, it)
                            } ?: "—"
                            ),
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.s))
                    Text(
                        stringResource(R.string.cardio_measurement_reps_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                CardioMeasurement.TIME -> {
                    CardioStatRow(
                        stringResource(R.string.cardio_hud_duration) to durationText,
                        stringResource(R.string.cardio_hud_steps) to snapshot.steps.toString(),
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.s))
                    Text(
                        stringResource(R.string.cardio_measurement_time_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(FitnessTheme.spacing.s))
            Text(
                stringResource(R.string.cardio_permission_rationale),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(FitnessTheme.spacing.l))

            if (!snapshot.isTracking) {
                Button(
                    onClick = { permissions.launch(CardioTrackingService.REQUIRED_PERMISSIONS) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                ) {
                    Text(stringResource(R.string.cardio_start))
                }
            } else {
                Row(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            CardioTrackingService.setPaused(context, !snapshot.isPaused)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            stringResource(
                                if (snapshot.isPaused) R.string.cardio_resume else R.string.cardio_pause,
                            ),
                        )
                    }
                    Spacer(Modifier.width(FitnessTheme.spacing.s))
                    Button(
                        onClick = ::finish,
                        modifier = Modifier.weight(1f),
                        enabled = !saving,
                    ) {
                        Text(stringResource(R.string.cardio_session_finish))
                    }
                }
            }
        }
    }
}

@Composable
private fun CardioStatRow(first: Pair<String, String>, second: Pair<String, String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        CardioStat(first.first, first.second, Modifier.weight(1f))
        CardioStat(second.first, second.second, Modifier.weight(1f))
    }
}

@Composable
private fun CardioStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
