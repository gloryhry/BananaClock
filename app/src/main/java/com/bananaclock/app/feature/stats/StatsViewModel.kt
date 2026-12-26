package com.bananaclock.app.feature.stats

import android.content.Context
import android.util.LruCache
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.bananaclock.app.core.util.FocusDayCalculator
import com.bananaclock.app.core.util.formatTaskWithSubtask
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.dao.FocusRecordDao
import com.bananaclock.app.data.local.dao.SleepCheckinDao
import com.bananaclock.app.data.local.dao.TodoCollectionDao
import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SleepCheckinEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.widget.WidgetRefreshHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val UserSettings.focusCutoff: Int
    get() = if (midnightMode) midnightCutoffMinutes.coerceIn(0, 300) else 0

private data class FocusCalendar(val zone: ZoneId, val cutoff: Int, val today: LocalDate)

internal data class RecordTitleKey(val parentTitle: String, val subTitle: String?) {
    val display: String get() = formatTaskWithSubtask(parentTitle, subTitle)
}

private fun FocusRecordEntity.toSample() = FocusSample(
    title = todoTitleSnapshot,
    subTitle = subTodoTitleSnapshot,
    startTimeMillis = startTimeMillis,
    durationSeconds = actualDurationSec,
    status = status,
    interruptionReason = interruptionReason,
    whiteNoiseKey = whiteNoiseKey,
    collectionId = collectionId,
    collectionName = collectionNameSnapshot,
)

/** A consistent snapshot for all pages. Index once, then each chart reads at most one year. */
internal class StatsSnapshot(
    val today: LocalDate,
    val zone: ZoneId,
    val cutoff: Int,
    val collections: Map<String, String>,
    val activeCollections: Map<String, String>,
    val filter: String?,
    val titleCounts: Map<RecordTitleKey, Int>,
    val overview: FocusOverview,
    val recordsByDay: Map<Long, List<FocusRecordEntity>>,
    val checkinsByDay: Map<Long, List<SleepCheckinEntity>>,
) {
    val filterName: String get() = filter?.let { collections[it] } ?: "全部待办集"

    // Scrolling a card out of a LazyColumn shouldn't discard a whole year's aggregation.
    // The cache is bounded and expires with the records, filter, zone or calendar snapshot.
    private val ranges = LruCache<LongRange, FocusStats>(8)
    fun cachedStats(start: LocalDate, end: LocalDate): FocusStats? = ranges.get(start.toEpochDay()..end.toEpochDay())

    suspend fun stats(start: LocalDate, end: LocalDate): FocusStats = withContext(Dispatchers.Default) {
        val days = start.toEpochDay()..end.toEpochDay()
        cachedStats(start, end)?.let { return@withContext it }
        val samples = buildList<FocusSample> {
            for (day in days) recordsByDay[day]?.forEach { add(it.toSample()) }
        }
        FocusStatsAggregator.aggregate(samples, days.first, days.last, zone, cutoffMinutes = cutoff)
            .also { ranges.put(days, it) }
    }
}

internal data class StatsEditResult(val message: String, val success: Boolean, val focusDay: Long? = null)

