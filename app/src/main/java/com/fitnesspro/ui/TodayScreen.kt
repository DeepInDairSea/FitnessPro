package com.fitnesspro.ui

import com.fitnesspro.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fitnesspro.core.data.workout.WorkoutSessionManager
import com.fitnesspro.core.designsystem.component.FitnessTopAppBar
import com.fitnesspro.core.designsystem.component.LoadingState
import com.fitnesspro.core.designsystem.component.SoftCard
import com.fitnesspro.core.designsystem.theme.FitnessTheme
import com.fitnesspro.core.designsystem.theme.muscleColor
import com.fitnesspro.core.designsystem.labelRes
import com.fitnesspro.core.domain.repository.CompletedSessionSummary
import com.fitnesspro.core.domain.repository.PlanRepository
import com.fitnesspro.core.domain.repository.ScheduleRepository
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.repository.WorkoutRepository
import com.fitnesspro.core.model.time.TimeProvider
import com.fitnesspro.feature.workout.cardio.CardioSnapshot
import com.fitnesspro.feature.workout.cardio.CardioTrackerState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** 今日训练条目：循环排程与日历绑定在这里抹平差异 */
data class TodayPlanItem(
    val planId: Long,
    val name: String,
    val colorHex: String? = null,
    /** true = 这条来自日历绑定（临时安排）；false = 每周循环排程 */
    val fromCalendar: Boolean = false,
)

/** 周视图某一天的小结面板：每天聚合多张计划卡，每张卡带详情（动作 + 肌群） */
data class DayPlanSummary(
    val weekday: Int,
    val weekdayLabel: String,
    val dateLabel: String,
    val plans: List<DayPlanSummaryItem>,
    /** 该日期有已完成的自由训练（空手开练），弹层追加"自由训练 · 已完成"条目 */
    val freestyleDone: Boolean = false,
    /** 自由训练当天实际完成的动作与组数（从历史会话明细聚合，不是计划处方） */
    val freestyle: FreestyleDaySummary? = null,
)

/** 自由训练小结：一次或多次空手开练合并成一份"实际练了什么" */
data class FreestyleDaySummary(
    val totalSets: Int,
    val exerciseCount: Int,
    val exercises: List<DayPlanExerciseRow>,
    val volumeKg: Double,
    val durationSeconds: Int,
)

/** 单张计划卡的"日视图"详情：只装载点击时需要的字段（名字 + 动作 + 肌群） */
data class DayPlanSummaryItem(
    val planId: Long,
    val name: String,
    val colorHex: String?,
    val totalSets: Int,
    val exerciseCount: Int,
    val muscles: List<com.fitnesspro.core.model.MuscleGroup>,
    val exercises: List<DayPlanExerciseRow>,
    /** 该计划在小结对应日期已有完成的训练 */
    val completed: Boolean = false,
    /** true = 卡片展示的是当天实际执行的动作/组数，而非计划处方 */
    val isActual: Boolean = false,
)

/** 小结里的单个动作行：只展示名称 + 组数 + 次数 + 肌群标签 */
data class DayPlanExerciseRow(
    val name: String,
    val targetSets: Int,
    val targetReps: String?,
    val muscle: com.fitnesspro.core.model.MuscleGroup?,
)

