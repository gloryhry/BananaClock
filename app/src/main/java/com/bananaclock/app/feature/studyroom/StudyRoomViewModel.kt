package com.bananaclock.app.feature.studyroom

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.core.model.TimerState
import com.bananaclock.app.core.util.FocusDayCalculator
import com.bananaclock.app.data.local.dao.FocusRecordDao
import com.bananaclock.app.data.local.dao.StudyRoomDao
import com.bananaclock.app.data.local.entity.StudyRoomEntity
import com.bananaclock.app.data.local.entity.StudyRoomMemberEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.service.FocusTimerRuntime
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.studyWallStore by preferencesDataStore(name = "study_room_walls")

@Serializable
internal data class WallPost(val text: String, val atMillis: Long, val isCheer: Boolean = false)

@Serializable
internal data class StudyWall(
    val roomId: String,
    val posts: List<WallPost> = emptyList(),
    val cheers: Map<String, Int> = emptyMap(),
)

internal data class Classroom(
    val room: StudyRoomEntity,
    val category: String,
    val members: List<StudyRoomMemberEntity>,
) {
    val focusing = members.count { it.status == "FOCUSING" }
}

private data class FocusHistory(val secondsByDay: Map<Long, Long>, val totalSeconds: Long, val latestStart: Long?)

@HiltViewModel
class StudyRoomViewModel @Inject constructor(
    roomDao: StudyRoomDao,
    focusDao: FocusRecordDao,
    preferences: UserPreferencesDataStore,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val simulator = StudyRoomSimulator()
    private val source = LocalSimulatedStudyRoomDataSource(simulator, roomDao)
    private val _selectedId = MutableStateFlow<String?>(null)
    val selectedId = _selectedId.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()

    private val minuteTicks = flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now)
            delay(60_000L - now % 60_000L)
        }
    }

    private val history = focusDao.observeAll().map { records ->
        val days = records.groupingBy { it.focusDayEpochDay }.fold(0L) { seconds, record ->
            seconds + record.actualDurationSec
        }
        FocusHistory(days, days.values.sum(), records.firstOrNull()?.startTimeMillis)
    }.flowOn(Dispatchers.Default)

    private val ownSeat = combine(history, preferences.settings, FocusTimerRuntime.state, minuteTicks) { saved, settings, timer, now ->
        selfMember(saved, settings, timer, now)
    }.distinctUntilChanged()

    // Minute ticks stop with the screen. Returning to it advances each simulated desk from its last anchor.
    internal val rooms = combine(source.rooms, ownSeat) { rooms, self ->
        rooms.map { room ->
            val peers = source.members(room.id).take((room.maxMembers - 1).coerceAtLeast(0))
            val members = if (room.isJoined) listOf(self.copy(roomId = room.id)) + peers else peers
            Classroom(room, simulator.classify(room), members)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun selfMember(saved: FocusHistory, settings: UserSettings, timer: TimerState, now: Long): StudyRoomMemberEntity {
        val cutoff = if (settings.midnightMode) settings.midnightCutoffMinutes else 0
        val day = FocusDayCalculator.focusDayEpochDay(now, cutoff)
        // The service inserts the record before publishing the break/summary. Never count both.
        val live = if (timer.phase == TimerPhase.FOCUS && (timer.running || timer.paused) &&
            saved.latestStart != timer.startedAtMillis) timer.elapsedSeconds else 0L
        val todayLive = if (live > 0 && FocusDayCalculator.focusDayEpochDay(timer.startedAtMillis, cutoff) == day) live else 0L
        val status = when {
            timer.completedSummary != null -> "FINISHED"
            timer.paused -> "PAUSED"
            timer.running && timer.phase == TimerPhase.BREAK -> "RESTING"
            timer.running -> "FOCUSING"
            else -> "IDLE"
        }
        return StudyRoomMemberEntity(
            id = "self", roomId = "", isSelf = true, displayName = settings.nickname.ifBlank { "我" }, avatarSeed = 1,
            status = status, currentTaskTitle = when {
                !timer.active -> "自由专注"
                timer.phase == TimerPhase.BREAK -> "番茄休息"
                else -> timer.taskTitle
            },
            todayFocusMinutes = ((saved.secondsByDay.getOrDefault(day, 0L) + todayLive) / 60).toInt(),
            totalFocusMinutes = ((saved.totalSeconds + live) / 60).toInt(),
            lastActiveMillis = timer.startedAtMillis, updatedAt = now,
        )
    }

    private fun readWall(roomId: String, data: String?): StudyWall =
        if (data == null) StudyWall(roomId) else Json.decodeFromString<StudyWall>(data)

    internal val wall = combine(_selectedId, context.studyWallStore.data) { id, data ->
        id?.let { readWall(it, data[stringPreferencesKey(it)]) }
    }.catch {
        _error.value = "暂时无法读取本地留言。"
        emit(null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    private fun save(block: suspend () -> Unit) = viewModelScope.launch {
        if (!_saving.compareAndSet(false, true)) return@launch
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _error.value = "无法保存到本机，请稍后重试。"
        } finally {
            _saving.value = false
        }
    }

    fun clearError() { _error.value = null }
    fun clearSelection() { _selectedId.value = null }

    fun create(name: String, slogan: String, category: String, target: Int) = save {
        if (name.isBlank() || target !in 1..1440) return@save
        _selectedId.value = source.createRoom(name, slogan, category, target).id
    }

    fun select(room: StudyRoomEntity) = save {
        _selectedId.value = source.enter(room).id
    }

    fun join(code: String) = save {
        val room = source.joinRoom(code)
        if (room == null) _error.value = "未找到对应的本地自习室。" else _selectedId.value = room.id
    }

    fun ranking(members: List<StudyRoomMemberEntity>, total: Boolean) = simulator.ranking(members, total)

    private suspend fun append(roomId: String, text: String, memberId: String? = null) {
        context.studyWallStore.edit { data ->
            val key = stringPreferencesKey(roomId)
            val wall = readWall(roomId, data[key])
            val cheers = if (memberId == null) wall.cheers else
                wall.cheers + (memberId to (wall.cheers.getOrDefault(memberId, 0) + 1))
            val post = WallPost(text, System.currentTimeMillis(), isCheer = memberId != null)
            data[key] = Json.encodeToString(wall.copy(posts = listOf(post) + wall.posts.take(99), cheers = cheers))
        }
    }

    fun post(text: String, onSaved: () -> Unit) = save {
        val id = _selectedId.value ?: return@save
        val message = text.trim().takeIf { it.length in 1..200 } ?: return@save
        append(id, message)
        onSaved()
    }

    fun encourage(member: StudyRoomMemberEntity) = save {
        val id = _selectedId.value ?: return@save
        if (id == member.roomId && source.encourage(id, member.id)) {
            append(id, "给${member.displayName}加油了！", member.id)
        }
    }
}
