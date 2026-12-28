package com.fitnesspro.feature.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.fitnesspro.core.designsystem.component.FitnessTopAppBar
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fitnesspro.core.common.navigation.NavResultBus
import com.fitnesspro.core.common.navigation.NavResults
import com.fitnesspro.core.data.workout.LogSetInput
import com.fitnesspro.core.data.workout.SummaryInput
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import com.fitnesspro.core.domain.calculator.AdvancedCalorieEstimator
import com.fitnesspro.core.domain.calculator.RepsRange
import com.fitnesspro.core.domain.calculator.TrainingAdvisor
import com.fitnesspro.core.designsystem.component.LabelChip
import com.fitnesspro.core.designsystem.component.LoadingState
import com.fitnesspro.core.designsystem.component.PrBadge
import com.fitnesspro.core.designsystem.component.SoftCard
import com.fitnesspro.core.designsystem.component.SetStatusDot
import com.fitnesspro.core.designsystem.component.roleAccentColor
import com.fitnesspro.core.designsystem.formatDuration
import com.fitnesspro.core.designsystem.formatVolume
import com.fitnesspro.core.designsystem.formatWeightCompact
import com.fitnesspro.core.designsystem.formatWeightFromKg
import com.fitnesspro.core.designsystem.formatWeightNumberFromKg
import com.fitnesspro.core.designsystem.weightUnitSymbol
import com.fitnesspro.core.designsystem.theme.FitnessTheme
import com.fitnesspro.core.designsystem.theme.LocalFitnessAccent
import com.fitnesspro.core.designsystem.theme.NumericSize
import com.fitnesspro.feature.workout.timer.RestAlarmRecovery
import com.fitnesspro.feature.workout.timer.RestAlertController
import com.fitnesspro.feature.workout.voice.WorkoutVoiceCoach
import com.fitnesspro.core.designsystem.theme.numericTextStyle
import com.fitnesspro.core.domain.repository.ExerciseRepository
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.repository.StatsRepository
import com.fitnesspro.core.domain.repository.ExerciseDaySet
import com.fitnesspro.core.designsystem.labelRes
import com.fitnesspro.core.model.ActiveExercise
import com.fitnesspro.core.model.Exercise
import com.fitnesspro.core.model.ExerciseFilter
import com.fitnesspro.core.model.ExerciseRole
import com.fitnesspro.core.model.ExerciseTrendPoint
import com.fitnesspro.core.model.MuscleGroup
import com.fitnesspro.core.model.ActiveSet
import com.fitnesspro.core.model.ActiveWorkout
import com.fitnesspro.core.model.CalorieEstimationMode
import com.fitnesspro.core.mediaui.ExerciseDetailSheet
import com.fitnesspro.core.mediaui.MediaAttachSheet
import com.fitnesspro.core.mediaui.ExerciseMedia
import com.fitnesspro.core.mediaui.MEDIA_SIZE_SMALL
import com.fitnesspro.core.model.MediaRef
import com.fitnesspro.core.model.PrType
import com.fitnesspro.core.model.RestState
import com.fitnesspro.core.model.roleBlocks
import com.fitnesspro.core.model.SetStatus
import com.fitnesspro.core.model.SetType
import com.fitnesspro.core.model.SetRecord
import com.fitnesspro.core.model.UnitConversion
import com.fitnesspro.feature.workout.timer.ExactAlarm
import com.fitnesspro.core.model.UserSettings
import com.fitnesspro.core.model.WeightUnit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import com.fitnesspro.core.model.result.Outcome
import com.fitnesspro.core.model.result.onFailure
import timber.log.Timber
import kotlinx.coroutines.launch
import javax.inject.Inject

// 本模块自己的 R（namespace = com.fitnesspro.feature.workout）
import com.fitnesspro.feature.workout.R
// 设计系统字符串（关闭、完成、热身组等）显式别名，避免与上面混淆
import com.fitnesspro.core.designsystem.R as DesignSystemR

/** 破纪录庆祝：一次性事件，UI 播完动画后调用 [WorkoutViewModel.onConsumeCelebration] 消费掉 */
data class PrCelebration(
    val exerciseName: String,
    val prType: PrType,
    val value: Double,
    /** 用于让连续两次破纪录都能重新触发动画 */
    val token: Long,
    /** 破纪录时该动作生效的单位；PR 的 value 是内部 kg 值，展示时要换算 */
    val unit: WeightUnit = WeightUnit.KG,
)

data class WorkoutUiState(
    val isLoading: Boolean = true,
    val workout: ActiveWorkout? = null,
    val settings: UserSettings = UserSettings(),
    val celebration: PrCelebration? = null,
    /**
     * 每个动作的渐进超负荷建议，key = workoutExerciseId。
     * 只作为**文案提示**，绝不自动改写用户输入（PRD FR-14）。
     */
    val loadSuggestions: Map<Long, TrainingAdvisor.LoadSuggestion> = emptyMap(),
    /** 写入失败的提示（目前主要是"结束训练"失败）。非空时用 Snackbar 展示 */
    val errorMessage: String? = null,
    /** 操作结果提示（热身组生成成功/失败等），与 errorMessage 共用 Snackbar */
    val userMessage: String? = null,
    /** 正在结束训练：禁用按钮防连点，避免提交两次 */
    val isFinishing: Boolean = false,
    /**
     * 休息结束的闹铃/震动/语音是否正在播放。
     * 来自 Application 级单例 `RestAlertController`，状态栏按钮、前台服务超时、
     * 新一轮休息都会把它置回 false；页面重建也能立刻拿到当前值，不会闪一下隐藏。
     */
    val isAlerting: Boolean = false,
)

