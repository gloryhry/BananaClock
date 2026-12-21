package com.bananaclock.app.feature.plan

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bananaclock.app.data.local.dao.FuturePlanDao
import com.bananaclock.app.data.local.dao.SleepCheckinDao
import com.bananaclock.app.data.local.entity.FuturePlanEntity
import com.bananaclock.app.data.local.entity.SleepCheckinEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.widget.WidgetRefreshHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val COUNTDOWN = "COUNTDOWN"
internal const val LETTER = "LETTER"
internal const val WAKE = "WAKE"
internal const val SLEEP = "SLEEP"

@HiltViewModel
class PlanViewModel @Inject constructor(
    private val plans: FuturePlanDao,
    private val sleep: SleepCheckinDao,
    private val preferences: UserPreferencesDataStore,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val writes = Mutex()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    fun clearError() { _error.value = null }

    // A calendar date, not the configurable focus-day cutoff. Recheck on resume and zone changes.
    val today = flow {
        while (true) {
            val now = ZonedDateTime.now()
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            emit(now.toLocalDate().toEpochDay())
            delay(Duration.between(now, midnight).toMillis().coerceIn(1L, 60_000L))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), LocalDate.now().toEpochDay())

    val planItems = combine(plans.observeAll(), today) { entries, day ->
        entries.map { entry ->
            // Even a due envelope has no preview. Only a persisted opening releases its body.
            if (entry.entryType == LETTER && (entry.openedAtMillis == null || entry.targetEpochDay > day)) {
                entry.copy(letterContent = "", note = "")
            } else entry
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val checkins = sleep.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings = preferences.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())

    private fun write(onSaved: (() -> Unit)? = null, block: suspend () -> Unit) = viewModelScope.launch {
        if (onSaved != null && !_saving.compareAndSet(false, true)) return@launch
        try {
            writes.withLock { block() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _error.value = "保存失败，请检查本地存储后重试。"
            return@launch
        } finally {
            if (onSaved != null) _saving.value = false
        }
        onSaved?.invoke()
        WidgetRefreshHelper.refreshAll(context)
    }

    // Never write a redacted display copy back to Room, or overwrite other recent edits.
    private suspend fun current(id: String) = plans.observeAll().first().find { it.id == id }

    fun saveCountdown(
        item: FuturePlanEntity?, title: String, category: String, date: LocalDate, note: String,
        paperStyle: String, onSaved: () -> Unit,
    ) {
        if (title.isBlank() || (item != null && item.entryType != COUNTDOWN)) return
        write(onSaved) {
            val base = if (item == null) FuturePlanEntity(title = title, targetEpochDay = date.toEpochDay())
                else current(item.id)?.takeIf { it.entryType == COUNTDOWN } ?: return@write
            plans.upsert(base.copy(
                title = title.trim(), category = category, targetEpochDay = date.toEpochDay(),
                note = note.trim(), paperStyle = paperStyle, updatedAt = System.currentTimeMillis(),
            ))
        }
    }

    fun writeLetter(title: String, body: String, date: LocalDate, paperStyle: String, onSaved: () -> Unit) {
        if (title.isBlank() || body.isBlank()) return
        if (date.isBefore(LocalDate.now())) {
            _error.value = "拆信日期不能早于今天，请重新选择。"
            return
        }
        write(onSaved) {
            plans.upsert(FuturePlanEntity(
                entryType = LETTER, title = title.trim(), category = "未来信箱", targetEpochDay = date.toEpochDay(),
                letterContent = body, paperStyle = paperStyle,
            ))
        }
    }

    fun openLetter(item: FuturePlanEntity) = write {
        val letter = current(item.id) ?: return@write
        if (letter.entryType != LETTER || letter.openedAtMillis != null ||
            letter.targetEpochDay > LocalDate.now().toEpochDay()) return@write
        val now = System.currentTimeMillis()
        plans.upsert(letter.copy(openedAtMillis = now, updatedAt = now))
    }

    private fun updateCountdown(item: FuturePlanEntity, transform: (FuturePlanEntity) -> FuturePlanEntity) = write {
        val latest = current(item.id)?.takeIf { it.entryType == COUNTDOWN } ?: return@write
        plans.upsert(transform(latest).copy(updatedAt = System.currentTimeMillis()))
    }

    fun toggle(item: FuturePlanEntity) = updateCountdown(item) { it.copy(isCompleted = !it.isCompleted) }
    fun pin(item: FuturePlanEntity) = updateCountdown(item) { it.copy(isCountdownPinned = !it.isCountdownPinned) }
    fun remove(item: FuturePlanEntity) = write {
        val latest = current(item.id) ?: return@write
        plans.upsert(latest.copy(isDeleted = true, updatedAt = System.currentTimeMillis()))
    }

    fun setGoal(type: String, minutes: Int) = write {
        require(minutes in 0..1439 && type in setOf(WAKE, SLEEP))
        preferences.update { if (type == WAKE) it.copy(wakeGoalMinutes = minutes) else it.copy(sleepGoalMinutes = minutes) }
    }

    fun checkIn(type: String, historicalDate: LocalDate = LocalDate.now(), time: LocalTime = LocalTime.now()) = write {
        require(type == WAKE || type == SLEEP)
        val day = historicalDate.toEpochDay()
        if (sleep.observeAll().first().any { it.epochDay == day && it.type == type }) return@write
        val goals = preferences.settings.first()
        sleep.upsert(SleepCheckinEntity(
            id = "checkin-$type-$day", epochDay = day, type = type,
            actualTimeMillis = historicalDate.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            targetMinutesOfDay = if (type == WAKE) goals.wakeGoalMinutes else goals.sleepGoalMinutes,
            isBackfilled = historicalDate.isBefore(LocalDate.now()),
        ))
    }
}