data class TodayUiState(
    val isLoading: Boolean = true,
    /** 进行中的训练（可继续） */
    val activeSessions: List<com.fitnesspro.core.domain.repository.ActiveSessionInfo> = emptyList(),
    /** 今天要练的（循环排程 ∪ 日历绑定） */
    val todayPlans: List<TodayPlanItem> = emptyList(),
    /** 本周总览：weekday（1=周一…7=周日）→ 当天计划 */
    val weekPlans: Map<Int, List<TodayPlanItem>> = emptyMap(),
    val todayWeekday: Int = 1,
    val isStarting: Boolean = false,
    val planCount: Int = 0,
    /** 当天已完成训练的计划 → 聚合数据（用于"完成训练"状态块） */
    val completedToday: Map<Long, CompletedSessionSummary> = emptyMap(),
    /** 本周已完成训练：planId → 完成日（epochDay）集合（周视图绿色标识 / 小结"已完成"标注） */
    val completedDays: Map<Long, Set<Long>> = emptyMap(),
    /** 当天自由训练（空手开练）的完成聚合；与计划完成块同权展示 */
    val completedFreestyle: CompletedSessionSummary? = null,
    /** 本周自由训练的完成日集合（小结弹层展示"自由训练 · 已完成"条目） */
    val freestyleDays: Set<Long> = emptySet(),
    /** 今天的 epochDay（周视图换算"哪天已完成"用） */
    val todayEpochDay: Long = 0L,
    /** 点击周视图某天后展示的小结面板（null = 未展开） */
    val daySummary: DayPlanSummary? = null,
    /** 点击的 plan 是否正在加载详情（用于 sheet 内的 loading 占位） */
    val isDaySummaryLoading: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodayViewModel @Inject constructor(
    private val planRepository: PlanRepository,
    private val scheduleRepository: ScheduleRepository,
    private val workoutRepository: WorkoutRepository,
    private val sessionManager: WorkoutSessionManager,
    private val settings: SettingsRepository,
    private val time: TimeProvider,
    private val cardioState: CardioTrackerState,
) : ViewModel() {

    private val starting = MutableStateFlow(false)
    val messageRes = MutableStateFlow<Int?>(null)

    /** 有氧采集的实时快照：日历下方的入口卡片据此显示"正在记录" */
    val cardioSnapshot: StateFlow<CardioSnapshot> = cardioState.snapshot

    /**
     * 周视图小结面板状态：点击周几 → 用本地缓存的 `TodayPlanItem` 立刻生成骨架展示，
     * 然后并发拉每张卡的 `PlanDetail` 补全 exercises/muscles。
     *
     * 拆成两个流：
     *  - `_daySummaryBase` 只在 openDaySummary/dismissDaySummary 时被改；
     *  - `_daySummaryDetails` 跟随 `_daySummaryBase`，用 flatMapLatest 拉详情。
     * UI 把两者 combine 成 `DayPlanSummary`。
     */
    private data class DaySummaryRequest(
        val weekday: Int,
        val epochDay: Long,
        val items: List<TodayPlanItem>,
    )

    private val _daySummaryBase = MutableStateFlow<DaySummaryRequest?>(null)

    /**
     * 详情加载结果。`loaded` 必须与「有没有数据」分开：
     * 只有自由训练、没有排程计划的那天，plans 是空 map，以前用 `details.isEmpty()`
     * 判断"还在加载"会永远转圈，连自由训练条目都出不来。
     */
    private data class DaySummaryDetails(
        val plans: Map<Long, DayPlanDetailPayload> = emptyMap(),
        val freestyle: FreestyleDaySummary? = null,
        val loaded: Boolean = false,
    )

    private val _daySummaryDetails: StateFlow<DaySummaryDetails> =
        _daySummaryBase.flatMapLatest { req ->
            if (req == null) {
                kotlinx.coroutines.flow.flowOf(DaySummaryDetails())
            } else {
                kotlinx.coroutines.flow.flow {
                    // flow builder 内没有 CoroutineScope，需要显式包一层 coroutineScope 才能并发 async
                    val map = coroutineScope {
                        req.items.map { item ->
                            async {
                                // 当天已完成 → 优先展示**实际训练**的动作与组数。
                                // 以前无论完成没完成都读 plan_*，训练中临时加/删动作、
                                // 改组数之后小结根本反映不出来，看到的还是旧计划。
                                val actual = loadCompletedPlanSummary(item.planId, req.epochDay)
                                val payload = actual ?: run {
                                    val detail = planRepository.getPlanDetail(item.planId)
                                    val exercises = detail?.exercises.orEmpty().map { ex ->
                                        DayPlanExerciseRow(
                                            name = ex.exercise.name,
                                            targetSets = ex.targetSets,
                                            // ExerciseSnapshot 不带 defaultReps，取第一个组的次数处方
                                            targetReps = ex.sets.firstNotNullOfOrNull { it.targetReps },
                                            muscle = ex.exercise.primaryMuscle,
                                        )
                                    }
                                    DayPlanDetailPayload(
                                        totalSets = detail?.totalSets ?: 0,
                                        exerciseCount = exercises.size,
                                        muscles = exercises.mapNotNull { it.muscle }.distinct(),
                                        exercises = exercises,
                                    )
                                }
                                item.planId to payload
                            }
                        }.awaitAll()
                    }.toMap()
                    emit(
                        DaySummaryDetails(
                            plans = map,
                            freestyle = loadFreestyleSummary(req.epochDay),
                            loaded = true,
                        ),
                    )
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DaySummaryDetails())

    /**
     * 自由训练没有计划处方可查，只能从历史会话里反推"实际完成了什么"。
     *
     * 按当天完成的自由训练会话（planId == null）逐个取 SessionDetail，
     * 再按动作名合并组数 —— 一天开两次自由训练也会汇总成一份，而不是列两遍。
     */
    private suspend fun loadFreestyleSummary(epochDay: Long): FreestyleDaySummary? {
        val from = time.startOfDayEpochMs(epochDay)
        val to = time.startOfDayEpochMs(epochDay + 1)
        val sessions = workoutRepository.observeHistoryInRange(from, to).first()
            .filter {
                it.planId == null &&
                    it.status == com.fitnesspro.core.model.SessionStatus.COMPLETED &&
                    it.deletedAt == null
            }
        if (sessions.isEmpty()) return null

        val details = sessions.mapNotNull { id ->
            runCatching { sessionManager.getSessionDetail(id.id) }.getOrNull()
        }
        val rows = details.flatMap { it.exercises }
            .groupBy { it.name }
            .map { (name, exercises) ->
                DayPlanExerciseRow(
                    name = name,
                    targetSets = exercises.sumOf { it.completedWorkingSets },
                    targetReps = null,
                    muscle = null,
                )
            }
            .sortedByDescending { it.targetSets }
        return FreestyleDaySummary(
            totalSets = details.sumOf { it.totalSets },
            exerciseCount = rows.size,
            exercises = rows,
            volumeKg = details.sumOf { it.totalVolumeKg },
            durationSeconds = details.sumOf { it.durationSeconds },
        )
    }

    /**
     * 某计划在指定日期**实际完成了什么**：从已完成的 workout 会话明细聚合。
     *
     * 计划名仍然用日历/排程里的名字（保持不变），但动作、组数一律取本次训练快照，
     * 因此训练中临时加的动作、删掉的动作、改过的组数都会如实反映在这里。
     * 没有当天完成会话时返回 null，调用方回落到计划处方。
     */
    private suspend fun loadCompletedPlanSummary(
        planId: Long,
        epochDay: Long,
    ): DayPlanDetailPayload? {
        val from = time.startOfDayEpochMs(epochDay)
        val to = time.startOfDayEpochMs(epochDay + 1)
        val sessions = workoutRepository.observeHistoryInRange(from, to).first()
            .filter {
                it.planId == planId &&
                    it.status == com.fitnesspro.core.model.SessionStatus.COMPLETED &&
                    it.deletedAt == null
            }
        if (sessions.isEmpty()) return null

        val details = sessions.mapNotNull { id ->
            runCatching { sessionManager.getSessionDetail(id.id) }.getOrNull()
        }
        val rows = details.flatMap { it.exercises }
            .groupBy { it.name }
            .map { (name, exercises) ->
                val completedSets = exercises.flatMap { ex ->
                    ex.sets.filter {
                        it.status == com.fitnesspro.core.model.SetStatus.COMPLETED &&
                            it.setType != com.fitnesspro.core.model.SetType.WARMUP
                    }
                }
                val reps = completedSets.mapNotNull { it.reps }.distinct().singleOrNull()
                DayPlanExerciseRow(
                    name = name,
                    targetSets = completedSets.size,
                    // 所有正式组次数一致时显示 "4 × 10"；否则只显示组数，避免误导
                    targetReps = reps?.toString(),
                    muscle = null,
                )
            }
            .filter { it.targetSets > 0 }
            .sortedByDescending { it.targetSets }
        return DayPlanDetailPayload(
            totalSets = rows.sumOf { it.targetSets },
            exerciseCount = rows.size,
            muscles = emptyList(),
            exercises = rows,
            isActual = true,
        )
    }

    /** 把"是否打开 + 已加载的详情"打包成单个流，给 5-arg combine 用 */
    private val daySummaryFlow: kotlinx.coroutines.flow.Flow<Pair<DaySummaryRequest?, DaySummaryDetails>> =
        _daySummaryBase.combine(_daySummaryDetails) { req, details -> req to details }

    private data class DayPlanDetailPayload(
        val totalSets: Int,
        val exerciseCount: Int,
        val muscles: List<com.fitnesspro.core.model.MuscleGroup>,
        val exercises: List<DayPlanExerciseRow>,
        val isActual: Boolean = false,
    )

    /**
     * 触发某一天的"训练计划小结"弹层。
     *
     * 关键点：先用 `weekPlans` 同步拿到当天的 `TodayPlanItem` 列表（planId + 名称 + 颜色），
     * 立即把骨架态推给 UI 让 sheet 弹起来；详情异步加载完成后自动填进 exercises 字段。
     */
    fun openDaySummary(weekday: Int) {
        val items = uiState.value.weekPlans[weekday].orEmpty()
        val today = time.todayEpochDay()
        val date = today + (weekday - uiState.value.todayWeekday)
        // 该日有自由训练完成时也允许打开（即使没有排程计划）
        val hasFreestyle = date in uiState.value.freestyleDays
        if (items.isEmpty() && !hasFreestyle) return  // 既没排程也没练过的天直接忽略
        _daySummaryBase.value = DaySummaryRequest(weekday, date, items)
    }

    /** 关闭小结面板 */
    fun dismissDaySummary() {
        _daySummaryBase.value = null
    }

    /** 本周一（ISO）的 epochDay：周内任何一天进入页面，总览都是同一周 */
    private val weekStartEpochDay: Long
        get() = run {
            val today = time.todayEpochDay()
            val weekday = LocalDate.ofEpochDay(today).dayOfWeek.value
            today - (weekday - 1)
        }

    /** 排序跟随用户设置（与首页一致） */
    private val planCards = settings.settings.flatMapLatest {
        planRepository.observePlanCards(it.planSortOrder, query = "")
    }

    /** 当天已完成训练按计划聚合（observeActiveSessions 所在仓库），随训练完成实时刷新 */
    private val completedByPlan =
        workoutRepository.observeCompletedByPlanOnDay(time.todayEpochDay())
            .map { list -> list.associateBy { it.planId } }

    /** 本周内已完成训练：planId → 完成日（epochDay）集合，用于周视图/小结的"已完成"标识 */
    private val completedPlanDays =
        workoutRepository.observeCompletedPlanDaysInRange(weekStartEpochDay, weekStartEpochDay + 6)

    /** 本周内自由训练（空手开练）的完成日集合：小结弹层展示"自由训练 · 已完成"条目 */
    private val freestyleCompletedDays =
        workoutRepository.observeFreestyleStartsInRange(weekStartEpochDay, weekStartEpochDay + 6)
            .map { starts -> starts.map { time.epochMsToEpochDay(it) }.toSet() }

    /** 当天自由训练（空手开练）的完成聚合：与计划完成块同权展示 */
    private val freestyleCompleted =
        workoutRepository.observeFreestyleCompletedOnDay(time.todayEpochDay())

    /** 本周日历绑定（一天可绑多个）。挂在 settings 流上：跨周/换周时会随任意设置变化重建观察区间 */
    private val calendarPlans = settings.settings.flatMapLatest {
        scheduleRepository.observeRange(weekStartEpochDay, weekStartEpochDay + 6)
    }

    private data class CalendarData(
        val calendar: List<com.fitnesspro.core.domain.repository.ScheduledPlan>,
        val completed: Map<Long, CompletedSessionSummary>,
        val completedDays: Map<Long, Set<Long>>,
        val freestyle: CompletedSessionSummary?,
        val freestyleDays: Set<Long>,
    )

    /** 日历绑定与完成状态打包：combine 参数上限 5，多个同源流先合并 */
    private val calendarData = combine(
        calendarPlans, completedByPlan, completedPlanDays, freestyleCompleted, freestyleCompletedDays,
    ) { calendar, completed, completedDays, freestyle, freestyleDays ->
        CalendarData(calendar, completed, completedDays, freestyle, freestyleDays)
    }

    val uiState: StateFlow<TodayUiState> = combine(
        planCards,
        calendarData,
        workoutRepository.observeActiveSessions(),
        starting,
        daySummaryFlow,
    ) { cards, data, active, isStarting, daySummary ->
        val (summaryReq, details) = daySummary

        val today = time.todayEpochDay()
        val todayWeekday = LocalDate.ofEpochDay(today).dayOfWeek.value
        val cardById = cards.associateBy { it.id }

        fun itemsFor(epochDay: Long): List<TodayPlanItem> {
            val weekday = LocalDate.ofEpochDay(epochDay).dayOfWeek.value
            // 循环排程：每周几固定出现；日历绑定：仅当天出现。同一计划两者都中时按日历标记。
            val cycle = cards.filter { weekday in it.scheduledDays }
            val bound = data.calendar.filter { it.epochDay == epochDay }
            val merged = buildList {
                cycle.forEach { add(TodayPlanItem(it.id, it.name, it.colorHex, fromCalendar = false)) }
                bound.forEach { bound ->
                    if (none { it.planId == bound.planId }) {
                        add(TodayPlanItem(bound.planId, bound.planName, bound.colorHex, fromCalendar = true))
                    }
                }
            }
            return merged
        }

        val weekPlans = (0L..6L).associate { offset ->
            val epochDay = weekStartEpochDay + offset
            LocalDate.ofEpochDay(epochDay).dayOfWeek.value to itemsFor(epochDay)
        }

        val daySummaryUi = summaryReq?.let { req ->
            val date = time.todayEpochDay() + (req.weekday - todayWeekday)
            DayPlanSummary(
                weekday = req.weekday,
                weekdayLabel = WEEKDAY_LABELS[req.weekday - 1],
                dateLabel = dateLabel(date),
                freestyleDone = date in data.freestyleDays,
                freestyle = details.freestyle,
                plans = req.items.map { item ->
                    val payload = details.plans[item.planId]
                    DayPlanSummaryItem(
                        planId = item.planId,
                        name = item.name,
                        colorHex = item.colorHex,
                        totalSets = payload?.totalSets ?: 0,
                        exerciseCount = payload?.exerciseCount ?: 0,
                        muscles = payload?.muscles.orEmpty(),
                        exercises = payload?.exercises.orEmpty(),
                        completed = date in data.completedDays[item.planId].orEmpty(),
                        isActual = payload?.isActual == true,
                    )
                },
            )
        }
        val isDaySummaryLoading = summaryReq != null && !details.loaded

        TodayUiState(
            isLoading = false,
            activeSessions = active,
            todayPlans = weekPlans[todayWeekday].orEmpty(),
            weekPlans = weekPlans,
            todayWeekday = todayWeekday,
            isStarting = isStarting,
            planCount = cardById.size,
            completedToday = data.completed,
            completedDays = data.completedDays,
            completedFreestyle = data.freestyle,
            freestyleDays = data.freestyleDays,
            todayEpochDay = today,
            daySummary = daySummaryUi,
            isDaySummaryLoading = isDaySummaryLoading,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodayUiState())

    /**
     * 直接开练。
     * @param planId null = 自由训练（不按计划，训练页里想练什么加什么）
     */
    fun startWorkout(planId: Long?, onStarted: (Long) -> Unit) {
        if (starting.value) return
        viewModelScope.launch {
            starting.value = true
            val outcome = sessionManager.startWorkout(planId = planId)
            starting.value = false
            outcome.getOrNull()?.let(onStarted)
                ?: run { messageRes.value = R.string.today_start_failed }
        }
    }

    fun consumeMessage() = messageRes.update { null }
}

/** 周一~周日的中文缩写（与"训练日 chips"复用） */
private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** epochDay → "10月14日 周三" */
private fun dateLabel(epochDay: Long): String {
    val date = LocalDate.ofEpochDay(epochDay)
    return "${date.monthValue}月${date.dayOfMonth}日 ${WEEKDAY_LABELS[date.dayOfWeek.value - 1]}"
}

/**
 * 「训练」tab = 今日训练页：今天练什么直接开炼，
 * 计划与动作的配置收进右上角「训练库」—— 管理与执行分离。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    onWorkoutStarted: (Long) -> Unit,
    onOpenActiveWorkout: (Long) -> Unit,
    onOpenPlan: (Long) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenSettings: () -> Unit,
    /** 打开独立的有氧采集页 */
    onOpenCardio: () -> Unit = {},
    viewModel: TodayViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val messageRes = viewModel.messageRes.collectAsStateWithLifecycle().value
    val context = LocalContext.current

    // LaunchedEffect 不是 @Composable 上下文，不能在里面调 stringResource —— 用 context.getString
    LaunchedEffect(messageRes) {
        messageRes?.let {
            snackbarHostState.showSnackbar(context.getString(it))
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            FitnessTopAppBar(
                title = { Text(stringResource(R.string.today_title)) },
                actions = {
                    // 训练库入口：计划/动作的配置管理都在里面
                    IconButton(onClick = onOpenLibrary) {
                        Icon(
                            Icons.Filled.FitnessCenter,
                            contentDescription = stringResource(R.string.today_open_library),
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = stringResource(
                                com.fitnesspro.core.designsystem.R.string.common_settings,
                            ),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (state.isLoading) {
            LoadingState(Modifier.fillMaxSize().padding(padding))
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                start = FitnessTheme.spacing.m,
                end = FitnessTheme.spacing.m,
                top = FitnessTheme.spacing.s,
                bottom = FitnessTheme.spacing.l + FitnessTheme.layout.bottomBarInset,
            ),
            verticalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s),
        ) {
            // 进行中的训练永远置顶：恢复/继续比新开重要
            items(state.activeSessions.size, key = { "active-${state.activeSessions[it].id}" }) { index ->
                val session = state.activeSessions[index]
                SoftCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    onClick = { onOpenActiveWorkout(session.id) },
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(FitnessTheme.spacing.s))
                        Column(Modifier.weight(1f)) {
                            Text(
                                session.planName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(R.string.today_active_sets, session.completedSets),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            stringResource(R.string.today_continue),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            item(key = "today-header") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            stringResource(R.string.today_plans_header),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            todayLabel(java.time.LocalDate.now()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.todayPlans.isEmpty() && state.completedFreestyle == null) {
                item(key = "today-empty") {
                    SoftCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(FitnessTheme.spacing.m)) {
                            Text(
                                stringResource(R.string.today_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(FitnessTheme.spacing.xs))
                            Text(
                                stringResource(R.string.today_empty_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(state.todayPlans.size, key = { "plan-${state.todayPlans[it].planId}" }) { index ->
                    val item = state.todayPlans[index]
                    TodayPlanRow(
                        item = item,
                        isStarting = state.isStarting,
                        completed = state.completedToday[item.planId],
                        onStart = { viewModel.startWorkout(item.planId, onWorkoutStarted) },
                        onOpen = { onOpenPlan(item.planId) },
                    )
                }
            }

            // 自由训练（空手开练）完成块：与计划完成块同权展示
            state.completedFreestyle?.let { done ->
                item(key = "freestyle-completed") {
                    FreestyleCompletedCard(done = done)
                }
            }

            item(key = "freestyle") {
                Button(
                    onClick = { viewModel.startWorkout(planId = null, onStarted = onWorkoutStarted) },
                    enabled = !state.isStarting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(FitnessTheme.spacing.xs))
                    Text(stringResource(R.string.today_freestyle))
                }
            }

            item(key = "week-header") {
                Column(Modifier.padding(top = FitnessTheme.spacing.s)) {
                    Text(
                        stringResource(R.string.today_week_header),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    // 一周里还有 3 个全休日：把处方里的恢复安排也写清楚，
                    // 免得周视图空白列被误读成"排程没导入"
                    Text(
                        stringResource(R.string.today_week_rest_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item(key = "week") {
                SoftCard(modifier = Modifier.fillMaxWidth()) {
                    WeekOverview(
                        weekPlans = state.weekPlans,
                        todayWeekday = state.todayWeekday,
                        todayEpochDay = state.todayEpochDay,
                        completedDays = state.completedDays,
                        // 排程之外的自由训练也要出现在本周视图里，用玫红与计划色区分
                        freestyleDays = state.freestyleDays,
                        onOpenPlan = onOpenPlan,
                        onDayClick = { weekday -> viewModel.openDaySummary(weekday) },
                    )
                }
            }

            item(key = "calendar-entry") {
                SoftCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenSchedule,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.today_calendar_entry),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.today_calendar_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "›",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 有氧入口就放在日历（本周排程 + 训练日历）下方，跟排程紧挨着：
            // 用户看今天练什么时顺手就能开一段跑步/骑行，不用再进训练执行页翻列表。
            item(key = "cardio-entry") {
                CardioEntryCard(
                    snapshotFlow = viewModel.cardioSnapshot,
                    onOpen = onOpenCardio,
                )
            }
        }
    }

    // 周视图点击展开的训练计划小结 —— 放在 Scaffold 外层，与 LazyColumn 同级
    state.daySummary?.let { summary ->
        DayPlanSummarySheet(
            summary = summary,
            isLoading = state.isDaySummaryLoading,
            isStarting = state.isStarting,
            onDismiss = { viewModel.dismissDaySummary() },
            onStart = { planId ->
                viewModel.startWorkout(planId, onWorkoutStarted)
                viewModel.dismissDaySummary()
            },
            onOpenPlan = { planId ->
                viewModel.dismissDaySummary()
                onOpenPlan(planId)
            },
        )
    }
}

/** "完成训练"状态块的强调色：取活泼绿（VIVID_GREEN）主色 */
private val CompletedGreen = Color(0xFF34D399)

/** 自由训练（空手开练）完成卡：与计划完成块同权展示（绿色强调 + 本次训练数据） */
@Composable
private fun FreestyleCompletedCard(done: CompletedSessionSummary) {
    SoftCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .padding(start = FitnessTheme.spacing.s, top = FitnessTheme.spacing.m, bottom = FitnessTheme.spacing.m)
                        .size(width = 5.dp, height = 44.dp)
                        .background(CompletedGreen, RoundedCornerShape(3.dp)),
                )
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.today_freestyle_completed_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.today_freestyle_completed_source),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(FitnessTheme.spacing.s))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FitnessTheme.spacing.s)
                    .background(CompletedGreen.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .padding(horizontal = FitnessTheme.spacing.s, vertical = FitnessTheme.spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("👊", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.today_completed_banner),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = CompletedGreen.copy(alpha = 0.9f),
                    )
                    Text(
                        stringResource(
                            R.string.today_completed_detail,
                            done.totalSets,
                            formatVolume(done.totalVolumeKg),
                            done.totalDurationSeconds / 60,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("👍", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(FitnessTheme.spacing.s))
        }
    }
}

/** 今天要练的一行：身份色条 + 名称 + 来源标记 + 开始按钮；当天已练完则展示绿色"完成训练"详情块 */
@Composable
private fun TodayPlanRow(
    item: TodayPlanItem,
    isStarting: Boolean,
    completed: CompletedSessionSummary?,
    onStart: () -> Unit,
    onOpen: () -> Unit,
) {
    SoftCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
        onClick = onOpen,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .padding(start = FitnessTheme.spacing.s, top = FitnessTheme.spacing.m, bottom = FitnessTheme.spacing.m)
                        .size(width = 5.dp, height = 44.dp)
                        .background(
                            if (completed != null) CompletedGreen else stripeColor(item.colorHex),
                            RoundedCornerShape(3.dp),
                        ),
                )
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(
                            if (item.fromCalendar) R.string.today_from_calendar else R.string.today_from_weekly,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (completed == null) {
                    Spacer(Modifier.width(FitnessTheme.spacing.s))
                    Button(
                        onClick = onStart,
                        enabled = !isStarting,
                        contentPadding = PaddingValues(horizontal = FitnessTheme.spacing.m, vertical = FitnessTheme.spacing.xs),
                    ) {
                        Text(stringResource(R.string.today_start))
                    }
                    Spacer(Modifier.width(FitnessTheme.spacing.s))
                }
            }
            // 训练详情块：当天已完成 → 绿色强调横幅 + 本次训练数据
            completed?.let { done ->
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FitnessTheme.spacing.s)
                        .background(CompletedGreen.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                        .padding(horizontal = FitnessTheme.spacing.s, vertical = FitnessTheme.spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("👊", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(FitnessTheme.spacing.s))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.today_completed_banner),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = CompletedGreen.copy(alpha = 0.9f),
                        )
                        Text(
                            stringResource(
                                R.string.today_completed_detail,
                                done.totalSets,
                                formatVolume(done.totalVolumeKg),
                                done.totalDurationSeconds / 60,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("👍", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(FitnessTheme.spacing.s))
            }
        }
    }
}

/** 容量显示：整数不带小数位，其余保留 1 位 */
private fun formatVolume(volumeKg: Double): String =
    if (volumeKg % 1.0 == 0.0) "%.0f".format(volumeKg) else "%.1f".format(volumeKg)

/** 本周总览：七列，每列显示当天计划（缩写 chip），今天高亮；当天计划已全部/部分完成 → 色条变绿 */
@Composable
private fun WeekOverview(
    weekPlans: Map<Int, List<TodayPlanItem>>,
    todayWeekday: Int,
    todayEpochDay: Long,
    completedDays: Map<Long, Set<Long>>,
    freestyleDays: Set<Long> = emptySet(),
    onOpenPlan: (Long) -> Unit,
    onDayClick: (Int) -> Unit,
) {
    val labels = listOf("一", "二", "三", "四", "五", "六", "日")
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs),
    ) {
        labels.forEachIndexed { index, label ->
            val weekday = index + 1
            val plans = weekPlans[weekday].orEmpty()
            val isToday = weekday == todayWeekday
            // 该列对应日期：计划的完成状态与"排程外自由训练"都按日期归属
            val epochDay = todayEpochDay + (weekday - todayWeekday)
            val dayCompleted = plans.any { epochDay in completedDays[it.planId].orEmpty() }
            val hasFreestyle = epochDay in freestyleDays
            // 自由训练也算"这天练过"：列可点击，点开能看到玫红色的自由训练条目
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = plans.isNotEmpty() || hasFreestyle) { onDayClick(weekday) }
                    .padding(vertical = FitnessTheme.spacing.xs),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(
                            if (isToday) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                        color = if (isToday) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(FitnessTheme.spacing.xs))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs),
                ) {
                    plans.forEach { plan ->
                        val planCompleted = epochDay in completedDays[plan.planId].orEmpty()
                        Box(
                            Modifier
                                .size(width = 24.dp, height = 8.dp)
                                .background(
                                    if (planCompleted) CompletedGreen else stripeColor(plan.colorHex),
                                    RoundedCornerShape(4.dp),
                                ),
                        )
                    }
                    // 排程之外的自由训练：单独一根玫红条，表示"这天练过，但不属于任何计划"
                    if (hasFreestyle) {
                        Box(
                            Modifier
                                .size(width = 24.dp, height = 8.dp)
                                .background(FitnessTheme.colors.freestyleAccent, RoundedCornerShape(4.dp)),
                        )
                    }
                    // 预置计划里周三/周五/周日是全休日：没有排程就显式标"休"，
                    // 而不是留一片空白让人以为排程丢了。
                    if (plans.isEmpty() && !hasFreestyle && !dayCompleted) {
                        val restHint = stringResource(R.string.today_week_rest_hint)
                        Text(
                            text = stringResource(R.string.today_week_rest),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.clearAndSetSemantics { contentDescription = restHint },
                        )
                    }
                }
            }
        }
    }
}

/** PlanCard 的 colorHex → Color；无色时回退到第一个强调色（与计划列表同一策略的轻量版） */
@Composable
private fun stripeColor(colorHex: String?): Color {
    val accents = FitnessTheme.layout.accents
    val fallback = accents.firstOrNull() ?: MaterialTheme.colorScheme.primary
    if (colorHex.isNullOrBlank()) return fallback
    return runCatching {
        val value = colorHex.removePrefix("#").toLong(16)
        Color(0xFF000000 or value)
    }.getOrDefault(fallback)
}

/** 顶栏/标题下的日期副标题：10月12日 周一（与"周视图小结"复用 WEEKDAY_LABELS） */
private fun todayLabel(date: LocalDate): String = dateLabel(date.toEpochDay())

// ---------------------------------------------------------------------------
// 周视图点击展开的训练计划小结面板
// ---------------------------------------------------------------------------

/**
 * 周视图"某一天的训练计划小结"弹层。
 *
 * 设计：使用 Material3 ModalBottomSheet，半屏高，标题显示日期，
 * 主体按"计划卡 + 目标肌群 chips + 动作列表"逐张展示。
 * 加载详情时整列给个 CircularProgressIndicator 兜底，避免空等。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPlanSummarySheet(
    summary: DayPlanSummary,
    isLoading: Boolean,
    isStarting: Boolean,
    onDismiss: () -> Unit,
    onStart: (Long) -> Unit,
    onOpenPlan: (Long) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FitnessTheme.spacing.m)
                .padding(bottom = FitnessTheme.spacing.l),
        ) {
            // 标题：周X · 训练计划
            Text(
                text = stringResource(R.string.today_day_summary_title, summary.weekdayLabel),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary.dateLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isLoading) {
                Spacer(Modifier.height(FitnessTheme.spacing.m))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = FitnessTheme.spacing.l),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.CircularProgressIndicator()
                }
            } else {
                // 多个计划绑在同一天时内容远超一屏：列表区独立滚动，「周X · 训练计划」
                // 的抬头固定不动 —— 用户手动下滑/返回关闭弹层，而不是把标题滚没。
                // weight(1f, fill = false)：占满剩余高度但不强行撑满，
                // 内容不足一屏时弹层仍按内容高度收缩。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                Spacer(Modifier.height(FitnessTheme.spacing.m))
                summary.plans.forEachIndexed { index, plan ->
                    if (index > 0) Spacer(Modifier.height(FitnessTheme.spacing.m))
                    DayPlanCard(
                        plan = plan,
                        isStarting = isStarting,
                        onStart = { onStart(plan.planId) },
                        onOpen = { onOpenPlan(plan.planId) },
                    )
                }
                // 当天有已完成的自由训练（空手开练）→ 展示实际完成的动作与组数。
                // 数据来自历史会话明细而不是计划处方，所以这里没有"开始/查看计划"按钮。
                val freestyle = summary.freestyle
                if (summary.freestyleDone || freestyle != null) {
                    Spacer(Modifier.height(FitnessTheme.spacing.m))
                    SoftCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = FitnessTheme.spacing.s,
                                        end = FitnessTheme.spacing.s,
                                        top = FitnessTheme.spacing.m,
                                        bottom = FitnessTheme.spacing.s,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(width = 5.dp, height = 36.dp)
                                        .background(CompletedGreen, RoundedCornerShape(3.dp)),
                                )
                                Spacer(Modifier.width(FitnessTheme.spacing.s))
                                Text(
                                    text = stringResource(R.string.today_freestyle_completed_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(R.string.today_day_summary_completed),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = CompletedGreen,
                                )
                            }
                            if (freestyle != null) {
                                Text(
                                    text = stringResource(
                                        R.string.today_freestyle_summary,
                                        freestyle.exerciseCount,
                                        freestyle.totalSets,
                                        formatVolume(freestyle.volumeKg),
                                        freestyle.durationSeconds / 60,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = FitnessTheme.spacing.s),
                                )
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = FitnessTheme.spacing.s),
                                ) {
                                    freestyle.exercises.forEachIndexed { i, ex ->
                                        if (i > 0) {
                                            androidx.compose.material3.HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant
                                                    .copy(alpha = 0.4f),
                                            )
                                        }
                                        DayPlanExerciseRow(row = ex)
                                    }
                                }
                                Spacer(Modifier.height(FitnessTheme.spacing.s))
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

/** 小结里的单张计划卡：色条 + 名称 + 顶部肌群 chips + 动作列表 + 底部双按钮 */
@Composable
private fun DayPlanCard(
    plan: DayPlanSummaryItem,
    isStarting: Boolean,
    onStart: () -> Unit,
    onOpen: () -> Unit,
) {
    SoftCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth()) {
            // 顶：色条 + 计划名 + 副信息
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = FitnessTheme.spacing.s, end = FitnessTheme.spacing.s,
                        top = FitnessTheme.spacing.m, bottom = FitnessTheme.spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(width = 5.dp, height = 36.dp)
                        .background(
                            if (plan.completed) CompletedGreen else stripeColor(plan.colorHex),
                            RoundedCornerShape(3.dp),
                        ),
                )
                Spacer(Modifier.width(FitnessTheme.spacing.s))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            plan.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        // 当天已完成 → 绿色"已完成"标注
                        if (plan.completed) {
                            Spacer(Modifier.width(FitnessTheme.spacing.xs))
                            Text(
                                text = stringResource(R.string.today_day_summary_completed),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = CompletedGreen,
                                modifier = Modifier
                                    .background(CompletedGreen.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        // 已完成的卡展示的是实际执行明细（含临时增删改），明确标注避免误读为原计划
                        if (plan.isActual) {
                            Spacer(Modifier.width(FitnessTheme.spacing.xs))
                            Text(
                                text = stringResource(R.string.today_day_summary_actual),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        MaterialTheme.colorScheme.surfaceVariant,
                                        RoundedCornerShape(6.dp),
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = if (plan.exerciseCount > 0) {
                            stringResource(
                                R.string.today_day_summary_meta,
                                plan.exerciseCount,
                                plan.totalSets,
                            )
                        } else {
                            // 还没加载完时，给个"加载中"提示，避免显示 0
                            stringResource(R.string.today_day_summary_loading)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 肌群 chips：一行内排列，超出换行
            if (plan.muscles.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FitnessTheme.spacing.s),
                    horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.xs),
                ) {
                    plan.muscles.forEach { muscle ->
                        MuscleChip(muscle = muscle)
                    }
                }
            }

            // 动作列表
            if (plan.exercises.isNotEmpty()) {
                Spacer(Modifier.height(FitnessTheme.spacing.s))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FitnessTheme.spacing.s),
                ) {
                    plan.exercises.forEachIndexed { i, ex ->
                        if (i > 0) {
                            androidx.compose.material3.HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                        DayPlanExerciseRow(row = ex)
                    }
                }
            }

            // 底部双按钮
            Spacer(Modifier.height(FitnessTheme.spacing.s))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FitnessTheme.spacing.s, vertical = FitnessTheme.spacing.s),
                horizontalArrangement = Arrangement.spacedBy(FitnessTheme.spacing.s),
            ) {
                FilledTonalButton(
                    onClick = onOpen,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = FitnessTheme.spacing.xs),
                ) {
                    Text(stringResource(R.string.today_day_summary_open))
                }
                Button(
                    onClick = onStart,
                    enabled = !isStarting,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = FitnessTheme.spacing.xs),
                ) {
                    Text(stringResource(R.string.today_start))
                }
            }
        }
    }
}