@HiltViewModel
class WorkoutViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val sessionManager: WorkoutSessionManager,
    private val settings: SettingsRepository,
    private val exerciseRepository: ExerciseRepository,
    private val statsRepository: StatsRepository,
    private val navResultBus: NavResultBus,
    private val alertController: RestAlertController,
    private val alarmRecovery: RestAlarmRecovery,
    private val voiceCoach: WorkoutVoiceCoach,
) : ViewModel() {

    val sessionId: Long = savedStateHandle.get<Long>("sessionId") ?: 0L

    /**
     * 瞬时状态（庆祝 / 错误 / 提交中）。
     *
     * 合并成一个流而不是三个独立的流：`combine` 的参数数量是有上限的，
     * 每多一个流就要多一个参数，很快就不可读了。
     */
    private data class TransientState(
        val celebration: PrCelebration? = null,
        val errorMessage: String? = null,
        val userMessage: String? = null,
        val isFinishing: Boolean = false,
    )

    private val transient = MutableStateFlow(TransientState())

    /** 动作详情弹层：非空时显示（点动作名称打开，看要领/器械/处方默认值） */
    private val detailExercise = MutableStateFlow<Exercise?>(null)
    val detailExerciseState: StateFlow<Exercise?> = detailExercise.asStateFlow()

    /**
     * 「+ 有氧」的清单：动作库里 primaryMuscle = 有氧 的全部动作（内置 9 条 + 用户自建）。
     * 不再写死 CardioActivity 枚举 —— 自建一个有氧动作后这里立刻就能选到。
     */
    val cardioExercisesState: StateFlow<List<Exercise>> = exerciseRepository
        .observeFiltered(ExerciseFilter(muscle = MuscleGroup.CARDIO))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 「+ 有氧」把动作库里选中的有氧动作加进本次训练。
     *
     * 与普通「临时加动作」走完全相同的 [WorkoutSessionManager.addAdhocExercise] 路径：
     * 有氧不再单开采集页，后续就是普通的「完成一组」——按动作类型填时长/距离/次数。
     */
    fun onAddCardioExercise(definitionId: Long) {
        viewModelScope.launch { sessionManager.addAdhocExercise(sessionId, definitionId) }
    }

    /** 动作详情里的两张历史柱状图数据：按天聚合，打开弹层时查一次 */
    private val detailTrend = MutableStateFlow<List<ExerciseTrendPoint>>(emptyList())
    val detailTrendState: StateFlow<List<ExerciseTrendPoint>> = detailTrend.asStateFlow()

    /** 柱状图当前选中的日期与当天各组明细 */
    private val selectedTrendDay = MutableStateFlow<Long?>(null)
    val selectedTrendDayState: StateFlow<Long?> = selectedTrendDay.asStateFlow()
    private val trendDaySets = MutableStateFlow<List<ExerciseDaySet>>(emptyList())
    val trendDaySetsState: StateFlow<List<ExerciseDaySet>> = trendDaySets.asStateFlow()

    fun openExerciseDetail(definitionId: Long?) {
        val id = definitionId ?: return
        viewModelScope.launch {
            detailExercise.value = exerciseRepository.getExercise(id)
            detailTrend.value = runCatching { statsRepository.exerciseTrend(id) }
                .getOrDefault(emptyList())
            selectedTrendDay.value = null
            trendDaySets.value = emptyList()
        }
    }

    fun closeExerciseDetail() {
        detailExercise.value = null
        detailTrend.value = emptyList()
        selectedTrendDay.value = null
        trendDaySets.value = emptyList()
    }

    /** 柱状图点某一天：查当天实际完成的各组（0 次的记录不返回） */
    fun onSelectTrendDay(epochDay: Long) {
        val id = detailExercise.value?.id ?: return
        selectedTrendDay.value = epochDay
        viewModelScope.launch {
            trendDaySets.value = runCatching {
                statsRepository.exerciseSetsOnDay(id, epochDay)
            }.getOrDefault(emptyList())
        }
    }

    /** 训练中改名：仓库会同步计划/历史的名称快照，历史成绩本身不动 */
    fun onRenameExercise(newName: String) {
        val current = detailExercise.value ?: return
        viewModelScope.launch {
            val outcome = exerciseRepository.updateExercise(current.copy(name = newName))
            if (outcome is Outcome.Success) {
                detailExercise.value = current.copy(name = newName)
            }
        }
    }

    /**
     * 打开动作选择器之前先记住"为什么打开"：
     * 选择器只回传一个动作 id，是"加进去"还是"换掉某个动作"由调用方决定。
     */
    private var pendingPick: PendingPick? = null

    private sealed interface PendingPick {
        data object Adhoc : PendingPick
        data class Replace(val workoutExerciseId: Long) : PendingPick
    }

    init {
        // 进入训练页、以及在设置里拨动「休息结束提示音 / 自动开始计时」等开关时，
        // 按 DB 里上一组写下的绝对结束时刻把闹钟重排回来。
        // 旧版开关只写 DataStore、不重排闹钟，闹钟一旦被系统清掉就得等下一组才有，
        // 这正是「关掉再打开响铃后虽然会响但不及时」的成因。
        viewModelScope.launch {
            settings.settings
                .map { s ->
                    listOf(
                        s.restSoundEnabled,
                        s.restVibrationEnabled,
                        s.restTtsEnabled,
                        s.autoStartRestTimer,
                        s.restSoundDurationSeconds,
                        s.restSoundLoopEnabled,
                    )
                }
                .distinctUntilChanged()
                // 通知冷启动进训练页时这条流会同步跑到 collect：数据库/闹钟权限
                // 的任何异常都必须在这里吞掉。未捕获的协程异常会直接杀进程，
                // 表现就是"点状态栏通知一闪就退"。Application 里同样的调用已有 runCatching。
                .collect { runCatching { alarmRecovery.rescheduleFromDb() } }
        }

        // 语音教练的光标观察器刻意放在下面第二个 init 块里：它要读 uiState，
        // 而 Kotlin 的属性初始化器与 init 块按源码顺序执行。放在这里时，
        // `viewModelScope` 用 Dispatchers.Main.immediate，ViewModel 在主线程构造
        // 会让协程体立刻同步跑到第一个挂起点 —— 那时 uiState 字段还是 null，
        // 直接 NPE 闪退（进训练页 100% 崩）。详见下方注释。
        // 动作选择器的结果通过 NavResultBus 投递。
        // 不用 SavedStateHandle：实测它与本 ViewModel 拿到的不是同一实例，
        // 会导致"选了动作但这里收不到"且完全静默（见 NavResultBus 注释）。
        viewModelScope.launch {
            navResultBus.observe(NavResults.PICKED_EXERCISE_ID)
                .filterIsInstance<Long>()
                .collect { definitionId ->
                    when (val action = pendingPick) {
                        is PendingPick.Replace ->
                            sessionManager.replaceExercise(action.workoutExerciseId, definitionId)
                        else -> sessionManager.addAdhocExercise(sessionId, definitionId)
                    }
                    pendingPick = null
                }
        }
        // 训练中现场新建的动作：编辑页保存后回传 id，直接加进本次训练（或替换目标动作）
        viewModelScope.launch {
            navResultBus.observe(NavResults.CREATED_EXERCISE_ID)
                .filterIsInstance<Long>()
                .collect { definitionId ->
                    when (val action = pendingPick) {
                        is PendingPick.Replace ->
                            sessionManager.replaceExercise(action.workoutExerciseId, definitionId)
                        else -> sessionManager.addAdhocExercise(sessionId, definitionId)
                    }
                    pendingPick = null
                }
        }
    }

    val uiState: StateFlow<WorkoutUiState> = combine(
        // 只观察本页 sessionId 的会话：多个未完成训练并存时，
        // 全局"最新一条"的观察方式会让 A 会话的页面渲染出 B 会话的数据
        sessionManager.observeWorkout(sessionId),
        settings.settings,
        transient,
        // 响铃状态是"事件式"的：StateFlow 会把 true/false 都送到 UI，
        // 页面被回收后重建也能立刻知道现在是不是还在响，浮层不会漏显示
        alertController.isAlerting,
    ) { active, userSettings, transientState, isAlerting ->
        WorkoutUiState(
            isLoading = false,
            workout = active,
            settings = userSettings,
            celebration = transientState.celebration,
            errorMessage = transientState.errorMessage,
            userMessage = transientState.userMessage,
            isFinishing = transientState.isFinishing,
            isAlerting = isAlerting,
            // 历史数据里可能有缺字段的旧组；建议值算不出来不该让整页崩掉
            loadSuggestions = active?.let {
                runCatching { suggestLoads(it, userSettings.weightUnit) }.getOrDefault(emptyMap())
            }.orEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkoutUiState())

    /**
     * 语音教练由「光标」事件驱动，而不是在每个 Composable 里各播一次。
     *
     * 必须放在 [uiState] **之后**：Kotlin 按源码顺序执行属性初始化器与 init 块，
     * 而 `viewModelScope` 是 `Dispatchers.Main.immediate`，主线程构造 ViewModel 时
     * launch 的协程体会立刻同步执行到第一个挂起点。若把这段放进上面的 init，
     * 读到的 `uiState` 还是未初始化的 null → `NullPointerException` → 每次进训练页必闪退。
     */
    init {
        // 进训练页就把 TTS 引擎初始化好：休息通常几十秒后才到点，足够引擎 ready。
        // 冷启动后第一句提示才创建引擎会晚 1~3 秒，是「响铃/语音有延迟」的来源之一。
        // TTS 引擎在部分 ROM / 无语音资源设备上会抛异常，不能让它带崩训练页
        runCatching { voiceCoach.warmUp() }

        viewModelScope.launch {
            var lastExerciseIndex = -1
            var lastSetIndex = -1
            uiState
                .map { state ->
                    val w = state.workout ?: return@map null
                    // Room Flow 会因为重量/组状态变化反复发射，只把真正的光标变化传下去；
                    // 剩下的重复由 VoiceCueGate 兜底。
                    Triple(w.sessionId, w.currentExerciseIndex, w.currentSetIndex)
                }
                .filterNotNull()
                .distinctUntilChanged()
                .collect { (sid, exerciseIndex, setIndex) ->
                    val workout = uiState.value.workout ?: return@collect
                    val exercise = workout.exercises.getOrNull(exerciseIndex) ?: return@collect
                    when {
                        exerciseIndex != lastExerciseIndex ->
                            voiceCoach.onExerciseStarted(sid, exercise, setIndex + 1)
                        setIndex != lastSetIndex ->
                            voiceCoach.onSetStarted(sid, exercise, setIndex + 1)
                        else -> Unit
                    }
                    lastExerciseIndex = exerciseIndex
                    lastSetIndex = setIndex
                }
        }
    }

    /** 训练页「停止响铃 / 震动」按钮：与状态栏按钮走同一个入口，状态立刻回落到 false */
    fun onStopAlert() = alertController.stop()

    /**
     * 双进阶（Double Progression）建议：以计划处方的次数区间为基准，用上次成绩判断
     * 该加重、维持还是减重。
     *
     * 只在"有上次成绩"且"能确定基准重量"时给建议 —— 缺任何一项都返回空，
     * 界面不显示建议行。宁可不说，也不要给一个没有依据的数字。
     */
    private fun suggestLoads(
        workout: ActiveWorkout,
        fallbackUnit: WeightUnit,
    ): Map<Long, TrainingAdvisor.LoadSuggestion> = workout.exercises
        .mapNotNull { exercise ->
            val range = RepsRange.parse(exercise.sets.firstOrNull()?.targetReps)
            // 基准重量以上次**实际举起的**最大重量为准：处方目标可能低于用户实际水平
            // （例如处方 5kg、上次实际 6×12 全部达标），按处方算会给出偏低的建议
            val base = exercise.lastSessionSets.mapNotNull { it.weightKg }.maxOrNull()
                ?: exercise.sets.firstNotNullOfOrNull { it.targetWeightKg ?: it.weightKg }
            if (range.isEmpty || base == null || exercise.lastSessionSets.isEmpty()) {
                return@mapNotNull null
            }
            exercise.id to TrainingAdvisor.suggestNextLoad(
                lastSessionSets = exercise.lastSessionSets,
                repRange = range,
                currentWeightKg = base,
                // 步进按该动作自己的单位取（kg 2.5 / lb 5），不然磅制器械会建议出 2.5 磅
                weightUnit = exercise.weightUnit ?: fallbackUnit,
            )
        }
        .toMap()

    /** 切换本次训练里某个动作的重量单位；null = 回到跟随全局设置 */
    fun onSetExerciseWeightUnit(exerciseId: Long, unit: WeightUnit?) {
        viewModelScope.launch { sessionManager.setExerciseWeightUnit(exerciseId, unit) }
    }

    /**
     * 完成一组。
     *
     * UI 采用**乐观更新**的思路：这里先不做本地状态镜像，而是依赖 Room 的 Flow 回流
     * （写入通常 < 20ms，用户感知不到）。真正需要注意的是失败路径：
     * 落库失败时按钮不清空输入，用户可以再点一次，而不是丢掉刚填的数据。
     */
    fun onCompleteSet(
        exercise: ActiveExercise,
        set: ActiveSet,
        weightInput: String,
        repsInput: String,
        durationInput: String,
        distanceInput: String,
        leftInput: String,
        rightInput: String,
        rpeInput: String,
    ) {
        // 输入值的单位必须与卡片上显示的单位一致：动作被临时切成磅时，
        // 填 110 要按 110 lb 存，而不是 110 kg
        val unit = exercise.weightUnit ?: uiState.value.settings.weightUnit
        val type = exercise.exercise.type
        // 有氧按"常用方案"录入：分钟 / 公里 —— 这里换算回内部真值（秒 / 米）
        val isCardio = exercise.exercise.primaryMuscle == MuscleGroup.CARDIO
        // 纯次数动作没有重量输入框；即便状态里残留了切换类型前的旧值也不能落库，
        // 否则「卷腹 30 次」会被写成「30kg × 30 次」。
        val weight = weightInput.toDoubleOrNull()?.takeIf { type.usesWeight }

        viewModelScope.launch {
            when (val outcome = sessionManager.logSet(
                LogSetInput(
                    workoutExerciseId = exercise.id,
                    setIndex = set.setIndex,
                    setType = set.setType,
                    weightInput = weight,
                    unit = unit,
                    // 次数同理按类型收口：距离 / 计时类动作的输入框不显示次数，
                    // 但状态里可能残留处方预填值（如有氧默认目标 1800），照单全收会
                    // 既污染统计，又把卡路里估算带偏（次数 × 单次时长被当成做功时长）。
                    reps = repsInput.toIntOrNull()?.takeIf { type.usesReps },
                    durationSeconds = durationInput.toDoubleOrNull()
                        ?.let { minutes -> if (isCardio) minutes * 60 else minutes }
                        ?.toInt()
                        ?.takeIf { type.usesDuration },
                    distanceMeters = distanceInput.toDoubleOrNull()
                        ?.let { km -> if (isCardio) km * 1000 else km }
                        ?.takeIf { type.usesDistance },
                    leftReps = leftInput.toIntOrNull()?.takeIf { type.usesReps },
                    rightReps = rightInput.toIntOrNull()?.takeIf { type.usesReps },
                    rpe = if (uiState.value.settings.showRpe) rpeInput.toDoubleOrNull() else null,
                )
            )) {
                is Outcome.Success -> {
                    // 完成一组后播报「第 n 组完成，休息 x 秒」；restSeconds 是本次
                    // 实际生效的组间休息（动作级 > 计划级 > 全局），由 logSet 返回。
                    voiceCoach.onSetCompleted(
                        sessionId = sessionId,
                        exercise = exercise,
                        setNumber = set.setIndex + 1,
                        restSeconds = outcome.data.restSeconds,
                    )
                    // 一组里最多命中一个 PR；只庆祝第一个，避免同时弹两条把用户淹没
                    outcome.data.prHits.firstOrNull()?.let { hit ->
                        transient.update {
                            it.copy(
                                celebration = PrCelebration(
                                    exerciseName = hit.exerciseName,
                                    prType = hit.prType,
                                    value = hit.value,
                                    token = System.nanoTime(),
                                    unit = unit,
                                ),
                            )
                        }
                    }
                }
                is Outcome.Failure -> {
                    // 记录一组失败时组仍是 PENDING：不提示的话用户会以为记上了，
                    // 到总结页才发现少了一组
                    Timber.e(outcome.error.toString(), "记录训练组失败")
                    transient.update { it.copy(errorMessage = ERROR_LOG_SET_FAILED) }
                }
            }
        }
    }

    override fun onCleared() {
        voiceCoach.stop()
        super.onCleared()
    }

    fun onConsumeCelebration() {
        transient.update { it.copy(celebration = null) }
    }

    /**
     * 统一执行一次组/动作级写操作。
     *
     * 这些操作（删除末组、复制一组、跳过…）在业务规则拒绝时返回 Failure
     * （例如"至少保留一组"），没有独立的视觉结果 —— 不提示的话用户只会
     * 看到"点了没反应"，并把它当成偶发卡顿多点几次。
     */
    private fun launchLogged(block: suspend () -> Outcome<*>) {
        viewModelScope.launch {
            val outcome = block()
            outcome.errorOrNull()?.let { error ->
                Timber.e("训练操作失败：%s", error)
                transient.update { it.copy(errorMessage = ERROR_ACTION_FAILED) }
            }
        }
    }

    /** 复制一组：以刚才那组的实际数值作为新组目标 */
    fun onDuplicateSet(setId: Long) {
        launchLogged { sessionManager.duplicateSet(setId) }
    }

    /** 打开动作选择器，回来后把选中的动作作为临时动作追加到本次训练 */
    fun onBeginAddAdhoc() {
        pendingPick = PendingPick.Adhoc
    }

    /** 打开动作选择器，回来后替换指定动作（已记录的成绩保留） */
    fun onBeginReplace(workoutExerciseId: Long) {
        pendingPick = PendingPick.Replace(workoutExerciseId)
    }

    fun onSkipSet(set: ActiveSet) {
        launchLogged { sessionManager.skipSet(set.id) }
    }

    fun onSkipExercise(exerciseId: Long) {
        launchLogged { sessionManager.skipExercise(exerciseId) }
    }

    fun onAddSet(exerciseId: Long) {
        launchLogged { sessionManager.addSetToExercise(exerciseId) }
    }

    fun onDeleteLastSet(exerciseId: Long) {
        launchLogged { sessionManager.deleteLastPendingSet(exerciseId) }
    }

    /** 撤销最后一组成绩：填错重量/记错动作时不用整段作废 */
    fun onUndoLastSet(exerciseId: Long) {
        launchLogged { sessionManager.undoLastCompletedSet(exerciseId) }
    }

    /** 调整该动作的组间休息并落库：对后续每组与下次继续训练都生效 */
    fun onSetExerciseRest(exerciseId: Long, seconds: Int) {
        launchLogged { sessionManager.setExerciseRest(exerciseId, seconds) }
    }

    /** 手动开始该动作的组间休息（0 秒休息 / 关了自动计时也能用） */
    fun onStartRest(exerciseId: Long) {
        launchLogged { sessionManager.startManualRest(exerciseId) }
    }

    /**
     * 生成热身组。[workingWeightKg] 为空时用该动作的历史最好成绩/计划目标兜底，
     * 不能像以前那样直接 return —— 练过一组后输入框会被清空，点菜单就"没反应"。
     */
    fun onGenerateWarmup(
        exerciseId: Long,
        workingWeightKg: Double?,
        template: List<Pair<Double, Int>>,
    ) {
        if (workingWeightKg == null || workingWeightKg <= 20.0) {
            transient.update {
                it.copy(userMessage = "请先填写（或选出）大于 20 kg 的正式组重量")
            }
            return
        }
        viewModelScope.launch {
            when (
                val outcome = sessionManager.generateWarmupSetsForExercise(
                    exerciseId,
                    workingWeightKg,
                    template,
                )
            ) {
                is Outcome.Success -> transient.update {
                    it.copy(userMessage = "已生成 ${outcome.data} 组热身组（不计入容量与 PR）")
                }
                is Outcome.Failure -> transient.update {
                    it.copy(userMessage = "生成热身组失败，请检查重量与组数")
                }
            }
        }
    }

    /**
     * 「快速调整」组数 / 目标次数 / 组间休息。
     * persist = false 只改本次；true 额外记一条动作级预设，仍不改计划与动作库。
     */
    fun onQuickEdit(
        exerciseId: Long,
        sets: Int,
        reps: String?,
        restSeconds: Int,
        persist: Boolean,
    ) {
        launchLogged {
            sessionManager.applyQuickEdit(exerciseId, sets, reps, restSeconds, persist)
        }
    }

    /** 清掉之前「记住」的处方：下次开训练恢复计划 / 动作库默认，本次不受影响 */
    fun onClearQuickEditPref(exerciseId: Long) {
        launchLogged { sessionManager.clearQuickEditPref(exerciseId) }
    }

    /** 训练中改动作备注：写到本次训练的动作行，动作库与历史不动 */
    fun onUpdateExerciseNotes(exerciseId: Long, notes: String?) {
        launchLogged {
            sessionManager.updateExerciseNotes(exerciseId, notes?.trim()?.takeIf { it.isNotEmpty() })
        }
    }

    /** 训练中换 / 清动作演示资源 */
    fun onSetExerciseMedia(exerciseId: Long, media: MediaRef?) {
        launchLogged { sessionManager.setExerciseMedia(exerciseId, media) }
    }

    /** 删除整个动作（含已记录的组）；用于"动作加错了/记录到错误动作上" */
    fun onDeleteExercise(exerciseId: Long) {
        launchLogged { sessionManager.deleteExercise(exerciseId) }
    }

    fun onMoveExercise(exerciseId: Long, delta: Int) {
        launchLogged { sessionManager.moveExercise(exerciseId, delta) }
    }

    /** 设置本次训练使用的体重：自重动作的有效负荷与消耗即时按新体重计算 */
    fun onSetBodyWeight(weightKg: Double) {
        launchLogged { sessionManager.setSessionBodyWeight(sessionId, weightKg) }
    }

    fun onPauseToggle() {
        launchLogged {
            val workout = uiState.value.workout ?: return@launchLogged Outcome.Success(Unit)
            if (workout.isPaused) sessionManager.resume(sessionId) else sessionManager.pause(sessionId)
        }
    }

    /**
     * 结束训练。
     *
     * **只有写入成功才允许离开。** 这里以前是：
     * ```
     * sessionManager.finish(...)   // Outcome 被丢弃
     * onFinished(sessionId)        // 无条件跳转
     * ```
     * 一旦 `finish` 失败（会话没被置为 COMPLETED、汇总与 PR 都没提交），用户已经被带到总结页，
     * 而训练页又被 `popUpTo(..., inclusive = true)` 从返回栈里移除了 ——
     * 于是留下一个**永远无法收尾的活动会话**：统计不计、PR 不判、也没有重试入口。
     * 结束训练是整个训练流程的最后一次写入，失败必须留在原地并说清楚。
     */
    fun onFinish(onFinished: (Long) -> Unit) {
        if (transient.value.isFinishing) return
        viewModelScope.launch {
            transient.update { it.copy(isFinishing = true) }
            val outcome = sessionManager.finish(sessionId, SummaryInput(completedFully = true))
            if (outcome.isSuccess) {
                onFinished(sessionId)
            } else {
                transient.update {
                    it.copy(isFinishing = false, errorMessage = ERROR_FINISH_FAILED)
                }
            }
        }
    }

    fun onConsumeError() {
        transient.update { it.copy(errorMessage = null) }
    }

    fun onConsumeUserMessage() {
        transient.update { it.copy(userMessage = null) }
    }

    /** 不保存进度：彻底丢弃本次会话后离开。失败留在原地（与 onFinish 同一条原则） */
    fun onDiscard(onDone: () -> Unit) {
        if (transient.value.isFinishing) return
        viewModelScope.launch {
            transient.update { it.copy(isFinishing = true) }
            val outcome = sessionManager.discard(sessionId)
            if (outcome.isSuccess) {
                onDone()
            } else {
                transient.update {
                    it.copy(isFinishing = false, errorMessage = ERROR_DISCARD_FAILED)
                }
            }
        }
    }

    fun onExtendRest(seconds: Int) {
        viewModelScope.launch { sessionManager.extendRest(sessionId, seconds) }
    }

    fun onToggleRestPause() {
        viewModelScope.launch { sessionManager.toggleRestPause(sessionId) }
    }

    fun onSkipRest() {
        viewModelScope.launch { sessionManager.skipRest(sessionId) }
    }

    private companion object {
        const val ERROR_FINISH_FAILED = "结束训练失败，本次训练还没有保存。请重试"
        const val ERROR_DISCARD_FAILED = "丢弃失败，请重试"
        const val ERROR_LOG_SET_FAILED = "这一组没能记录，请重试"
        const val ERROR_ACTION_FAILED = "操作失败，请重试"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutScreen(
    onFinished: (Long) -> Unit,
    onNavigateBack: () -> Unit,
    /** 打开动作选择器；选中结果通过 NavResults 回传到本页的 ViewModel */
    onOpenExercisePicker: () -> Unit,
    /** 打开全屏演示播放（组间休息时看动作要领） */
    onPlayMedia: (MediaRef) -> Unit = {},
    viewModel: WorkoutViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var elapsedSeconds by remember { mutableStateOf(0) }
    var restRemainingMs by remember { mutableStateOf(0L) }
    var showExitDialog by remember { mutableStateOf(false) }
    var showBodyWeightDialog by remember { mutableStateOf(false) }
    /** 顶栏「+ 有氧」的下拉菜单是否展开 */
    var cardioMenuOpen by remember { mutableStateOf(false) }
    // 有氧清单来自动作库（内置 9 条 + 用户自建），不是写死的枚举
    val cardioExercises by viewModel.cardioExercisesState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    // 完成一个动作的祝贺文案（在组合里取好，LaunchedEffect 里不能用 stringResource）
    val completedToast = stringResource(R.string.workout_exercise_done)

    // 写入失败必须让用户看到，否则"结束了但没存上"这件事根本无从察觉
    LaunchedEffect(state.errorMessage) {
        val message = state.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.onConsumeError()
    }
    LaunchedEffect(state.userMessage) {
        val message = state.userMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.onConsumeUserMessage()
    }

    // 精确闹钟权限：Android 13+ 默认不授予，没开时息屏/进程被杀后的兜底闹钟会不准。
    // 到点提醒的主路径已经是前台服务（进程活着就必响），所以这里只提示一次、
    // 给一个跳转入口，不阻塞训练。
    val context = LocalContext.current
    val exactAlarmHint = stringResource(R.string.workout_exact_alarm_hint)
    val exactAlarmAction = stringResource(R.string.workout_exact_alarm_action)
    LaunchedEffect(Unit) {
        if (!ExactAlarm.canScheduleExact(context)) {
            val result = snackbarHostState.showSnackbar(
                message = exactAlarmHint,
                actionLabel = exactAlarmAction,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                ExactAlarm.request(context)
            }
        }
    }

    // 已用时间与倒计时每秒刷新。倒计时的"真理"仍在数据库里，
    // 这里只是它的一个视图 —— 即使本协程被杀，重新进入也立即正确。
    LaunchedEffect(state.workout?.isPaused) {
        // 先取一次再 delay：原来首帧 restRemainingMs 固定是 0，
        // 进度条会先闪一下空条再跳到满格，看起来就是"乱跳"
        while (true) {
            val workout = state.workout
            elapsedSeconds = workout?.let { estimateElapsed(it) } ?: 0
            restRemainingMs = when (val rest = workout?.rest) {
                is RestState.Running -> rest.remainingMs(System.currentTimeMillis())
                else -> 0L
            }
            delay(1_000)
        }
    }

    val workout = state.workout
    // 屏幕常亮：跟随设置开关（此前开关存在但不生效）。离开页面自动恢复系统行为
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(state.settings.keepScreenOnDuringWorkout) {
        view.keepScreenOn = state.settings.keepScreenOnDuringWorkout
        onDispose { view.keepScreenOn = false }
    }
    // 系统返回键与 X 按钮同一语义：先确认，不直接丢进度
    BackHandler { showExitDialog = true }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            FitnessTopAppBar(
                title = {
                    Text(
                        workout?.planName ?: stringResource(R.string.workout_free_training),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    // 直接退出会让用户误触就丢进度：先询问"保存并退出 / 不保存"
                    IconButton(onClick = { showExitDialog = true }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(DesignSystemR.string.common_close))
                    }
                },
                actions = {
                    // 「+ 有氧」：从动作库选一种，按普通动作路径加进本次训练。
                    // 有氧不再单开采集页；加进来之后就是普通的「完成一组」——
                    // 按动作类型填时长 / 距离 / 次数。放在顶栏：临时加练时不用翻列表。
                    Box {
                        TextButton(
                            onClick = { cardioMenuOpen = true },
                            enabled = !state.isFinishing,
                        ) {
                            Text(stringResource(R.string.workout_add_cardio))
                        }
                        DropdownMenu(
                            expanded = cardioMenuOpen,
                            onDismissRequest = { cardioMenuOpen = false },
                        ) {
                            cardioExercises.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.name) },
                                    onClick = {
                                        cardioMenuOpen = false
                                        viewModel.onAddCardioExercise(option.id)
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = viewModel::onPauseToggle) {
                        Icon(
                            if (workout?.isPaused == true) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = stringResource(
                                if (workout?.isPaused == true) {
                                    DesignSystemR.string.common_confirm
                                } else {
                                    DesignSystemR.string.common_cancel
                                },
                            ),
                        )
                    }
                    TextButton(
                        onClick = { viewModel.onFinish(onFinished) },
                        enabled = !state.isFinishing,
                    ) {
                        Text(stringResource(DesignSystemR.string.common_done))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (state.isLoading) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        if (workout == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }

        // 折叠状态：默认只展开"当前该练的动作"，用户手动点过的记在这里。
        // 刻意不把当前动作重排到最前 —— 那会打乱处方顺序、也让动作详情与历史对不上。
        val expandedIds = remember { mutableStateMapOf<Long, Boolean>() }
        val currentExerciseId = workout.exercises.getOrNull(workout.currentExerciseIndex)?.id
        // 专注模式：只显示当前动作。做完最后一组时光标自动前进到下一个动作，
        // 列表里"消失一个、出现下一个"，等于自然实现了"完成本动作后进入下一个"。
        var focusedExerciseId by remember { mutableStateOf<Long?>(null) }
        // 被删掉/替换掉的动作不能让页面卡在空白专注态，找不到就退回列表
        val focusedExercise = focusedExerciseId
            ?.let { id -> workout.exercises.firstOrNull { it.id == id } }
        val visibleExercises = focusedExercise?.let { listOf(it) } ?: workout.exercises
        val rows = sectionedRows(visibleExercises)
        val listState = rememberLazyListState()

        // 进入训练后自动滚到当前动作：等效于"置顶"，但不改变顺序，滚回去也还在原位。
        // 当前动作切换 = 上一个动作完成：收起旧卡、祝贺一句，再把下一个弹到眼前。
        var lastCurrentId by remember { mutableStateOf<Long?>(null) }
        // 单调递增的"跳转令牌"：用 currentExerciseId 当动画 key 会漏掉同动作内的推进，
        // 撤销后再推进也可能拿到同一个 id。令牌每次都变，滚动与果冻动画不会漏触发。
        var jumpToken by remember { mutableIntStateOf(0) }

        LaunchedEffect(currentExerciseId) {
            val previous = lastCurrentId
            lastCurrentId = currentExerciseId
            if (previous != null && previous != currentExerciseId) {
                expandedIds[previous] = false
                // 用户可能早先手动折叠过新动作，派生的 `?: isCurrent` 会被那条显式
                // false 永久盖住 —— 表现就是"跳过去了却没展开"。这里显式置 true。
                currentExerciseId?.let { expandedIds[it] = true }
                // 专注模式下跟随光标：完成本动作后自动切到下一个动作
                if (focusedExerciseId != null) focusedExerciseId = currentExerciseId
                // showSnackbar 会挂起直到提示条自动消失（约 4 秒）——直接 await 会把
                // 跳转一起拖住，用户看到的就是"完成动作后不自动跳到下一个"。
                launch { snackbarHostState.showSnackbar(completedToast) }
                jumpToken++
            }
        }

        // 滚动必须拆成独立 effect：上面那个 effect 里写 focusedExerciseId 之后，
        // 它闭包捕获的仍是被切换前的 rows（专注模式只有刚完成的旧动作一行），
        // indexOfFirst 必然返回 -1，于是"完全不滚、只是下一个动作展开了"。
        // 把 focusedExerciseId / rows.size / jumpToken 都作为 key，就能拿到最新 rows。
        LaunchedEffect(jumpToken, focusedExerciseId, rows.size) {
            val index = rows.indexOfFirst {
                it is WorkoutRow.Exercise && it.exercise.id == currentExerciseId
            }
            // rows 是 items() 的子列表，前面还有 header / focus-banner 两个固定 item，
            // 必须换算成 LazyColumn 的全局下标，否则永远滚到前一个 item。
            val target = workoutScrollTarget(index, focusedExercise != null)
            if (target >= 0) listState.animateScrollToItem(target)
        }

        // 训练页强调色 = 橙（与计划页一致：训练是计划的执行态）
        val pageAccent = FitnessTheme.layout.accents.firstOrNull() ?: MaterialTheme.colorScheme.primary
        CompositionLocalProvider(LocalFitnessAccent provides pageAccent) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // 左右留白写全：动作卡是独立卡片，贴边会显得像列表分隔线
                contentPadding = PaddingValues(
                    start = FitnessTheme.spacing.m,
                    end = FitnessTheme.spacing.m,
                    top = FitnessTheme.spacing.m,
                    bottom = FitnessTheme.spacing.l,
                ),
                verticalArrangement = Arrangement.spacedBy(FitnessTheme.layout.cardGap),
            ) {
                item(key = "header") {
                    WorkoutHeader(
                        elapsedSeconds = elapsedSeconds,
                        workout = workout,
                        isPaused = workout.isPaused,
                        calorieMode = state.settings.calorieEstimationMode,
                    )
                }

                if (focusedExercise != null) {
                    item(key = "focus-banner") {
                        SoftCard(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 1f)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.workout_focus_banner),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { focusedExerciseId = null }) {
                                    Text(stringResource(R.string.workout_focus_exit))
                                }
                            }
                        }
                    }
                }

                if (workout.exercises.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(FitnessTheme.spacing.xl),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                stringResource(R.string.workout_no_exercises),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(FitnessTheme.spacing.s))
                            Text(
                                stringResource(R.string.workout_no_exercises_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(FitnessTheme.spacing.m))
                            OutlinedButton(
                                onClick = {
                                    viewModel.onBeginAddAdhoc()
                                    onOpenExercisePicker()
                                },
                            ) {
                                Text(stringResource(R.string.workout_add_exercise))
                            }
                        }
                    }
                }

                // 按部位分区：一个计划同时练肩+背时，动作列表被分成"肩部 / 背部"两块，
                // 用户能清楚看到"这部分练完了，接下来换部位"。只有一个部位时不插标题，避免噪音。
                items(rows, key = { it.key }) { row ->
                    val isJumpTarget = row is WorkoutRow.Exercise && row.exercise.id == currentExerciseId
                    // 果冻弹跳：切到新的当前动作时先缩一下，再由欠阻尼弹簧带回 100%（会过冲回弹）
                    val jellyScale = remember { Animatable(1f) }
                    LaunchedEffect(jumpToken) {
                        if (jumpToken == 0 || !isJumpTarget) return@LaunchedEffect
                        jellyScale.snapTo(JELLY_START_SCALE)
                        jellyScale.animateTo(1f, JellyFloatSpec)
                    }
                    Box(
                        modifier = Modifier
                            // 列表项位移用弹性弹簧：旧卡收起、新卡上移时会"弹"一下而不是硬跳
                            .animateItem(
                                fadeInSpec = null,
                                placementSpec = JellyPlacementSpec,
                                fadeOutSpec = null,
                            )
                            .graphicsLayer {
                                // 在绘制阶段读 value，避免每帧重组整张卡
                                scaleX = jellyScale.value
                                scaleY = jellyScale.value
                            },
                    ) {
                        when (row) {
                            is WorkoutRow.Section -> RoleSectionHeader(
                                role = row.role,
                                exerciseCount = row.exerciseCount,
                                totalSets = row.totalSets,
                            )
                            is WorkoutRow.Exercise -> {
                                val exercise = row.exercise
                                val isCurrent = exercise.id == currentExerciseId
                                val isExpanded = expandedIds[exercise.id] ?: isCurrent
                                ExerciseWorkoutCard(
                                    exercise = exercise,
                                    settings = state.settings,
                                    suggestion = state.loadSuggestions[exercise.id],
                                    isCurrent = isCurrent,
                                    expanded = isExpanded,
                                    onToggleExpand = { expandedIds[exercise.id] = !isExpanded },
                                    onPlayMedia = onPlayMedia,
                                    onCompleteSet = { set, w, r, d, dist, l, rr, rpe ->
                                        viewModel.onCompleteSet(exercise, set, w, r, d, dist, l, rr, rpe)
                                    },
                                    onSkipSet = viewModel::onSkipSet,
                                    onDuplicateSet = { viewModel.onDuplicateSet(it.id) },
                                    onSkipExercise = { viewModel.onSkipExercise(exercise.id) },
                                    onAddSet = { viewModel.onAddSet(exercise.id) },
                                    onDeleteLastSet = { viewModel.onDeleteLastSet(exercise.id) },
                                    onReplaceExercise = {
                                        viewModel.onBeginReplace(exercise.id)
                                        onOpenExercisePicker()
                                    },
                                    onOpenDetail = {
                                        viewModel.openExerciseDetail(exercise.exercise.definitionId)
                                    },
                                    onSetBodyWeight = { showBodyWeightDialog = true },
                                    bodyWeightKg = workout.bodyWeightKg,
                                    onSetRest = { seconds -> viewModel.onSetExerciseRest(exercise.id, seconds) },
                                    onStartRest = { viewModel.onStartRest(exercise.id) },
                                    onGenerateWarmup = { kg, template ->
                                        viewModel.onGenerateWarmup(exercise.id, kg, template)
                                    },
                                onSetWeightUnit = { unit ->
                                    viewModel.onSetExerciseWeightUnit(exercise.id, unit)
                                },
                                    onDeleteExercise = { viewModel.onDeleteExercise(exercise.id) },
                                    onMoveUp = { viewModel.onMoveExercise(exercise.id, -1) },
                                    onMoveDown = { viewModel.onMoveExercise(exercise.id, 1) },
                                    onUndoLastSet = { viewModel.onUndoLastSet(exercise.id) },
                                    onFocus = { focusedExerciseId = exercise.id },
                                    onQuickEdit = { sets, reps, rest, persist ->
                                        viewModel.onQuickEdit(exercise.id, sets, reps, rest, persist)
                                    },
                                    onClearQuickEditPref = {
                                        viewModel.onClearQuickEditPref(exercise.id)
                                    },
                                    onEditNotes = { viewModel.onUpdateExerciseNotes(exercise.id, it) },
                                    onSetMedia = { viewModel.onSetExerciseMedia(exercise.id, it) },
                                )
                            }
                        }
                    }
                }

                // 专注模式下不显示"添加动作"：专注的意义就是只处理眼前这一个
                if (focusedExercise == null) {
                    item(key = "addExercise") {
                        OutlinedButton(
                            onClick = {
                                viewModel.onBeginAddAdhoc()
                                onOpenExercisePicker()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.workout_add_exercise))
                        }
                    }
                }

                item(key = "bottom") { Spacer(Modifier.height(120.dp)) }
            }

            // 休息计时悬浮胶囊：只在计时进行中显示。
            // 响铃期间让位给「停止响铃」按钮，两个底部浮层不能叠在一起。
            val rest = workout.rest
            val isAlerting = state.isAlerting
            if (rest is RestState.Running && !isAlerting) {
                RestTimerPill(
                    remainingMs = restRemainingMs,
                    plannedSeconds = rest.plannedSeconds,
                    isPaused = rest.isPaused,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = FitnessTheme.spacing.l),
                    onExtend = { viewModel.onExtendRest(30) },
                    onTogglePause = viewModel::onToggleRestPause,
                    onSkip = viewModel::onSkipRest,
                )
            }

            // 结束响铃 / 震动的页内入口。
            // 显示与否完全由 Application 级单例的 isAlerting 决定：
            // 状态栏按钮、前台服务超时、新一轮休息、页面重建都拿到同一个值；
            // AnimatedVisibility 负责打断中途的显示/隐藏动画，连点两轮也不会残留浮层。
            AnimatedVisibility(
                visible = isAlerting,
                // 只用缩放做进出场，**不能带 fadeIn/fadeOut**：
                // alpha < 1 时硬件层的阴影会退化成圆角外的矩形色块（Android 已知行为），
                // 点"停止响铃"的退场瞬间会看见一块方形阴影从胶囊后面露出来。
                enter = scaleIn(JellyFloatSpec, initialScale = 0.86f),
                exit = scaleOut(tween(140), targetScale = 0.9f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = FitnessTheme.spacing.l),
            ) {
                StopAlertButton(onClick = viewModel::onStopAlert)
            }

            // 破纪录庆祝浮层：顶部浮出，不打断节奏
            PrCelebrationOverlay(
                celebration = state.celebration,
                onFinished = viewModel::onConsumeCelebration,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = FitnessTheme.spacing.m),
            )
        }
        }
    }

    if (showExitDialog) {
        WorkoutExitDialog(
            onCancel = { showExitDialog = false },
            onSaveAndExit = {
                showExitDialog = false
                // 进度已实时落库，保留进行中的会话，首页会有"继续训练"卡
                onNavigateBack()
            },
            onDiscard = {
                showExitDialog = false
                viewModel.onDiscard { onNavigateBack() }
            },
        )
    }

    if (showBodyWeightDialog) {
        WorkoutBodyWeightDialog(
            initialKg = workout?.bodyWeightKg,
            unit = state.settings.weightUnit,
            onConfirm = { kg ->
                showBodyWeightDialog = false
                viewModel.onSetBodyWeight(kg)
            },
            onDismiss = { showBodyWeightDialog = false },
        )
    }

    // 动作详情弹层：点动作名称打开，训练间隙查要领不用离开训练页
    val detailExercise by viewModel.detailExerciseState.collectAsStateWithLifecycle()
    val detailTrend by viewModel.detailTrendState.collectAsStateWithLifecycle()
    val selectedTrendDay by viewModel.selectedTrendDayState.collectAsStateWithLifecycle()
    val trendDaySets by viewModel.trendDaySetsState.collectAsStateWithLifecycle()
    ExerciseDetailSheet(
        exercise = detailExercise,
        onDismiss = viewModel::closeExerciseDetail,
        onPlayMedia = onPlayMedia,
        trend = detailTrend,
        onRename = viewModel::onRenameExercise,
        onSelectDay = viewModel::onSelectTrendDay,
        selectedDay = selectedTrendDay,
        daySets = trendDaySets,
        weightUnit = state.settings.weightUnit,
    )
}

