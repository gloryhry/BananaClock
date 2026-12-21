package com.bananaclock.app.feature.achievement

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bananaclock.app.data.local.dao.AchievementDao
import com.bananaclock.app.data.local.dao.FocusRecordDao
import com.bananaclock.app.data.local.dao.SleepCheckinDao
import com.bananaclock.app.data.local.dao.TodoItemDao
import com.bananaclock.app.data.local.entity.AchievementUnlockEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AchievementViewModel @Inject constructor(
    focusDao: FocusRecordDao,
    sleepDao: SleepCheckinDao,
    todoDao: TodoItemDao,
    private val achievementDao: AchievementDao,
) : ViewModel() {
    val progress = combine(focusDao.observeAll(), sleepDao.observeAll(), todoDao.observeAll(), achievementDao.observeAll()) { focus, sleep, todos, unlocked ->
        val focusDays = focus.map { it.focusDayEpochDay }.distinct().sortedDescending()
        var streak = 0L
        if (focusDays.isNotEmpty()) {
            var expected = focusDays.first()
            for (day in focusDays) { if (day != expected) break; streak++; expected-- }
        }
        val dailyMax = focus.groupBy { it.focusDayEpochDay }.values.maxOfOrNull { records -> records.sumOf { it.actualDurationSec } / 60 } ?: 0L
        val zeroBreak = focus.sortedByDescending { it.endTimeMillis }.takeWhile { it.status == "COMPLETED" }.size.toLong()
        val metrics = AchievementMetrics(
            totalMinutes = focus.sumOf { it.actualDurationSec } / 60,
            streakDays = streak,
            maxDailyMinutes = dailyMax,
            wakeCheckins = sleep.count { it.type == "WAKE" }.toLong(),
            sleepCheckins = sleep.count { it.type == "SLEEP" }.toLong(),
            completedWithoutInterruptionInARow = zeroBreak,
            habitStreak = todos.filter { it.type == "HABIT" }.maxOfOrNull { it.streakCount }?.toLong() ?: 0L,
            strictFocusSessions = focus.count { it.isStrictMode }.toLong(),
        )
        val persisted = unlocked.associate { it.badgeId to it.unlockedAtMillis }
        AchievementEvaluator.evaluate(metrics, focus.size.toLong(), persisted)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AchievementEvaluator.evaluate(AchievementMetrics(), 0))

    init {
        viewModelScope.launch {
            progress.collect { items ->
                items.filter { it.unlocked && it.unlockedAtMillis == null }.forEach { item ->
                    achievementDao.upsert(AchievementUnlockEntity(id = item.definition.id, badgeId = item.definition.id, unlockedAtMillis = System.currentTimeMillis(), progressValue = item.current, targetValue = item.definition.target))
                }
            }
        }
    }
}