@HiltViewModel
class StatsViewModel @Inject constructor(
    private val dao: FocusRecordDao,
    checkins: SleepCheckinDao,
    collections: TodoCollectionDao,
    private val database: BananaClockDatabase,
    private val preferences: UserPreferencesDataStore,
    private val savedState: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    // Null means all collections; the empty key is the default (no collection ID).
    private val filter = savedState.getStateFlow<String?>("statsFilter", null)
    fun selectCollection(id: String?) { savedState["statsFilter"] = id }

    // Refresh at a local minute boundary, including when the device's zone or clock changes.
    private val calendar = combine(
        preferences.settings.map { it.focusCutoff }.distinctUntilChanged(),
        flow<ZoneId> {
            while (true) {
                emit(ZoneId.systemDefault())
                delay(60_000L - System.currentTimeMillis() % 60_000L)
            }
        },
    ) { cutoff, zone ->
        val day = FocusDayCalculator.focusDayEpochDay(System.currentTimeMillis(), cutoff, zone)
        FocusCalendar(zone, cutoff, LocalDate.ofEpochDay(day))
    }.distinctUntilChanged()

    internal val snapshot: StateFlow<StatsSnapshot?> = combine(
        dao.observeAll(), checkins.observeAll(), collections.observeAll(), calendar, filter,
    ) { records, sleep, folders, clock, requested ->
        val active = linkedMapOf("" to "默认待办集")
        folders.forEach { active[it.id] = it.name }
        val available = active.toMutableMap()
        // The DAO returns newest first. Retain history from archived or removed collections.
        records.forEach { record ->
            record.collectionId?.let { id ->
                available.putIfAbsent(id, record.collectionNameSnapshot.ifBlank { "历史待办集" })
            }
        }
        val selected = requested?.takeIf { it in available }
        val visible = records.asReversed().filter { record ->
            record.actualDurationSec > 0 && (selected == null || record.collectionId.orEmpty() == selected)
        }
        fun day(millis: Long) = FocusDayCalculator.focusDayEpochDay(millis, clock.cutoff, clock.zone)
        StatsSnapshot(
            today = clock.today,
            zone = clock.zone,
            cutoff = clock.cutoff,
            collections = available,
            activeCollections = active,
            filter = selected,
            titleCounts = records.groupingBy {
                RecordTitleKey(it.todoTitleSnapshot, it.subTodoTitleSnapshot?.takeIf(String::isNotBlank))
            }.eachCount(),
            overview = FocusStatsAggregator.aggregateOverview(
                visible.map { it.toSample() }, clock.today.toEpochDay(), clock.zone, cutoffMinutes = clock.cutoff,
            ),
            recordsByDay = visible.groupBy { day(it.startTimeMillis) },
            checkinsByDay = sleep.asReversed().groupBy { day(it.actualTimeMillis) },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Subscribe only while linking a new record, not when rendering the stats charts.
    internal val backfillTasks: StateFlow<BackfillTasks?> = combine(
        database.todoItemDao().observeAll(), database.subTodoDao().observeAllActive(),
    ) { tasks, children -> BackfillTasks(tasks, children) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val busy = MutableStateFlow(false)
    internal val saving = busy.asStateFlow()
    private val results = Channel<StatsEditResult>(Channel.BUFFERED)
    internal val edits = results.receiveAsFlow()

    private fun change(message: String, write: suspend () -> Long?) {
        if (!busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            val result = try {
                val day = withContext(Dispatchers.IO) { write() }
                WidgetRefreshHelper.refreshAll(context)
                StatsEditResult(message, true, day)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: StaleBackfillLink) {
                StatsEditResult("关联任务已变更，请重新选择母任务或子任务", false)
            } catch (_: StaleRecord) {
                StatsEditResult("这条记录已变更，请重新打开后编辑", false)
            } catch (_: IllegalArgumentException) {
                StatsEditResult("请检查任务名称和起止时间", false)
            } catch (_: Exception) {
                StatsEditResult("未能保存更改，请重试", false)
            } finally {
                busy.value = false
            }
            results.send(result)
        }
    }

    internal fun backfill(
        title: String, startMillis: Long, endMillis: Long, note: String,
        collectionId: String? = null, collectionName: String = "默认待办集", subTitle: String? = null,
        link: BackfillLink? = null,
    ) = change("已补记专注") {
        val duration = (endMillis - startMillis) / 1_000L
        require(duration > 0 && endMillis <= System.currentTimeMillis())
        val day = FocusDayCalculator.focusDayEpochDay(startMillis, preferences.settings.first().focusCutoff)
        database.insertBackfill(FocusRecordEntity(
            todoTitleSnapshot = title.trim(), subTodoTitleSnapshot = subTitle?.trim()?.takeIf(String::isNotEmpty),
            timingMode = "COUNTUP", startTimeMillis = startMillis,
            endTimeMillis = endMillis, plannedDurationSec = duration, actualDurationSec = duration,
            focusDayEpochDay = day, status = "MANUAL_BACKFILL", insightNote = note.trim(),
            collectionId = collectionId?.takeIf { it.isNotEmpty() }, collectionNameSnapshot = collectionName,
        ), link)
        day
    }

    private class StaleRecord : Exception()

    fun edit(
        record: FocusRecordEntity, title: String, startMillis: Long, endMillis: Long,
        note: String, reason: String?, subTitle: String? = null,
    ) = change("已更新专注记录") {
        val span = endMillis - startMillis
        require(title.isNotBlank() && span >= 1_000L && endMillis <= System.currentTimeMillis())
        val day = FocusDayCalculator.focusDayEpochDay(startMillis, preferences.settings.first().focusCutoff)
        // Wall time may include pauses. A note, title or date-only edit must not turn them into focus.
        val actual = if (span == record.endTimeMillis - record.startTimeMillis) record.actualDurationSec else span / 1_000L
        val childTitle = subTitle?.trim()?.takeIf(String::isNotEmpty)
        val updated = record.copy(
            todoTitleSnapshot = title.trim(), startTimeMillis = startMillis, endTimeMillis = endMillis,
            subTodoTitleSnapshot = childTitle, subTodoId = if (childTitle == null) null else record.subTodoId,
            plannedDurationSec = if (record.status == "MANUAL_BACKFILL") actual else record.plannedDurationSec,
            actualDurationSec = actual, focusDayEpochDay = day, insightNote = note.trim(),
            interruptionReason = reason?.trim()?.takeIf { it.isNotEmpty() }, updatedAt = System.currentTimeMillis(),
        )
        database.withTransaction {
            // Do not resurrect a record that was removed or overwritten by a sync during editing.
            val latest = dao.getRecordsSince(record.startTimeMillis).firstOrNull { it.id == record.id }
            if (latest != record) throw StaleRecord()
            dao.upsert(updated)
        }
        day
    }

    fun delete(ids: Set<String>) = change("已删除 ${ids.size} 条专注记录") {
        database.withTransaction { ids.forEach { dao.softDelete(it) } }
        null
    }

    internal fun rename(oldKey: RecordTitleKey, newParentTitle: String, newSubTitle: String?) = change("已更新全部同名记录") {
        val parent = newParentTitle.trim()
        val child = newSubTitle?.trim()?.takeIf(String::isNotEmpty)
        require(parent.isNotEmpty() && oldKey != RecordTitleKey(parent, child))
        if (oldKey.subTitle == null) {
            require(child == null)
            dao.renameParentOnlySnapshot(oldKey.parentTitle, parent)
        } else {
            dao.renameSubTaskSnapshot(oldKey.parentTitle, oldKey.subTitle, parent, child)
        }
        null
    }
}