/**
 * 退出训练确认：X 不能直接退，否则误触就丢进度。
 * 三个常用选项：取消 / 保存并退出 / 不保存（丢弃本次会话）。
 */
@Composable
private fun WorkoutExitDialog(
    onCancel: () -> Unit,
    onSaveAndExit: () -> Unit,
    onDiscard: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.workout_exit_title)) },
        text = { Text(stringResource(R.string.workout_exit_message)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onSaveAndExit) {
                    Text(stringResource(R.string.workout_exit_save))
                }
                TextButton(onClick = onDiscard) {
                    Text(
                        stringResource(R.string.workout_exit_discard),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.workout_exit_cancel))
            }
        },
    )
}

/**
 * 本次训练体重：自重动作（引体、双杠臂屈伸等）的有效负荷 = 体重 × 标定系数 + 附加负重。
 * 这里录入的体重只作用于当前会话，不改动身体页的长期记录。
 */
@Composable
private fun WorkoutBodyWeightDialog(
    initialKg: Double?,
    unit: WeightUnit,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember {
        mutableStateOf(initialKg?.let { formatWeightNumberFromKg(it, unit) } ?: "")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workout_set_bodyweight_title)) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { raw -> text = raw.filter { it.isDigit() || it == '.' }.take(6) },
                label = {
                    Text(stringResource(R.string.workout_set_bodyweight_label, weightUnitSymbol(unit)))
                },
                singleLine = true,
                textStyle = numericTextStyle(NumericSize.Small),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    text.toDoubleOrNull()?.let { onConfirm(UnitConversion.toKg(it, unit)) }
                },
                enabled = text.toDoubleOrNull() != null,
            ) {
                Text(stringResource(DesignSystemR.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignSystemR.string.common_cancel))
            }
        },
    )
}

