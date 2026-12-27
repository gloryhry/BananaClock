package com.bananaclock.app.feature.todo

import androidx.lifecycle.ViewModel
import com.bananaclock.app.core.util.TaskDurations
import androidx.lifecycle.viewModelScope
import com.bananaclock.app.data.local.dao.CustomMediaDao
import com.bananaclock.app.data.local.dao.FuturePlanDao
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.data.repository.GoalSaveResult
import com.bananaclock.app.data.repository.TodoRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class TodoViewModel @Inject constructor(
    private val repository: TodoRepository,
    plans: FuturePlanDao,
    private val preferences: UserPreferencesDataStore,
    media: CustomMediaDao,
) : ViewModel() {
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    val settings = preferences.settings.stateIn(viewModelScope, sharing, UserSettings())
    val collections = repository.collectionFlow.stateIn(viewModelScope, sharing, emptyList())

    val durations = repository.taskDurations.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, sharing, TaskDurations.from(emptyList()))

    val items: StateFlow<List<TodoItemEntity>> = combine(
        repository.todoFlow, settings.map { it.todoSortMode }.distinctUntilChanged(),
    ) { rows, mode ->
        val pinnedFirst = compareByDescending<TodoItemEntity> { it.isPinned }
        val order = when (mode) {
            "CREATED" -> pinnedFirst.thenByDescending { it.updatedAt }.thenBy { it.id }
            "DURATION" -> pinnedFirst.thenByDescending { it.defaultDurationMinutes }
                .thenByDescending { it.updatedAt }.thenBy { it.id }
            else -> TodoRepository.manualOrder
        }
        rows.sortedWith(order)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, sharing, emptyList())

    val subTodosMap: StateFlow<Map<String, List<SubTodoItemEntity>>> = repository.subTodoFlow
        .map { rows -> rows.groupBy { it.todoId } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, sharing, emptyMap())

    val customImages: StateFlow<List<CustomMediaAssetEntity>> = media.observeAll()
        .map { assets -> assets.filter { it.type == "IMAGE" } }
        .stateIn(viewModelScope, sharing, emptyList())

    val pinnedCountdown = plans.observeAll().map { entries ->
        entries.asSequence().filter { it.entryType == "COUNTDOWN" && it.isCountdownPinned && !it.isCompleted && !it.isDeleted }
            .minByOrNull { it.targetEpochDay }
    }.stateIn(viewModelScope, sharing, null)

    fun saveTodo(
        item: TodoItemEntity, children: List<SubTodoItemEntity>? = null, goalEditedChildIds: Set<String> = emptySet(),
        updateGoal: Boolean = true, deletedChildIds: Set<String> = emptySet(),
        onResult: (GoalSaveResult) -> Unit = {},
    ) {
        viewModelScope.launch {
            onResult(repository.saveTodo(item, children, goalEditedChildIds, updateGoal, deletedChildIds))
        }
    }

    fun toggle(item: TodoItemEntity) { viewModelScope.launch { repository.toggle(item) } }
    fun toggleWithChildren(item: TodoItemEntity, confirmedChildIds: Set<String>) {
        viewModelScope.launch { repository.toggleWithChildren(item, confirmedChildIds) }
    }
    fun togglePin(item: TodoItemEntity) { viewModelScope.launch { repository.togglePin(item) } }
    fun remove(item: TodoItemEntity) { viewModelScope.launch { repository.remove(item) } }
    fun moveTodo(task: TodoItemEntity, up: Boolean) { viewModelScope.launch { repository.moveTodo(task, up) } }

    fun toggleSubTodo(item: SubTodoItemEntity) { viewModelScope.launch { repository.toggleSubTodo(item) } }
    fun saveSubTodo(
        item: SubTodoItemEntity, updateGoal: Boolean = false, onResult: (GoalSaveResult) -> Unit = {},
    ) {
        viewModelScope.launch { onResult(repository.saveSubTodo(item, updateGoal)) }
    }
    fun deleteSubTodo(item: SubTodoItemEntity) { viewModelScope.launch { repository.deleteSubTodo(item) } }

    fun saveCollection(item: TodoCollectionEntity) {
        if (item.name.isNotBlank()) viewModelScope.launch { repository.saveCollection(item) }
    }
    fun removeCollection(item: TodoCollectionEntity) { viewModelScope.launch { repository.removeCollection(item) } }

    fun setTodoViewMode(mode: String) {
        if (mode == "CARD" || mode == "LIST") viewModelScope.launch {
            preferences.update { it.copy(todoViewMode = mode) }
        }
    }

    fun setTodoSortMode(mode: String) {
        if (mode in setOf("MANUAL", "CREATED", "DURATION")) viewModelScope.launch {
            preferences.update { it.copy(todoSortMode = mode) }
        }
    }
}
