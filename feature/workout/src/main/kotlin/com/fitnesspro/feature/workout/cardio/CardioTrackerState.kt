package com.fitnesspro.feature.workout.cardio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 有氧采集的实时数据总线。
 *
 * 前台服务与训练页是两个不同的生命周期（用户可能切到别的页面、息屏），
 * 用 Application 级单例的 StateFlow 做唯一数据源：
 *  - 服务被重建 / 页面被重组，都能立刻拿到当前距离与速度，不会归零；
 *  - 「完成这组」时 ViewModel 直接读最后的快照写入数据库，不依赖服务还活着。
 */
@Singleton
class CardioTrackerState @Inject constructor() {
    private val _snapshot = MutableStateFlow(CardioSnapshot())
    val snapshot: StateFlow<CardioSnapshot> = _snapshot.asStateFlow()

    fun update(value: CardioSnapshot) {
        _snapshot.value = value
    }

    fun stop() {
        _snapshot.value = CardioSnapshot()
    }
}
