package com.bananaclock.app.feature.stats

import androidx.room.withTransaction
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity

internal class BackfillTasks(parents: List<TodoItemEntity>, children: List<SubTodoItemEntity>) {
    val byId = parents.filterNot { it.isDeleted || it.id.isBlank() }.associateBy { it.id }
    val byParent = children.filterNot { it.isDeleted || it.id.isBlank() }.groupBy { it.todoId }
    val duplicateTitles = byId.values.groupingBy { it.title }.eachCount().filterValues { it > 1 }.keys

    // The empty key means the default collection; null means all collections.
    fun search(query: String, filter: String?): List<TodoItemEntity> {
        val term = query.trim()
        return byId.values.filter {
            (filter == null || it.collectionId.orEmpty() == filter) && it.title.contains(term, ignoreCase = true)
        }
    }
}

internal class StaleBackfillLink : Exception()

internal data class BackfillLink(val todoId: String, val subTodoId: String?, val collectionKey: String) {
    fun applyTo(
        record: FocusRecordEntity, task: TodoItemEntity?, child: SubTodoItemEntity?, collection: TodoCollectionEntity?,
    ): FocusRecordEntity {
        if (task == null || task.isDeleted || todoId.isBlank() || task.id != todoId ||
            task.collectionId.orEmpty() != collectionKey) throw StaleBackfillLink()
        if (child?.id != subTodoId || child != null && (child.isDeleted || child.id.isBlank() || child.todoId != todoId)) {
            throw StaleBackfillLink()
        }
        if (collection?.id.orEmpty() != collectionKey || collection?.isDeleted == true) {
            throw StaleBackfillLink()
        }
        return record.copy(
            todoId = task.id, todoTitleSnapshot = task.title,
            subTodoId = child?.id, subTodoTitleSnapshot = child?.title,
            collectionId = collectionKey.ifEmpty { null }, collectionNameSnapshot = collection?.name ?: "默认待办集",
        )
    }
}

/** Only explicit IDs establish a new link. Re-read titles and ownership under the same lock as the insert. */
internal suspend fun BananaClockDatabase.insertBackfill(record: FocusRecordEntity, link: BackfillLink?) {
    withTransaction {
        val resolved = if (link == null) record.copy(todoId = null, subTodoId = null) else link.applyTo(
            record, todoItemDao().getById(link.todoId), link.subTodoId?.let { subTodoDao().getById(it) },
            link.collectionKey.takeIf { it.isNotEmpty() }?.let { todoCollectionDao().get(it) },
        )
        require(resolved.todoTitleSnapshot.isNotBlank())
        focusRecordDao().upsert(resolved)
    }
}