/**
 * 破纪录庆祝浮层。
 *
 * 设计取舍：
 *  - **不阻塞操作**：只做视觉与触感反馈，不抢焦点、不拦截点击。
 *    训练中最好的庆祝是不打断节奏 —— 用户可以立刻继续记录下一组。
 *  - **自动消失**：到时间后消费事件（状态在 ViewModel，Composable 被回收也不会留下脏状态）。
 *  - 触感用 [HapticFeedbackType.LongPress]：最轻量的"注意一下"，
 *    不依赖 VIBRATE 权限，也尊重用户的系统触感设置。
 */
@Composable
private fun PrCelebrationOverlay(
    celebration: PrCelebration?,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    // 渲染的是"最后一次收到的庆祝"：否则事件被消费后，退场动画会渲染一个空浮层
    var displayed by remember { mutableStateOf<PrCelebration?>(null) }

    LaunchedEffect(celebration?.token) {
        val hit = celebration ?: return@LaunchedEffect
        displayed = hit
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        delay(PR_CELEBRATION_MS)
        onFinished()
    }

    AnimatedVisibility(
        visible = celebration != null,
        enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.85f),
        exit = fadeOut(tween(260)) + scaleOut(tween(260), targetScale = 0.95f),
        modifier = modifier,
    ) {
        val hit = displayed ?: return@AnimatedVisibility
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = FitnessTheme.spacing.l,
                    vertical = FitnessTheme.spacing.m,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrBadge()
                Spacer(Modifier.width(FitnessTheme.spacing.m))
                Column {
                    Text(
                        stringResource(R.string.workout_pr_celebration_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        stringResource(
                            R.string.workout_pr_celebration_detail,
                            hit.exerciseName,
                            when (hit.prType) {
                                PrType.MAX_REPS ->
                                    stringResource(R.string.summary_pr_value_reps, hit.value.toInt())
                                // PR 的 value 是内部 kg；动作被切成磅时要显示 110.23 lb
                                else -> UnitConversion.formatWeightFromKg(hit.value, hit.unit)
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private const val PR_CELEBRATION_MS = 2_600L

// ---------------------------------------------------------------------------
// 切换动作时的"果冻"跳转
// ---------------------------------------------------------------------------

/** 欠阻尼弹簧：缩放 / 位移 / 高度变化都会过冲再回弹，就是用户说的果冻手感 */
private val JellyFloatSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)
private val JellyPlacementSpec = spring<IntOffset>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)
private val JellySizeSpec = spring<IntSize>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/** 新动作先缩到 90%，再由弹簧带回 100%（中途过冲） */
private const val JELLY_START_SCALE = 0.90f

/**
 * 把 `items(rows)` 的子列表下标换算成 LazyColumn 的全局 item 下标。
 *
 * rows 之前还固定插了两个 item：`header`（始终有）与 `focus-banner`（专注模式才有）。
 * 之前直接把 rows 下标喂给 `animateScrollToItem`，永远少 1~2 个位置，
 * 滚到的是上一个动作或分区标题 —— 看起来就是"没跳转、只是下一个动作展开了"。
 *
 * @return -1 表示当前动作不在列表里（例如专注模式刚切换、旧 rows 还没更新）
 */
internal fun workoutScrollTarget(exerciseRowIndex: Int, isFocused: Boolean): Int =
    if (exerciseRowIndex < 0) -1 else (if (isFocused) 2 else 1) + exerciseRowIndex

/** 秒 → 分钟文案：整分显示整数，否则保留 1 位小数（90s → 1.5 分） */
internal fun formatMinutes(seconds: Int): String {
    val minutes = seconds / 60.0
    return if (minutes == minutes.toInt().toDouble()) minutes.toInt().toString() else "%.1f".format(minutes)
}

/** 米 → 公里文案：整公里显示整数，否则保留 2 位小数（5280m → 5.28km） */
internal fun formatKm(meters: Double): String {
    val km = meters / 1000.0
    return if (km == km.toInt().toDouble()) km.toInt().toString() else "%.2f".format(km)
}

/**
 * 已用时间与数据库同源：累计段时长 + 当前段（暂停中当前段为 null → 数字冻结）。
 *
 * 不能用 now - startedAt 再减暂停占位 —— 暂停占位只在恢复时才补记真实暂停时长，
 * 暂停期间 base 每秒照涨、数字就会跟着走，正是"暂停了但计时没停"的来源。
 */
private fun estimateElapsed(workout: ActiveWorkout): Int {
    val now = System.currentTimeMillis()
    val segment = workout.activeSegmentStartedAt
        ?.let { ((now - it) / 1000).toInt().coerceAtLeast(0) }
        ?: 0
    return (workout.totalDurationSeconds + segment).coerceAtLeast(0)
}

/**
 * 实时消耗显示（分组计算方案 A）：
 * 已完成组的消耗累加值 + 当前进行中组的 MET 跳字。
 * 跳字只用 MET × 体重 × 时长，不涉及总容量——当前组的"进行中"时长
 * 不该被整场公式的 TV 项放大（此前 3 组 50×10 显示上千 kcal 就是这个原因）。
 */
private fun displayCalories(
    workout: ActiveWorkout,
    elapsedSeconds: Int,
    mode: CalorieEstimationMode,
): Double? {
    val accrued = workout.estimatedCalories ?: 0.0
    // 当前动作是有氧时用动作自己的 MET 跳字（快照携带标定，无标定走引擎默认）；
    // 整场到现在还没有任何估算值（纯有氧还没完成第一组）就返回 null，界面显示「—」而不是 0 kcal。
    val current = workout.exercises.getOrNull(workout.currentExerciseIndex)
    // 整场口径：数字就是"总时长 × MET"，与结束时的计算结果同口径
    if (mode == CalorieEstimationMode.SESSION) {
        return AdvancedCalorieEstimator.estimateSessionTicking(
            weightKg = workout.bodyWeightKg,
            elapsedSeconds = elapsedSeconds,
        )
    }
    // 组间休息不跳字：休息时没有做功，跳字只会让数字在休息期间虚涨
    val tickSeconds = if (workout.rest is RestState.Running) {
        0
    } else {
        workout.caloriesAccruedAtSeconds
            ?.let { (elapsedSeconds - it).coerceIn(0, 600) }
            ?: 0
    }
    return accrued + AdvancedCalorieEstimator.estimateTicking(
        // 有氧动作带自己的 MET 标定；无标定时引擎用默认强度兜底
        metValue = current?.exercise?.metValue,
        weightKg = workout.bodyWeightKg,
        elapsedSeconds = tickSeconds,
    )
}

@Composable
private fun WorkoutHeader(
    elapsedSeconds: Int,
    workout: ActiveWorkout,
    isPaused: Boolean,
    calorieMode: CalorieEstimationMode,
) {
    // 同动作卡：概览区必须不透明，否则半透明底 + 壁纸会让数字对比度崩掉
    SoftCard(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 1f)) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MetricColumn(
                    label = stringResource(R.string.workout_elapsed),
                    value = formatDuration(elapsedSeconds),
                )
                MetricColumn(
                    label = stringResource(R.string.workout_volume),
                    value = formatVolume(workout.totalVolumeKg),
                )
                MetricColumn(
                    label = stringResource(R.string.workout_calories),
                    value = displayCalories(workout, elapsedSeconds, calorieMode)
                        ?.let { stringResource(R.string.workout_calories_value, it.toInt()) }
                        ?: stringResource(R.string.workout_calories_not_estimated),
                )
                MetricColumn(
                    label = stringResource(R.string.workout_title),
                    value = stringResource(
                        R.string.workout_progress,
                        workout.totalCompletedSets,
                        workout.totalPlannedSets,
                    ),
                )
            }
            Spacer(Modifier.height(FitnessTheme.spacing.s))
            LinearProgressIndicator(
                progress = {
                    // 跳过组不计入分母：否则"53 / 55 组"会永远停在 96%
                    if (workout.totalPlannedSets == 0) 0f
                    else workout.totalCompletedSets.toFloat() / workout.totalPlannedSets
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (isPaused) {
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Text(
                    stringResource(R.string.workout_paused_banner),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun MetricColumn(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = numericTextStyle(NumericSize.Medium))
    }
}

@Composable
private fun ExerciseWorkoutCard(
    exercise: ActiveExercise,
    settings: UserSettings,
    suggestion: TrainingAdvisor.LoadSuggestion?,
    /** 是否是"当前该练的那个动作"：默认展开它，其余动作折叠成一行 */
    isCurrent: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCompleteSet: (ActiveSet, String, String, String, String, String, String, String) -> Unit,
    onSkipSet: (ActiveSet) -> Unit,
    onDuplicateSet: (ActiveSet) -> Unit,
    onSkipExercise: () -> Unit,
    onAddSet: () -> Unit,
    onDeleteLastSet: () -> Unit,
    onReplaceExercise: () -> Unit,
    onOpenDetail: () -> Unit = {},
    onPlayMedia: (MediaRef) -> Unit = {},
    onSetBodyWeight: () -> Unit = {},
    bodyWeightKg: Double? = null,
    onSetRest: (Int) -> Unit = {},
    /** 手动开始组间休息 */
    onStartRest: () -> Unit = {},
    /** 按正式组重量生成热身组：重量 + 用户自定义的百分比/次数模板 */
    onGenerateWarmup: (Double?, List<Pair<Double, Int>>) -> Unit = { _, _ -> },
    /** 切换本次训练里这个动作的重量单位；null = 跟随全局设置 */
    onSetWeightUnit: (WeightUnit?) -> Unit = {},
    onDeleteExercise: () -> Unit = {},
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    onUndoLastSet: () -> Unit = {},
    onFocus: () -> Unit = {},
    /** 快速调整：组数 / 目标次数 / 组间休息 / 是否记住 */
    onQuickEdit: (Int, String?, Int, Boolean) -> Unit = { _, _, _, _ -> },
    onClearQuickEditPref: () -> Unit = {},
    /** 训练中编辑该动作的备注（写到本次训练的动作行） */
    onEditNotes: (String?) -> Unit = {},
    /** 训练中换 / 清该动作的演示资源 */
    onSetMedia: (MediaRef?) -> Unit = {},
) {
    var showMoreActions by remember { mutableStateOf(false) }
    var showRestDialog by remember { mutableStateOf(false) }
    var showQuickEditDialog by remember { mutableStateOf(false) }
    var showWarmupDialog by remember { mutableStateOf(false) }
    var showNotesDialog by remember { mutableStateOf(false) }
    var showMediaSheet by remember { mutableStateOf(false) }
    var showDeleteExerciseDialog by remember { mutableStateOf(false) }
    val nextSet = exercise.sets.firstOrNull { it.status == SetStatus.PENDING }
    // 动作级单位优先，没单独设置才跟随全局。历史成绩（lastSessionSets / bestWeightKg）
    // 全是内部 kg 真值，改这里只会改变换算口径，绝不会改写历史数据。
    val unit = exercise.weightUnit ?: settings.weightUnit
    val unitSymbol = weightUnitSymbol(unit)
    // 最后有成绩的一组："再来一组同样的"从这里取数值，比让用户回忆更可靠。
    // 跳过组不算 —— 它没有数值可复制。
    val lastSettledSet = exercise.sets.lastOrNull {
        it.status == SetStatus.COMPLETED || it.status == SetStatus.FAILED
    }

    // 渐进超负荷建议：只作为文案提示，绝不自动改写下面的输入框（PRD FR-14）
    val suggestionText: String? = suggestion
        ?.takeIf { it.reason != TrainingAdvisor.SuggestionReason.NO_DATA }
        ?.let { hint ->
            stringResource(
                when (hint.reason) {
                    TrainingAdvisor.SuggestionReason.INCREASE_WEIGHT -> R.string.workout_suggestion_increase
                    TrainingAdvisor.SuggestionReason.DELOAD_HINT -> R.string.workout_suggestion_deload
                    else -> R.string.workout_suggestion_keep
                },
                UnitConversion.formatWeightFromKg(hint.weightKg, unit),
            )
        }

    // 有氧动作按"常用方案"录入与展示：分钟计时 + 公里距离（内部真值仍是秒/米，
    // 只有输入框和文案换算）。平板支撑等抗阻计时动作仍按秒，短时长按秒记更常用。
    val isCardio = exercise.exercise.primaryMuscle == MuscleGroup.CARDIO

    // 输入框初始值回退链：本动作上一完成组的**实际成绩**优先（连续做同一动作时，
    // 下一组通常沿用刚才的重量/次数，而不是跳回处方目标）→ 本组目标（计划/上次成绩预填，
    // 仅在该动作还没有任何实际成绩时生效）→ 上次训练该动作的最后一组 → 空
    var weightInput by remember(nextSet?.id, exercise.weightUnit, settings.weightUnit) {
        mutableStateOf(
            lastSettledSet?.weightKg?.let { formatWeightNumberFromKg(it, unit) }
                ?: nextSet?.targetWeightKg?.let { formatWeightNumberFromKg(it, unit) }
                ?: exercise.lastSessionSets.lastOrNull()?.weightKg
                    ?.let { formatWeightNumberFromKg(it, unit) }
                ?: ""
        )
    }
    var repsInput by remember(nextSet?.id) {
        mutableStateOf(
            lastSettledSet?.reps?.toString()
                ?: nextSet?.targetReps?.takeWhile { it.isDigit() }
                ?: exercise.lastSessionSets.lastOrNull()?.reps?.toString()
                ?: ""
        )
    }
    // 时长/距离同样沿用"上一完成组实际值 → 本组目标"的优先级，有氧类动作不用每组重输。
    // 有氧按常用方案回显：分钟 / 公里（提交时由 onCompleteSet 换算回秒/米）
    var durationInput by remember(nextSet?.id, isCardio) {
        mutableStateOf(
            (lastSettledSet?.durationSeconds ?: nextSet?.targetDurationSeconds)
                ?.let { seconds -> if (isCardio) formatMinutes(seconds) else seconds.toString() }
                ?: "",
        )
    }
    var distanceInput by remember(nextSet?.id, isCardio) {
        mutableStateOf(
            lastSettledSet?.distanceMeters?.let { meters ->
                if (isCardio) formatKm(meters) else formatWeightCompact(meters)
            } ?: "",
        )
    }
    var leftInput by remember(nextSet?.id) { mutableStateOf("") }
    var rightInput by remember(nextSet?.id) { mutableStateOf("") }
    var rpeInput by remember(nextSet?.id) { mutableStateOf("") }

    // 历史最佳：力量看重量×次数，跑步看距离，计时看时长 —— 不同项目的"最大记录"口径不同
    val bestWeight = exercise.bestWeightKg
    val bestDistance = exercise.bestDistanceMeters
    val bestDuration = exercise.bestDurationSeconds
    val bestReps = exercise.bestReps
    val bestText = when {
        bestWeight != null -> stringResource(
            R.string.workout_best_weight,
            UnitConversion.formatWeightFromKg(bestWeight, unit),
            bestReps ?: 0,
        )
        (bestDistance ?: 0.0) > 0.0 -> if (isCardio) {
            stringResource(R.string.workout_best_distance_km, formatKm(bestDistance ?: 0.0))
        } else {
            stringResource(R.string.workout_best_distance, formatWeightCompact(bestDistance ?: 0.0))
        }
        (bestDuration ?: 0) > 0 -> if (isCardio) {
            stringResource(R.string.workout_best_duration_min, formatMinutes(bestDuration ?: 0))
        } else {
            stringResource(R.string.workout_best_duration, bestDuration ?: 0)
        }
        bestReps != null -> stringResource(R.string.workout_best_reps, bestReps)
        else -> null
    }

    // 底色强制不透明：壁纸玻璃模式下 surfaceVariant 是 80% 半透明的，
    // 训练页内容密、色块多，透出壁纸后整张卡会"暗沉"、边界也糊掉。
    // 训练中读数字优先于氛围，这里与首页白卡保持同一观感。
    SoftCard(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 1f)) {
        // 展开/收起用欠阻尼弹簧改高度：旧卡收起、新卡展开都会"弹"一下再落定，
        // 而不是瞬间硬切（硬切会让上面的跳转看起来只是"下一个动作展开了"）。
        Column(Modifier.animateContentSize(JellySizeSpec)) {
            // 头部整行可点：点一下展开/收起。当前动作默认展开，其余折叠成一行，
            // 一屏就能看清"现在练哪个、后面还有什么"，不用在长列表里翻。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 训练中看演示最有用：组间休息时确认动作要领
                ExerciseMedia(
                    media = exercise.media,
                    size = MEDIA_SIZE_SMALL,
                    onClick = { exercise.media?.let(onPlayMedia) },
                )
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        exercise.exercise.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // 点动作名称查看动作详情（要领/器械/处方默认值），不与整行的展开手势冲突
                        modifier = Modifier.clickable(onClick = onOpenDetail),
                    )
                    Spacer(Modifier.height(FitnessTheme.spacing.xs))
                    if (expanded) {
                        // 上次的表现只给**两个可直接对比的指标**，不再罗列上一次的每一组。
                        // 列全量有两个问题：一是长（4~5 组挤成一行），二是看的人分不清
                        // "15kg×15, 15kg×12" 是两次都达标还是一次达标一次没达标。
                        // 成熟做法（各类训练 App 的通行做法）是按口径给关键值：
                        // 最大重量（能举多重）与最大容量（这一组干掉的总量），
                        // 有氧类则给最远距离 / 最长时长。
                        // 用户随手记的要点优先展示：比"上次数据"更可能是现在要看的东西
                        exercise.notes?.let { note ->
                            Text(
                                note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        lastHighlightRows(exercise.lastSessionSets, unit, isCardio).forEach { row ->
                            Text(
                                row,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (bestText != null) {
                            Text(
                                bestText,
                                style = MaterialTheme.typography.bodySmall,
                                color = FitnessTheme.colors.prHighlight,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        val doneCount = exercise.sets.count { it.status == SetStatus.COMPLETED }
                        // 跳过也是"有结论"：之前只数 COMPLETED，跳过一组就会永远停在 5/7
                        if (exercise.isResolved) {
                            // 全部组数完成：给出明确的"做完了"视觉信号，
                            // 折叠后扫一眼就能认出哪些动作已完成目标
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(FitnessTheme.spacing.xs))
                                Text(
                                    stringResource(R.string.workout_exercise_done_badge),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            // 折叠态只留进度，信息足够判断"这个动作还要不要做"
                            Text(
                                stringResource(
                                    R.string.workout_progress,
                                    doneCount,
                                    exercise.plannedSetCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                LabelChip(
                    stringResource(
                        R.string.workout_rest_seconds,
                        exercise.restSeconds,
                    ),
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(
                        if (expanded) R.string.workout_collapse else R.string.workout_expand,
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = FitnessTheme.spacing.xs),
                )
            }

            if (expanded && suggestionText != null) {
                Spacer(Modifier.height(FitnessTheme.spacing.xs))
                Text(
                    suggestionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = FitnessTheme.colors.prHighlight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 每个动作可独立选重量单位：不同健身房的器械可能是 kg 片或 lb 片。
            // 选「跟随」时回到全局设置；切换只改展示口径，DB 里的 kg 真值一动不动，
            // 所以之前的 50kg 在磅下会显示成 110.23 lb，切回来又是 50。
            if (expanded && exercise.exercise.type.usesWeight) {
                Spacer(Modifier.height(FitnessTheme.spacing.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.workout_weight_unit),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(FitnessTheme.spacing.s))
                    FilterChip(
                        selected = exercise.weightUnit == null,
                        onClick = { onSetWeightUnit(null) },
                        label = { Text(stringResource(R.string.workout_weight_unit_follow)) },
                    )
                    Spacer(Modifier.width(FitnessTheme.spacing.xs))
                    FilterChip(
                        selected = exercise.weightUnit == WeightUnit.KG,
                        onClick = { onSetWeightUnit(WeightUnit.KG) },
                        label = { Text(stringResource(DesignSystemR.string.unit_kg)) },
                    )
                    Spacer(Modifier.width(FitnessTheme.spacing.xs))
                    FilterChip(
                        selected = exercise.weightUnit == WeightUnit.LB,
                        onClick = { onSetWeightUnit(WeightUnit.LB) },
                        label = { Text(stringResource(DesignSystemR.string.unit_lb)) },
                    )
                    // 历史最大重量一键回填：不用翻纪录页找数字、也不用凭记忆重输。
                    // 只改输入框，不自动改写任何已记录的成绩（PRD FR-14）。
                    exercise.bestWeightKg?.takeIf { it > 0.0 }?.let { best ->
                        val bestText = formatWeightNumberFromKg(best, unit)
                        Spacer(Modifier.width(FitnessTheme.spacing.xs))
                        androidx.compose.material3.AssistChip(
                            onClick = { weightInput = bestText },
                            label = {
                                Text(stringResource(R.string.workout_use_max_record, bestText))
                            },
                        )
                    }
                }
            }

            // ↓↓↓ 折叠区：set 列表、输入区与操作按钮只在展开时渲染
            if (expanded) {
            Spacer(Modifier.height(FitnessTheme.spacing.s))

            // 有氧采集已独立成页（训练列表底部入口），动作卡里不再内嵌实时 HUD，
            // 保持力量动作的紧凑布局；有氧动作仍可在这里手填距离/时长。
            exercise.sets.forEach { set ->
                SetRow(set = set, unit = unit, isCardio = isCardio)
            }

            Spacer(Modifier.height(FitnessTheme.spacing.s))

            if (nextSet != null) {
                val type = exercise.exercise.type
                Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s)) {
                    if (type.usesWeight) {
                        NumberField(
                            value = weightInput,
                            onValueChange = { weightInput = it },
                            // 自重动作填的是"附加负重"（负重引体的杠铃片等），
                            // 体重部分按动作标定系数自动折算，见下方提示
                            label = stringResource(
                                if (exercise.exercise.isBodyweight) R.string.workout_weight_added_label
                                else R.string.workout_weight_label,
                                unitSymbol,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (type.usesReps) {
                        NumberField(
                            value = repsInput,
                            onValueChange = { repsInput = it },
                            label = stringResource(R.string.workout_reps_label),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (type.usesDuration) {
                        NumberField(
                            value = durationInput,
                            onValueChange = { durationInput = it },
                            label = stringResource(
                                if (isCardio) R.string.workout_duration_min_label
                                else R.string.workout_duration_label,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (type.usesDistance) {
                        NumberField(
                            value = distanceInput,
                            onValueChange = { distanceInput = it },
                            label = stringResource(
                                if (isCardio) R.string.workout_distance_km_label
                                else R.string.workout_distance_label,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 自重动作的有效负荷提示：体重 × 标定系数 + 附加负重，
                // 让"引体填 0 还是填配重"不再有歧义，随输入实时更新
                if (exercise.exercise.isBodyweight) {
                    Spacer(Modifier.height(FitnessTheme.spacing.xs))
                    val addedKg = weightInput.toDoubleOrNull()?.let { UnitConversion.toKg(it, unit) }
                    val hintText = if (bodyWeightKg != null) {
                        val effectiveLoad = bodyWeightKg * exercise.exercise.selfWeightCoefficient +
                            (addedKg ?: 0.0)
                        stringResource(
                            R.string.workout_bodyweight_load_hint,
                            UnitConversion.formatWeightFromKg(effectiveLoad, unit),
                            UnitConversion.formatWeightFromKg(bodyWeightKg, unit),
                            formatWeightCompact(exercise.exercise.selfWeightCoefficient),
                            UnitConversion.formatWeightFromKg(addedKg ?: 0.0, unit),
                        )
                    } else {
                        stringResource(R.string.workout_bodyweight_need_weight)
                    }
                    Text(
                        hintText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (exercise.exercise.isUnilateral) {
                    Spacer(Modifier.height(FitnessTheme.spacing.s))
                    Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s)) {
                        NumberField(
                            value = leftInput,
                            onValueChange = { leftInput = it },
                            label = stringResource(R.string.workout_left_label),
                            modifier = Modifier.weight(1f),
                        )
                        NumberField(
                            value = rightInput,
                            onValueChange = { rightInput = it },
                            label = stringResource(R.string.workout_right_label),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (settings.showRpe) {
                    Spacer(Modifier.height(FitnessTheme.spacing.s))
                    NumberField(
                        value = rpeInput,
                        onValueChange = { rpeInput = it },
                        label = stringResource(R.string.workout_rpe_label),
                        modifier = Modifier.fillMaxWidth(0.5f),
                    )
                }

                Spacer(Modifier.height(FitnessTheme.spacing.m))
                Button(
                    onClick = {
                        onCompleteSet(
                            nextSet, weightInput, repsInput, durationInput,
                            distanceInput, leftInput, rightInput, rpeInput,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Spacer(Modifier.width(FitnessTheme.spacing.xs))
                    Text(stringResource(R.string.workout_complete_set))
                }
            }

            // 次要操作收进"更多"：原来 5 个按钮平铺成两行，一屏里按钮比数据还抢眼
            Box {
                TextButton(onClick = { showMoreActions = true }) {
                    Text(stringResource(R.string.workout_more_actions))
                    Icon(
                        Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(
                    expanded = showMoreActions,
                    onDismissRequest = { showMoreActions = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_add_set)) },
                        onClick = {
                            showMoreActions = false
                            onAddSet()
                        },
                    )
                    // 本次体重：自重动作的有效负荷与消耗都依赖它，
                    // 没录过体重或体重刚变化时不用中断训练跑去身体页
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_set_bodyweight)) },
                        onClick = {
                            showMoreActions = false
                            onSetBodyWeight()
                        },
                    )
                    // 复制一组：把刚才那组的实际数值带进来，训练中最高频的操作之一
                    lastSettledSet?.let { settled ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.workout_duplicate_set)) },
                            onClick = {
                                showMoreActions = false
                                onDuplicateSet(settled)
                            },
                        )
                    }
                    // 撤销最后一组成绩：删除末组只删未完成的组，这一项才删"已经记上的"
                    if (lastSettledSet != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.workout_undo_last_set)) },
                            onClick = {
                                showMoreActions = false
                                onUndoLastSet()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_delete_set)) },
                        onClick = {
                            showMoreActions = false
                            onDeleteLastSet()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_focus_mode)) },
                        onClick = {
                            showMoreActions = false
                            onFocus()
                        },
                    )
                    nextSet?.let { set ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.workout_skip_set)) },
                            onClick = {
                                showMoreActions = false
                                onSkipSet(set)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_replace_exercise)) },
                        onClick = {
                            showMoreActions = false
                            onReplaceExercise()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_skip_exercise)) },
                        onClick = {
                            showMoreActions = false
                            onSkipExercise()
                        },
                    )
                    // 一次改完组数 / 次数 / 休息，不用在「加一组」「改休息」之间来回点
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_quick_edit)) },
                        onClick = {
                            showMoreActions = false
                            showQuickEditDialog = true
                        },
                    )
                    // 训练中想起要点（护膝要戴、下次加重到 X）随手记，不用等练完
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_edit_notes)) },
                        onClick = {
                            showMoreActions = false
                            showNotesDialog = true
                        },
                    )
                    // 演示资源跟着动作走：没绑演示的动作当场补一张图/视频
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_edit_media)) },
                        onClick = {
                            showMoreActions = false
                            showMediaSheet = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_generate_warmup)) },
                        onClick = {
                            showMoreActions = false
                            showWarmupDialog = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_start_rest)) },
                        onClick = {
                            showMoreActions = false
                            onStartRest()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_edit_rest)) },
                        onClick = {
                            showMoreActions = false
                            showRestDialog = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_move_up)) },
                        onClick = {
                            showMoreActions = false
                            onMoveUp()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workout_move_down)) },
                        onClick = {
                            showMoreActions = false
                            onMoveDown()
                        },
                    )
                    // 记录到错误动作上时，只能整段撤掉：否则错误成绩会污染该动作的历史纪录
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.workout_delete_exercise),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            showMoreActions = false
                            showDeleteExerciseDialog = true
                        },
                    )
                }
            }
            }
        }
    }

    if (showRestDialog) {
        ExerciseRestDialog(
            currentSeconds = exercise.restSeconds,
            onConfirm = { seconds ->
                showRestDialog = false
                onSetRest(seconds)
            },
            onDismiss = { showRestDialog = false },
        )
    }

    if (showQuickEditDialog) {
        QuickEditDialog(
            currentSets = exercise.sets.size,
            currentReps = exercise.sets.firstOrNull()?.targetReps,
            currentRest = exercise.restSeconds,
            // 没有动作库定义的快照动作（例如有氧兜底）无处可存预设
            canPersist = exercise.exercise.definitionId != null,
            onConfirm = { sets, reps, rest, persist ->
                showQuickEditDialog = false
                onQuickEdit(sets, reps, rest, persist)
            },
            onClearPref = {
                showQuickEditDialog = false
                onClearQuickEditPref()
            },
            onDismiss = { showQuickEditDialog = false },
        )
    }

    if (showWarmupDialog) {
        // 输入框可能已被清空（记录一组后会重置）：回落顺序 历史最好 → 已完成组实际重量 → 计划目标
        val inputKg = weightInput.toDoubleOrNull()?.let { UnitConversion.toKg(it, unit) }
        val fallbackKg = exercise.bestWeightKg
            ?: exercise.sets.asReversed().firstOrNull { it.weightKg != null }?.weightKg
            ?: exercise.sets.firstOrNull { it.targetWeightKg != null }?.targetWeightKg
        WarmupTemplateDialog(
            workingWeightKg = inputKg ?: fallbackKg,
            onConfirm = { template ->
                showWarmupDialog = false
                onGenerateWarmup(inputKg ?: fallbackKg, template)
            },
            onDismiss = { showWarmupDialog = false },
        )
    }

    if (showNotesDialog) {
        ExerciseNotesDialog(
            exerciseName = exercise.exercise.name,
            currentNotes = exercise.notes,
            onConfirm = { text ->
                showNotesDialog = false
                onEditNotes(text)
            },
            onDismiss = { showNotesDialog = false },
        )
    }

    if (showMediaSheet) {
        MediaAttachSheet(
            title = exercise.exercise.name,
            current = exercise.media,
            onAttach = { media ->
                showMediaSheet = false
                onSetMedia(media)
            },
            onRemove = {
                showMediaSheet = false
                onSetMedia(null)
            },
            onDismiss = { showMediaSheet = false },
        )
    }

    if (showDeleteExerciseDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteExerciseDialog = false },
            title = { Text(stringResource(R.string.workout_delete_exercise_title)) },
            text = { Text(stringResource(R.string.workout_delete_exercise_message, exercise.exercise.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteExerciseDialog = false
                        onDeleteExercise()
                    },
                ) {
                    Text(
                        stringResource(R.string.workout_delete_exercise),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteExerciseDialog = false }) {
                    Text(stringResource(DesignSystemR.string.common_cancel))
                }
            },
        )
    }
}

