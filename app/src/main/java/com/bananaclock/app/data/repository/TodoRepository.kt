package com.bananaclock.app.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.bananaclock.app.core.util.RepeatRuleCalculator
import com.bananaclock.app.core.util.TaskDurations
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.dao.TodoCollectionDao
import com.bananaclock.app.data.local.dao.TodoItemDao
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.service.TodoReminderManager
import com.bananaclock.app.widget.WidgetRefreshHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class TodoRepository @Inject constructor(
    private val collections: TodoCollectionDao,
    private val todos: TodoItemDao,
    private val database: BananaClockDatabase,
    private val reminders: TodoReminderManager,
    @param:ApplicationContext private val context: Context,
) {
    private val children = database.subTodoDao()
    // Serialize the commit AND its alarm side effects, including broadcasts and widget actions.
    private val scheduleLock = Mutex()
    val collectionFlow: Flow<List<TodoCollectionEntity>> = collections.observeAll()
    val taskDurations = database.focusRecordDao().observeTaskDurations().map { TaskDurations.from(it) }
    fun focusHistory(parentId: String, recordId: String) = combine(
        todos.observeById(parentId), database.focusRecordDao().observeTaskHistory(parentId, recordId),
    ) { task, rows -> task?.let { it to TaskDurations.from(rows) } }

    val subTodoFlow: Flow<List<SubTodoItemEntity>> = children.observeAllActive()

    // Backup/sync writes go directly to Room. Reconcile those changes while the screen is
    // subscribed, without rebuilding alarms on every focus counter or manual-order update.
    val todoFlow: Flow<List<TodoItemEntity>> = flow {
        var previous: Map<String, ScheduleInput>? = null
        var lastDay: LocalDate? = null
        combine(todos.observeAll(), localDays()) { rows, day -> rows to day }.collect { (rows, day) ->
            if (day == lastDay && rows.scheduleInputs() == previous) {
                emit(rows)
            } else {
                val current = refreshReminders()
                previous = current.scheduleInputs()
                lastDay = day
                emit(current)
            }
        }
    }

    // Don't wait for a batched background alarm if the list is already open at midnight.
    private fun localDays() = flow {
        while (true) {
            val now = ZonedDateTime.now()
            val today = now.toLocalDate()
            emit(today)
            val midnight = today.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
            delay((midnight - System.currentTimeMillis()).coerceAtLeast(1L))
        }
    }

    private data class ScheduleInput(
        val rule: String, val startDay: Long?, val minute: Int?, val completed: Boolean, val completedAt: Long?,
    )

    private fun List<TodoItemEntity>.scheduleInputs() = asSequence()
        .filter { it.repeats || it.reminderTimeMinutes != null }
        .associate { it.id to ScheduleInput(it.repeatRuleJson, it.deadlineEpochDay, it.reminderTimeMinutes, it.isCompleted, it.completedAt) }

    fun observeByCollection(collectionId: String) = todoFlow.map { rows -> rows.filter { it.collectionId == collectionId } }

    suspend fun add(title: String, type: String, timingMode: String, durationMinutes: Int) {
        saveTodo(TodoItemEntity(title = title, type = type, timingMode = timingMode, defaultDurationMinutes = durationMinutes))
    }

    suspend fun saveTodo(
        item: TodoItemEntity, children: List<SubTodoItemEntity>? = null, goalEditedChildIds: Set<String> = emptySet(),
    ) {
        if (item.title.isBlank() || item.isDeleted) return
        changeTask(item.id) { current, now ->
            // getById excludes tombstones. An editor left open during a deletion must not revive one.
            val existing = if (current == null) todos.getAllRaw() else emptyList()
            if (existing.any { it.id == item.id }) return@changeTask
            val firstRank = existing.asSequence().filterNot { it.isDeleted }.minOfOrNull { it.sortOrder }
            val today = now.localDate()
            val anchor = when {
                !item.repeats -> if (current?.repeats == true) null else item.deadlineEpochDay
                current != null && current.repeatRuleJson == item.repeatRuleJson -> current.startDate().toEpochDay()
                current == null -> item.deadlineEpochDay ?: today.toEpochDay()
                else -> today.toEpochDay()
            }
            // The timer, widget and editor can all modify a row while the sheet is open.
            val saved = item.copy(
                title = item.title.trim(),
                deadlineEpochDay = anchor,
                accumulatedMinutes = current?.accumulatedMinutes ?: item.accumulatedMinutes,
                completedPomodoros = current?.completedPomodoros ?: item.completedPomodoros,
                streakCount = current?.streakCount ?: item.streakCount,
                bestStreakCount = current?.bestStreakCount ?: item.bestStreakCount,
                isCompleted = current?.isCompleted ?: item.isCompleted,
                completedAt = if (current != null) current.completedAt else item.completedAt,
                isPinned = current?.isPinned ?: item.isPinned,
                sortOrder = current?.sortOrder ?: when {
                    item.sortOrder != 0 || firstRank == null -> item.sortOrder
                    firstRank > Int.MIN_VALUE -> firstRank - 1
                    else -> firstRank
                },
                updatedAt = now,
            )
            todos.upsert(saved)
            if (children != null) {
                syncChildren(item.id, children, now, goalEditedChildIds)
                reconcileParentCompletion(saved, now)
            }
        }
    }

    private fun TodoItemEntity.withCompletion(done: Boolean, now: Long): TodoItemEntity {
        val streak = when {
            type != "HABIT" -> streakCount
            done -> streakCount + 1
            else -> (streakCount - 1).coerceAtLeast(0)
        }
        return copy(
            isCompleted = done,
            completedAt = if (done) now else null,
            streakCount = streak,
            bestStreakCount = if (type == "HABIT") maxOf(bestStreakCount, streak) else bestStreakCount,
            updatedAt = now,
        )
    }

    private suspend fun reconcileParentCompletion(parent: TodoItemEntity, now: Long) {
        val active = children.getActiveForTodo(parent.id)
        if (active.isEmpty()) return
        val done = active.all { it.isCompleted }
        if (parent.isCompleted != done) todos.upsert(parent.withCompletion(done, now))
    }

    suspend fun toggle(item: TodoItemEntity) = changeTask(item.id) { current, now ->
        if (current == null || current.isCompleted != item.isCompleted) return@changeTask
        if (children.getActiveForTodo(current.id).isNotEmpty()) return@changeTask
        todos.upsert(current.withCompletion(!current.isCompleted, now))
    }

    suspend fun toggleWithChildren(item: TodoItemEntity, confirmedChildIds: Set<String>) = changeTask(item.id) { current, now ->
        if (current == null || current.isCompleted != item.isCompleted) return@changeTask
        val active = children.getActiveForTodo(current.id)
        // A sync or an edit may have replaced the checklist since confirmation.
        if (active.isEmpty() || active.map { it.id }.toSet() != confirmedChildIds) return@changeTask
        val done = !current.isCompleted
        val changed = active.filter { it.isCompleted != done }
        if (changed.isNotEmpty()) children.upsertAll(changed.map { it.copy(isCompleted = done, updatedAt = now) })
        todos.upsert(current.withCompletion(done, now))
    }

    suspend fun togglePin(item: TodoItemEntity) = changeTask(item.id) { current, now ->
        if (current != null) todos.togglePin(item.id, now)
    }

    suspend fun remove(item: TodoItemEntity) = changeTask(item.id) { current, now ->
        if (current != null) {
            todos.softDelete(item.id, now)
            syncChildren(item.id, emptyList(), now)
        }
    }

    suspend fun moveTodo(task: TodoItemEntity, up: Boolean) {
        val moved = database.withTransaction {
            val rows = todos.getActiveTodosSnapshot()
            val current = rows.firstOrNull { it.id == task.id } ?: return@withTransaction false
            // Pinning is a separate operation. Old databases often have every rank set to zero.
            val group = rows.filter { it.isPinned == current.isPinned }.sortedWith(manualOrder).toMutableList()
            val from = group.indexOf(current)
            // The UI renders unfinished and completed tasks in separate sections. Leave
            // the intervening rows in place so undoing completion restores their position.
            val direction = if (up) -1 else 1
            var to = from + direction
            while (to in group.indices && group[to].isCompleted != current.isCompleted) to += direction
            if (to !in group.indices) return@withTransaction false
            group[from] = group[to]
            group[to] = current
            val now = System.currentTimeMillis()
            group.forEachIndexed { rank, row ->
                if (rank != row.sortOrder) todos.updateSortOrder(row.id, rank, now)
            }
            true
        }
        if (moved) refreshWidgets()
    }

    /** null children means untouched; an explicit list is the complete ordered editor snapshot. */
    private suspend fun syncChildren(
        parentId: String, incoming: List<SubTodoItemEntity>, now: Long, goalEditedChildIds: Set<String> = emptySet(),
    ) {
        val existing = children.getAllRaw().associateBy { it.id }
        val desired = incoming.asSequence()
            .filter { !it.isDeleted && it.title.isNotBlank() }
            .filter { row -> existing[row.id]?.let { it.todoId == parentId && !it.isDeleted } ?: true }
            .distinctBy { it.id }
            .mapIndexed { index, row ->
                val old = existing[row.id]
                row.copy(
                    todoId = parentId, title = row.title.trim(), sortOrder = index,
                    isCompleted = if (old != null && old.updatedAt > row.updatedAt) old.isCompleted else row.isCompleted,
                    goalTargetMinutes = if (old != null && row.id !in goalEditedChildIds) old.goalTargetMinutes else row.goalTargetMinutes,
                    updatedAt = old?.updatedAt ?: now,
                )
            }.associateBy { it.id }
        existing.values.filter { it.todoId == parentId && !it.isDeleted && it.id !in desired }
            .forEach { children.softDelete(it.id, now) }
        val changed = desired.values.filter { it != existing[it.id] }.map { it.copy(updatedAt = now) }
        if (changed.isNotEmpty()) children.upsertAll(changed)
    }

    suspend fun saveSubTodo(item: SubTodoItemEntity, updateGoal: Boolean = false) {
        if (item.title.isBlank() || item.isDeleted) return
        changeChild(item) { old, now ->
            val current = old ?: return@changeChild
            children.upsert(current.copy(
                title = item.title.trim(), updatedAt = now,
                isCompleted = current.isCompleted,
                goalTargetMinutes = if (updateGoal) item.goalTargetMinutes else current.goalTargetMinutes,
            ))
        }
    }

    suspend fun toggleSubTodo(item: SubTodoItemEntity) = changeChild(item) { old, now ->
        if (old != null) children.upsert(old.copy(isCompleted = !old.isCompleted, updatedAt = now))
    }

    suspend fun deleteSubTodo(item: SubTodoItemEntity) = changeChild(item) { old, now ->
        if (old != null) children.softDelete(old.id, now)
    }

    private suspend fun changeChild(item: SubTodoItemEntity, action: suspend (SubTodoItemEntity?, Long) -> Unit) =
        changeTask(item.todoId) { parent, now ->
            parent ?: return@changeTask
            // A stale editor must not turn a deleted child back into a new one.
            val old = children.getAllRaw().firstOrNull { it.id == item.id }
            if (old != null && (old.todoId != parent.id || old.isDeleted)) return@changeTask
            action(old, now)
            reconcileParentCompletion(parent, now)
        }

    suspend fun completeSubTodo(todoId: String, subTodoId: String) = changeTask(todoId) { parent, now ->
        parent ?: return@changeTask
        val child = children.getById(subTodoId) ?: return@changeTask
        if (child.todoId != parent.id) return@changeTask
        if (!child.isCompleted) children.upsert(child.copy(isCompleted = true, updatedAt = now))
        reconcileParentCompletion(parent, now)
    }

    suspend fun saveCollection(collection: TodoCollectionEntity) {
        if (collection.name.isBlank()) return
        collections.upsert(collection.copy(name = collection.name.trim(), updatedAt = System.currentTimeMillis()))
        refreshWidgets()
    }

    suspend fun removeCollection(collection: TodoCollectionEntity) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            todos.clearCollection(collection.id, now)
            collections.softDelete(collection.id, now)
        }
        refreshWidgets()
    }

    private suspend fun changeTask(id: String, action: suspend (TodoItemEntity?, Long) -> Unit) = withContext(Dispatchers.IO) {
        scheduleLock.withLock {
            val (before, saved) = database.withTransaction {
                val now = System.currentTimeMillis()
                val stored = todos.getById(id)
                action(stored?.let { rollForward(listOf(it), now).single() }, now)
                stored to todos.getById(id)
            }
            if (saved == null) reminders.cancel(id) else reminders.update(saved)
            if (before?.nextRollover() != saved?.nextRollover()) {
                reminders.scheduleRollover(todos.getActiveTodosSnapshot())
            }
            refreshWidgets()
        }
    }

    /** Also run on first collection: the device may have been off or the app force-stopped at midnight. */
    suspend fun refreshReminders(force: Boolean = false): List<TodoItemEntity> = withContext(Dispatchers.IO) {
        scheduleLock.withLock {
            var changed = false
            val rows = database.withTransaction {
                val active = todos.getActiveTodosSnapshot()
                rollForward(active, System.currentTimeMillis()).also { changed = it != active }
            }
            reminders.restore(rows, force)
            if (changed || force) refreshWidgets()
            rows
        }
    }

    internal suspend fun onReminder(id: String, scheduledAt: Long) = withContext(Dispatchers.IO) {
        scheduleLock.withLock {
            if (!reminders.isPending(id, scheduledAt)) return@withLock
            val now = System.currentTimeMillis()
            var due: TodoItemEntity? = null
            var changed = false
            val current = database.withTransaction {
                val stored = todos.getById(id) ?: return@withTransaction null
                val task = rollForward(listOf(stored), now).single()
                changed = task != stored
                // An edited or cancelled alarm may already be queued for delivery.
                if (!task.isCompleted && scheduledAt <= now && stored.reminderAt(scheduledAt - 1) == scheduledAt) {
                    due = task
                    if (!task.repeats) {
                        // A one-shot must not be scheduled again by the next boot or UI subscription.
                        changed = true
                        return@withTransaction task.copy(reminderTimeMinutes = null, updatedAt = now).also { todos.upsert(it) }
                    }
                }
                task
            }
            if (current == null) reminders.cancel(id) else reminders.update(current, delivered = due != null, force = true)
            due?.let { reminders.notify(it) }
            if (changed) {
                reminders.scheduleRollover(todos.getActiveTodosSnapshot())
                refreshWidgets()
            }
        }
    }

    /** Called inside the reading transaction. Batch the midnight reset, including checked children. */
    private suspend fun rollForward(rows: List<TodoItemEntity>, now: Long): List<TodoItemEntity> {
        val zone = ZoneId.systemDefault()
        val today = now.localDate(zone)
        val reopened = mutableSetOf<String>()
        val changed = mutableListOf<TodoItemEntity>()
        val result = rows.map { row ->
            if (!row.repeats) return@map row
            val next = row.nextRollover(zone)
            val reopen = next != null && next <= today
            if (reopen) reopened += row.id
            val updated = row.copy(
                deadlineEpochDay = row.startDate(zone).toEpochDay(),
                isCompleted = row.isCompleted && !reopen,
                completedAt = when {
                    reopen -> null
                    row.isCompleted -> row.completedAt ?: row.updatedAt
                    else -> row.completedAt
                },
                updatedAt = if (reopen) now else row.updatedAt,
            )
            if (updated != row) changed += updated
            updated
        }
        if (changed.isNotEmpty()) todos.upsertAll(changed)
        if (reopened.isNotEmpty()) {
            val checked = children.getAllRaw().filter { it.todoId in reopened && it.isCompleted && !it.isDeleted }
            if (checked.isNotEmpty()) children.upsertAll(checked.map { it.copy(isCompleted = false, updatedAt = now) })
        }
        return result
    }

    private fun refreshWidgets() = WidgetRefreshHelper.refreshAll(context)

    companion object {
        internal val manualOrder = compareByDescending<TodoItemEntity> { it.isPinned }
            .thenBy { it.sortOrder }.thenByDescending { it.updatedAt }.thenBy { it.id }
    }
}