/** 单个动作行：名称 + 组数×次数 + 肌群标签 */
@Composable
private fun DayPlanExerciseRow(row: DayPlanExerciseRow) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = FitnessTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = row.name,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(FitnessTheme.spacing.s))
        Text(
            text = if (row.targetReps.isNullOrBlank()) {
                "${row.targetSets} 组"
            } else {
                "${row.targetSets} × ${row.targetReps}"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        row.muscle?.let {
            Spacer(Modifier.width(FitnessTheme.spacing.s))
            MuscleChip(muscle = it, compact = true)
        }
    }
}

/** 目标肌群 chip：跟随 designsystem 主题色（CHEST 橙色、BACK 蓝、SHOULDERS 紫 等） */
@Composable
private fun MuscleChip(
    muscle: com.fitnesspro.core.model.MuscleGroup,
    compact: Boolean = false,
) {
    val (bg, fg) = muscleChipColors(muscle)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(muscle.labelRes()),
            style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            color = fg,
        )
    }
}

/** 肌群色：复用 designsystem 的肌肉色阶，但取"最浅"档位当 chip 底色 */
@Composable
private fun muscleChipColors(muscle: com.fitnesspro.core.model.MuscleGroup): Pair<Color, Color> {
    val color = com.fitnesspro.core.designsystem.theme.muscleColor(muscle)
    val bg = color.copy(alpha = 0.18f)
    val fg = color
    return bg to fg
}

/**
 * 日历下方的有氧入口。
 *
 * 位置刻意跟「本周排程 / 训练日历」紧挨着：看今天练什么的时候顺手就能开一段
 * 跑步或骑行，不用先进训练执行页再翻到列表底部。点进去是独立全屏采集页，
 * 结束时自成一条训练记录（没有已开始的会话时由页面自己创建并收尾）。
 *
 * 快照订阅放在卡片内部：前台服务每秒推一次数据，若在页面顶层 collect 会让
 * 整张今日页每秒重组。
 */
@Composable
private fun CardioEntryCard(
    snapshotFlow: StateFlow<CardioSnapshot>,
    onOpen: () -> Unit,
) {
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    SoftCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpen,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(FitnessTheme.spacing.s))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.today_cardio_entry),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.today_cardio_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (snapshot.isTracking) {
                    Text(
                        stringResource(
                            R.string.today_cardio_recording,
                            "%.2f".format(snapshot.distanceMeters / 1000.0),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                "›",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