/** 组间休息调整：写入 workout_exercise.restSeconds，后续每组与下次继续训练都按新值 */
@Composable
private fun ExerciseRestDialog(
    currentSeconds: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(currentSeconds.toString()) }
    val presets = listOf(30, 45, 60, 90, 120, 180)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workout_edit_rest_title)) },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { raw -> text = raw.filter { it.isDigit() }.take(3) },
                    label = { Text(stringResource(R.string.workout_rest_seconds_label)) },
                    singleLine = true,
                    textStyle = numericTextStyle(NumericSize.Small),
                )
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs)) {
                    presets.take(4).forEach { preset ->
                        AssistChip(
                            onClick = { text = preset.toString() },
                            label = { Text("${preset}s") },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs)) {
                    presets.drop(4).forEach { preset ->
                        AssistChip(
                            onClick = { text = preset.toString() },
                            label = { Text("${preset}s") },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { text.toIntOrNull()?.let(onConfirm) },
                enabled = text.toIntOrNull() != null,
            ) {
                Text(stringResource(DesignSystemR.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignSystemR.string.common_cancel))
            }
        },
    )
}

/**
 * 训练中一次改完组数 / 目标次数 / 组间休息。
 *
 * 「记住」默认关闭是刻意的：多数时候只是今天状态好、想多做两组，
 * 不该把一次临场决定变成以后每次训练的默认值。
 * 勾选后也只是写一条动作级预设，计划与动作库都不改。
 */
