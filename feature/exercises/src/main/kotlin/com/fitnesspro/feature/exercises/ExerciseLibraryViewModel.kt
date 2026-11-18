package com.fitnesspro.feature.exercises

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fitnesspro.core.domain.repository.ExerciseBestRecord
import com.fitnesspro.core.domain.repository.ExerciseRepository
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.repository.WorkoutRepository
import com.fitnesspro.core.model.Exercise
import com.fitnesspro.core.model.ExerciseFilter
import com.fitnesspro.core.model.ExerciseTaxonomy
import com.fitnesspro.core.model.MajorGroup
import com.fitnesspro.core.model.MuscleGroup
import com.fitnesspro.core.model.WeightUnit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExerciseLibraryUiState(
    val isLoading: Boolean = true,
    val tab: ExerciseTab = ExerciseTab.ALL,
    val query: String = "",
    /** 选中的大肌群/类别（v2 分类体系第一层） */
    val majorGroup: MajorGroup? = null,
    /** 选中的细分肌群（第二层，须属于 majorGroup） */
    val subGroup: String? = null,
    /** 「有氧」快捷筛选：只看距离+时长类动作（跑步/散步/骑行等） */
    val cardioOnly: Boolean = false,
    val exercises: List<Exercise> = emptyList(),
    /** 各动作的历史最佳记录（key = 动作定义 id）：力量看重量、跑步看距离 */
    val bestRecords: Map<Long, ExerciseBestRecord> = emptyMap(),
    /** 最佳记录要按用户单位显示，不能写死 kg */
    val weightUnit: WeightUnit = WeightUnit.KG,
)

@HiltViewModel
class ExerciseLibraryViewModel @Inject constructor(
    private val exerciseRepository: ExerciseRepository,
    private val workoutRepository: WorkoutRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** 查询条件的单一来源。Tab / 搜索 / 分类筛选都只是往这里写字段。 */
    private data class Query(
        val tab: ExerciseTab = ExerciseTab.ALL,
        val text: String = "",
        val majorGroup: MajorGroup? = null,
        val subGroup: String? = null,
        val cardioOnly: Boolean = false,
    )

    private val query = MutableStateFlow(Query())

    val uiState: StateFlow<ExerciseLibraryUiState> = query
        .flatMapLatest { q ->
            val filter = q.toFilter()
            // "最近使用"走独立查询（按 usageCount / lastUsedAt 排序），
            // 其余分组复用同一个筛选接口，只是标志位不同
            val source = if (q.tab == ExerciseTab.RECENT) {
                exerciseRepository.observeRecentlyUsed(limit = 50)
            } else {
                exerciseRepository.observeFiltered(filter)
            }
            combine(
                source,
                workoutRepository.observeBestRecordsByExercise(),
                settings.settings,
            ) { list, best, userSettings ->
                ExerciseLibraryUiState(
                    isLoading = false,
                    tab = q.tab,
                    query = q.text,
                    majorGroup = q.majorGroup,
                    subGroup = q.subGroup,
                    cardioOnly = q.cardioOnly,
                    exercises = list,
                    bestRecords = best,
                    weightUnit = userSettings.weightUnit,
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ExerciseLibraryUiState(),
        )

    private fun Query.toFilter(): ExerciseFilter = ExerciseFilter(
        query = text,
        majorGroup = majorGroup,
        subGroup = subGroup,
        // 「有氧」筛选按 primaryMuscle = CARDIO 精确命中 9 个内置有氧动作。
        // 不能再按 type 筛：跳绳是「次数 × 时长」、划船机/游泳是「仅时长」，
        // 而 TIME 里还有平板支撑、卷腹这类核心动作，按 type 会把它们混进有氧。
        muscle = if (cardioOnly) MuscleGroup.CARDIO else null,
        favoritesOnly = tab == ExerciseTab.FAVORITES,
        customOnly = tab == ExerciseTab.CUSTOM,
    )

    /** 有氧与肌群筛选互斥：同时生效只会筛出空列表，对用户就是「点了没反应」 */
    fun onCardioOnlyChange(enabled: Boolean) {
        query.value = query.value.copy(
            cardioOnly = enabled,
            majorGroup = if (enabled) null else query.value.majorGroup,
            subGroup = if (enabled) null else query.value.subGroup,
        )
    }

    fun selectTab(tab: ExerciseTab) {
        query.value = query.value.copy(tab = tab)
    }

    fun onQueryChange(text: String) {
        query.value = query.value.copy(text = text)
    }

    /**
     * 选择大肌群：切换到别的大肌群时清掉不属于它的细分筛选；
     * 再点一次同一大肌群 = 取消（细分随之清除）。
     */
    fun onMajorGroupChange(major: MajorGroup?) {
        val current = query.value
        if (current.majorGroup == major) {
            query.value = current.copy(majorGroup = null, subGroup = null)
        } else {
            query.value = current.copy(
                majorGroup = major,
                subGroup = null,
                cardioOnly = false,
            )
        }
    }

    fun onSubGroupChange(sub: String?) {
        query.value = query.value.copy(subGroup = sub)
    }

    fun toggleFavorite(exercise: Exercise) {
        viewModelScope.launch {
            exerciseRepository.setFavorite(exercise.id, !exercise.isFavorite)
        }
    }

    /** 自定义排序：上移/下移一位 */
    fun moveExercise(id: Long, delta: Int) {
        viewModelScope.launch { exerciseRepository.moveExercise(id, delta) }
    }

    /** 删除 = 移入回收站（30 天可恢复），与计划/历史删除语义一致 */
    fun moveToTrash(id: Long) {
        viewModelScope.launch {
            exerciseRepository.moveToTrash(id)
        }
    }
}