private fun Long.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

private val repeatKinds = setOf("DAILY", "WEEKLY", "MONTHLY", "INTERVAL", "EBBINGHAUS")
private val TodoItemEntity.repeats: Boolean get() = repeatRuleJson.substringBefore(':') in repeatKinds

// Older rows have no creation timestamp; freeze the best available date before modifying updatedAt.
private fun TodoItemEntity.startDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    deadlineEpochDay?.takeIf { it in LocalDate.MIN.toEpochDay()..LocalDate.MAX.toEpochDay() }
        ?.let(LocalDate::ofEpochDay) ?: (completedAt ?: updatedAt).localDate(zone)

private fun TodoItemEntity.nextOccurrence(from: LocalDate, zone: ZoneId): LocalDate? {
    val start = startDate(zone)
    val first = maxOf(start, from)
    val rule = when (repeatRuleJson) {
        "WEEKLY" -> "WEEKLY:${start.dayOfWeek.value}"
        "MONTHLY" -> "MONTHLY:${start.dayOfMonth}"
        else -> repeatRuleJson
    }
    if (rule.startsWith("INTERVAL:")) {
        val interval = rule.substringAfter(':').toLongOrNull()?.takeIf { it > 0 } ?: return null
        val remainder = (first.toEpochDay() - start.toEpochDay()) % interval
        val days = if (remainder == 0L) 0L else interval - remainder
        return if (days <= LocalDate.MAX.toEpochDay() - first.toEpochDay()) first.plusDays(days) else null
    }
    val horizon = when {
        rule == "DAILY" -> return first
        rule == "EBBINGHAUS" -> 30L - (first.toEpochDay() - start.toEpochDay())
        rule.startsWith("WEEKLY:") -> 6L
        rule.startsWith("MONTHLY:") -> 61L // The 31st can skip one short month.
        else -> return null
    }
    for (offset in 0L..minOf(horizon, LocalDate.MAX.toEpochDay() - first.toEpochDay())) {
        val candidate = first.plusDays(offset)
        if (RepeatRuleCalculator.occursOn(rule, start, candidate)) return candidate
    }
    return null
}

internal fun TodoItemEntity.nextRollover(zone: ZoneId = ZoneId.systemDefault()): LocalDate? {
    if (!isCompleted || !repeats || isDeleted) return null
    return nextOccurrence((completedAt ?: updatedAt).localDate(zone).plusDays(1), zone)
}

/** Rebuild each wall-clock occurrence in the local zone rather than adding 24 hours across DST. */
internal fun TodoItemEntity.reminderAt(after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val minute = reminderTimeMinutes?.takeIf { it in 0..1439 } ?: return null
    if (isDeleted || (isCompleted && !repeats)) return null
    fun at(date: LocalDate) = date.atTime(minute / 60, minute % 60).atZone(zone).toInstant()
    val today = after.localDate(zone)
    var first = if (at(today).isAfter(Instant.ofEpochMilli(after))) today else today.plusDays(1)
    if (isCompleted) first = maxOf(first, nextRollover(zone) ?: return null)
    val day = when {
        repeats -> nextOccurrence(first, zone) ?: return null
        repeatRuleJson == "NONE" || repeatRuleJson.isBlank() -> first
        else -> return null
    }
    val time = at(day)
    return if (time > Instant.ofEpochMilli(Long.MAX_VALUE)) null else time.toEpochMilli()
}