@Composable
private fun QuickEditDialog(
    currentSets: Int,
    currentReps: String?,
    currentRest: Int,
    canPersist: Boolean,
    onConfirm: (Int, String?, Int, Boolean) -> Unit,
    onClearPref: () -> Unit,
    onDismiss: () -> Unit,
) {
    var setsText by remember { mutableStateOf(currentSets.coerceAtLeast(1).toString()) }
    var repsText by remember { mutableStateOf(currentReps.orEmpty()) }
    var restText by remember { mutableStateOf(currentRest.coerceAtLeast(0).toString()) }
    var rememberChoice by remember { mutableStateOf(false) }

    val sets = setsText.toIntOrNull()
    val rest = restText.toIntOrNull()
    val valid = sets != null && sets in 1..30 && rest != null && rest in 0..900

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workout_quick_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.workout_quick_edit_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                androidx.compose.material3.OutlinedTextField(
                    value = setsText,
                    onValueChange = { raw -> setsText = raw.filter { it.isDigit() }.take(2) },
                    label = { Text(stringResource(R.string.workout_quick_edit_sets)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                androidx.compose.material3.OutlinedTextField(
                    value = repsText,
                    onValueChange = { raw ->
                        repsText = raw.filter { it.isDigit() || it == '-' }.take(7)
                    },
                    label = { Text(stringResource(R.string.workout_quick_edit_reps)) },
                    supportingText = { Text(stringResource(R.string.workout_quick_edit_reps_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                androidx.compose.material3.OutlinedTextField(
                    value = restText,
                    onValueChange = { raw -> restText = raw.filter { it.isDigit() }.take(3) },
                    label = { Text(stringResource(R.string.workout_quick_edit_rest)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(
                        checked = rememberChoice && canPersist,
                        onCheckedChange = { rememberChoice = it },
                        enabled = canPersist,
                    )
                    Text(
                        stringResource(R.string.workout_quick_edit_persist),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    stringResource(
                        if (canPersist) {
                            R.string.workout_quick_edit_persist_hint
                        } else {
                            R.string.workout_quick_edit_no_persist
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 记住过之后要有退路：清掉预设，下次开训练回到计划原设定。
                // 不改本次训练 —— 用户可能还想按今天调整后的方案练完。
                TextButton(onClick = onClearPref, enabled = canPersist) {
                    Text(stringResource(R.string.workout_quick_edit_clear))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (sets != null && rest != null) {
                        onConfirm(
                            sets,
                            repsText.trim().takeIf { it.isNotEmpty() },
                            rest,
                            rememberChoice && canPersist,
                        )
                    }
                },
                enabled = valid,
            ) {
                Text(stringResource(DesignSystemR.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignSystemR.string.common_cancel))
            }
        },
    )
}

/** 训练中的动作备注编辑：写到本次训练的动作行，动作库与历史不动 */
@Composable
private fun ExerciseNotesDialog(
    exerciseName: String,
    currentNotes: String?,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(currentNotes.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workout_edit_notes_title, exerciseName)) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(200) },
                label = { Text(stringResource(R.string.workout_edit_notes_label)) },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.takeIf { it.isNotBlank() }) }) {
                Text(stringResource(DesignSystemR.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignSystemR.string.common_cancel))
            }
        },
    )
}

/**
 * 热身组模板编辑器的一组。
 *
 * **必须保存原始文本而不是 Int**：输入框每敲一个字都会回调，若立刻转 Int 再写回，
 * 清空时会显示 0，接着输入 5 就变成 50；而且无法输入过程中的中间态。
 * 只有校验/生成时才解析成数字。
 */
private data class WarmupRow(val percentText: String, val repsText: String)

/**
 * 热身组自定义：组数、每组的重量百分比和次数都能改，不再固定 40/60/80 三组。
 *
 * 提示里的正式重量优先取输入框；练过一组后输入框被清空时，回落到历史最好成绩
 * 或计划目标 —— 否则用户点"生成热身组"会什么都没发生。
 */
@Composable
private fun WarmupTemplateDialog(
    workingWeightKg: Double?,
    onConfirm: (List<Pair<Double, Int>>) -> Unit,
    onDismiss: () -> Unit,
) {
    // 必须是 SnapshotStateList：普通 MutableList 的下标赋值不会触发重组，
    // 用户改百分比/次数时界面会看起来"没反应"。
    val rows = remember {
        mutableStateListOf<WarmupRow>(
            *TrainingAdvisor.DEFAULT_WARMUP_TEMPLATE
                .map { (percent, reps) ->
                    WarmupRow((percent * 100).toInt().toString(), reps.toString())
                }
                .toTypedArray(),
        )
    }
    // 只在解析成功时生成模板；空输入框不会被当成 0，也不会误生成 0 次的热身组
    val template = rows.mapNotNull { row ->
        val percent = row.percentText.toIntOrNull()
        val reps = row.repsText.toIntOrNull()
        if (percent != null && reps != null) percent / 100.0 to reps else null
    }
    val valid = rows.isNotEmpty() && rows.size <= 6 &&
        template.size == rows.size &&
        template.all { (percent, reps) -> percent * 100 in 10.0..100.0 && reps in 1..30 } &&
        (workingWeightKg ?: 0.0) > 20.0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workout_warmup_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(
                        R.string.workout_warmup_hint,
                        workingWeightKg?.let { String.format("%.1f", it) } ?: "—",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Row(horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs)) {
                    listOf(
                        stringResource(R.string.workout_warmup_preset_classic) to
                            listOf(
                                WarmupRow("40", "8"),
                                WarmupRow("60", "5"),
                                WarmupRow("80", "3"),
                            ),
                        stringResource(R.string.workout_warmup_preset_short) to
                            listOf(WarmupRow("50", "5"), WarmupRow("75", "3")),
                        stringResource(R.string.workout_warmup_preset_light) to
                            listOf(
                                WarmupRow("30", "10"),
                                WarmupRow("50", "8"),
                                WarmupRow("70", "5"),
                                WarmupRow("85", "3"),
                            ),
                    ).forEach { (label, preset) ->
                        androidx.compose.material3.FilterChip(
                            selected = rows == preset,
                            onClick = {
                                rows.clear()
                                rows.addAll(preset)
                            },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                rows.forEachIndexed { index, row ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(
                            value = row.percentText,
                            onValueChange = { raw ->
                                rows[index] = row.copy(
                                    percentText = raw.filter { it.isDigit() }.take(3),
                                )
                            },
                            label = { Text(stringResource(R.string.workout_warmup_percent)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(FitnessTheme.spacing.xs))
                        androidx.compose.material3.OutlinedTextField(
                            value = row.repsText,
                            onValueChange = { raw ->
                                rows[index] = row.copy(
                                    repsText = raw.filter { it.isDigit() }.take(3),
                                )
                            },
                            label = { Text(stringResource(R.string.workout_warmup_reps)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { rows.removeAt(index) }) {
                            Text(stringResource(R.string.workout_warmup_remove))
                        }
                    }
                    Spacer(Modifier.height(FitnessTheme.spacing.xs))
                }
                TextButton(
                    onClick = { rows.add(WarmupRow("70", "3")) },
                    enabled = rows.size < 6,
                ) {
                    Text(stringResource(R.string.workout_warmup_add))
                }
                if (workingWeightKg != null && workingWeightKg > 20.0 &&
                    template.isNotEmpty() && template.size == rows.size
                ) {
                    Text(
                        stringResource(
                            R.string.workout_warmup_preview,
                            TrainingAdvisor.generateWarmupSets(workingWeightKg, template = template)
                                .joinToString { "${(it.percentOfWorkingWeight * 100).toInt()}% × ${it.reps} → ${it.weightKg.toInt()}kg" },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(template) }, enabled = valid) {
                Text(stringResource(DesignSystemR.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignSystemR.string.common_cancel))
            }
        },
    )
}

@Composable
private fun SetRow(set: ActiveSet, unit: com.fitnesspro.core.model.WeightUnit, isCardio: Boolean) {
    val completed = set.status == SetStatus.COMPLETED || set.status == SetStatus.FAILED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SetStatusDot(completed = completed, isPersonalRecord = set.isPersonalRecord)
        Spacer(Modifier.width(FitnessTheme.spacing.s))
        Text(
            stringResource(R.string.workout_set_label, set.setIndex + 1),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(64.dp),
        )
        if (set.setType == SetType.WARMUP) {
            LabelChip(stringResource(DesignSystemR.string.set_type_warmup))
            Spacer(Modifier.width(FitnessTheme.spacing.xs))
        }
        Spacer(Modifier.weight(1f))
        Text(
            buildString {
                set.weightKg?.let { append(formatWeightFromKg(it, unit)) }
                set.reps?.let { append(" × $it") }
                // 有氧按常用口径展示：公里 + 分钟；其他计时动作保持秒
                if (isCardio) {
                    set.distanceMeters?.let { append(" ${formatKm(it)}km") }
                    set.durationSeconds?.let { append(" ${formatMinutes(it)}分") }
                } else {
                    set.durationSeconds?.let { append(" ${it}s") }
                }
                if (isEmpty()) append("—")
            },
            style = numericTextStyle(NumericSize.Small),
        )
        if (set.isPersonalRecord) {
            Spacer(Modifier.width(FitnessTheme.spacing.xs))
            PrBadge(compact = true)
        }
    }
}

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = { raw -> onValueChange(raw.filter { it.isDigit() || it == '.' }.take(6)) },
        modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        textStyle = numericTextStyle(NumericSize.Small),
    )
}

/**
 * 「停止响铃 / 震动」悬浮按钮：休息倒计时结束后在训练页内就能收掉提示，
 * 不必再下拉状态栏找通知上的小按钮。
 *
 * 用整块可点的 Surface 而不是小 FAB：训练中手上可能有汗、还在喘，
 * 大点击区 + 明确文案比一个图标可靠得多。
 */
@Composable
private fun StopAlertButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = FitnessTheme.spacing.l,
                vertical = FitnessTheme.spacing.m,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s),
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Column {
                Text(
                    stringResource(R.string.workout_stop_alert),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(R.string.workout_stop_alert_desc),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * 休息计时悬浮胶囊。
 *
 * 显示的是由 endsAtEpochMs 推算出来的剩余时间，因此它永远与数据库一致 ——
 * 即使通知被清掉、闹钟被延迟、进程刚被杀过。
 */
@Composable
private fun RestTimerPill(
    remainingMs: Long,
    plannedSeconds: Int,
    isPaused: Boolean,
    modifier: Modifier = Modifier,
    onExtend: () -> Unit,
    onTogglePause: () -> Unit,
    onSkip: () -> Unit,
) {
    // 分母是本次休息的**固定总时长**（由持久化字段恢复），分子每秒线性递减。
    // 用 LinearEasing 在两次采样之间补间：直接赋值会每秒跳一格，
    // 而 spring 会过冲/回弹 —— 训练时看着像进度条"乱动"。
    val totalMs = (plannedSeconds.coerceAtLeast(1) * 1000L).toFloat()
    val progress by animateFloatAsState(
        targetValue = (remainingMs.toFloat() / totalMs).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 1_000, easing = LinearEasing),
        label = "restCountdownProgress",
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .fillMaxWidth(0.92f),
        color = MaterialTheme.colorScheme.inverseSurface,
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.padding(FitnessTheme.spacing.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatDuration((remainingMs / 1000).toInt()),
                    style = numericTextStyle(NumericSize.Large),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                )
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onExtend) {
                    Text(stringResource(R.string.rest_add_30s))
                }
                TextButton(onClick = onTogglePause) {
                    Text(
                        stringResource(
                            if (isPaused) R.string.rest_resume else R.string.rest_pause,
                        ),
                    )
                }
                TextButton(onClick = onSkip) {
                    Text(stringResource(R.string.rest_skip))
                }
            }
            Spacer(Modifier.height(FitnessTheme.spacing.xs))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.outline),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(FitnessTheme.colors.restTimerIndicator),
                )
            }
        }
    }
}

/** 供 summary 复用：把 REST 状态映射为文案 */
internal fun RestState.displayText(): String = when (this) {
    RestState.Idle -> ""
    RestState.Finished -> "休息已结束"
    is RestState.Running -> formatDuration((plannedSeconds).coerceAtLeast(0))
}

// ---------------------------------------------------------------------------
// 按部位分区
// ---------------------------------------------------------------------------

/** 训练页列表的一行：要么是角色分区标题，要么是一个动作卡 */
private sealed interface WorkoutRow {
    val key: String

    data class Section(
        val role: ExerciseRole,
        val exerciseCount: Int,
        val totalSets: Int,
        /** 同一角色可能连续出现多段，key 必须带段号，否则 LazyColumn 会撞 key */
        val blockIndex: Int,
    ) : WorkoutRow {
        override val key: String = "section-${role.name}-$blockIndex"
    }

    data class Exercise(val exercise: ActiveExercise) : WorkoutRow {
        override val key: String = "exercise-${exercise.id}"
    }
}

/**
 * 把动作按角色切成"分区标题 + 动作"的平铺行。
 *
 * 规则与计划详情一致：只在角色**变化处**插标题，不重排顺序 —— 训练顺序就是处方顺序。
 * 整份计划只有一种角色时不插标题：老计划全是主攻，给每个动作加个"主攻"标题纯属噪音。
 */
private fun sectionedRows(exercises: List<ActiveExercise>): List<WorkoutRow> {
    val blocks = exercises.roleBlocks { it.role }
    if (blocks.size <= 1) return exercises.map { WorkoutRow.Exercise(it) }
    return buildList {
        blocks.forEachIndexed { blockIndex, block ->
            add(
                WorkoutRow.Section(
                    role = block.role,
                    exerciseCount = block.items.size,
                    totalSets = block.items.sumOf { it.totalSetCount },
                    blockIndex = blockIndex,
                ),
            )
            block.items.forEach { add(WorkoutRow.Exercise(it)) }
        }
    }
}

/** 角色分区标题：角色短竖条 + 角色名 + 这一块的动作数/组数（一眼看清今天主攻多少量） */
@Composable
private fun RoleSectionHeader(role: ExerciseRole, exerciseCount: Int, totalSets: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = FitnessTheme.spacing.s, start = FitnessTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(6.dp)
                .height(18.dp)
                .background(roleAccentColor(role), RoundedCornerShape(3.dp)),
        )
        Spacer(Modifier.width(FitnessTheme.spacing.s))
        Text(
            text = stringResource(role.labelRes()),
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = stringResource(R.string.workout_role_summary, exerciseCount, totalSets),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 上次训练的关键指标行。
 *
 * 只按**口径**给关键值，不再把上一次的每一组都列出来：
 *  - 力量：最大重量（能举多重）+ 最大容量（那一组干掉的总量）
 *  - 有氧：最远距离 / 最长时长
 *
 * 为什么不列全量：一是长，二是"15kg×15, 15kg×12" 看的人分不清是两次都达标
 * 还是一次达标一次没达标 —— 而这正是用户判断"今天要不要加重量"要的信息。
 */
@Composable
private fun lastHighlightRows(
    sets: List<SetRecord>,
    unit: WeightUnit,
    isCardio: Boolean,
): List<String> {
    if (sets.isEmpty()) return listOf(stringResource(R.string.workout_no_history))

    val rows = mutableListOf<String>()

    // 1) 最大重量（带上那一组的次数，方便判断"多重 × 几次"）
    val maxWeight = sets.filter { (it.weightKg ?: 0.0) > 0.0 }.maxByOrNull { it.weightKg!! }
    if (maxWeight != null) {
        rows += stringResource(
            R.string.workout_last_max_weight,
            UnitConversion.formatWeightFromKg(maxWeight.weightKg!!, unit),
            maxWeight.reps ?: 0,
        )
    }

    // 2) 最大容量（重量 × 次数）：先给总量，再给构成，两种口径一眼分清
    val maxVolume = sets
        .filter { it.weightKg != null && (it.reps ?: 0) > 0 }
        .maxByOrNull { it.weightKg!! * it.reps!! }
    if (maxVolume != null) {
        rows += stringResource(
            R.string.workout_last_max_volume,
            formatWeightCompact(maxVolume.weightKg!! * maxVolume.reps!!),
            UnitConversion.formatWeightFromKg(maxVolume.weightKg!!, unit),
            maxVolume.reps!!,
        )
    } else {
        val maxDistance = sets
            .filter { (it.distanceMeters ?: 0.0) > 0.0 }
            .maxByOrNull { it.distanceMeters!! }
        if (maxDistance != null) {
            rows += if (isCardio) {
                stringResource(R.string.workout_last_max_distance_km, formatKm(maxDistance.distanceMeters!!))
            } else {
                stringResource(R.string.workout_last_max_distance, formatWeightCompact(maxDistance.distanceMeters!!))
            }
        }
        val maxDuration = sets
            .filter { (it.durationSeconds ?: 0) > 0 }
            .maxByOrNull { it.durationSeconds!! }
        if (maxDuration != null) {
            rows += if (isCardio) {
                stringResource(R.string.workout_last_max_duration_min, formatMinutes(maxDuration.durationSeconds ?: 0))
            } else {
                stringResource(R.string.workout_last_max_duration, maxDuration.durationSeconds ?: 0)
            }
        }
    }

    return rows
}
