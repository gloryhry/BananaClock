package com.bananaclock.app.feature.focus

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bananaclock.app.core.designsystem.TomatoQuotes
import com.bananaclock.app.core.media.CustomAudioTrackPlayer
import com.bananaclock.app.core.media.ProceduralNoiseEngine
import com.bananaclock.app.core.model.FocusTarget
import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.core.model.TimingMode
import com.bananaclock.app.core.util.progress
import com.bananaclock.app.data.local.dao.SubTodoDao
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.repository.LocalMediaResolver
import com.bananaclock.app.data.repository.TodoRepository
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.feature.lock.LockPermissionHelper
import com.bananaclock.app.feature.lock.LockPolicyStore
import com.bananaclock.app.service.FocusLockService
import com.bananaclock.app.service.FocusTimerRuntime
import com.bananaclock.app.service.FocusTimerService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@HiltViewModel
class FocusTimerViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val media: LocalMediaResolver,
    private val subTodos: SubTodoDao,
    private val todoRepository: TodoRepository,
    private val preferences: UserPreferencesDataStore,
    private val lockPolicy: LockPolicyStore,
) : ViewModel() {
    val state = FocusTimerRuntime.state
    val lockActive = FocusLockService.active
    private val sharing = SharingStarted.WhileSubscribed(5000)
    val settings = preferences.settings.stateIn(viewModelScope, sharing, UserSettings())
    // Resolve goals only when stored history or active children change, not on timer ticks.
    fun focusProgress(parentId: String, recordId: String, childId: String?) = combine(
        todoRepository.focusHistory(parentId, recordId), subTodos.observeForTodo(parentId).distinctUntilChanged(),
    ) { history, children ->
        history?.let { (task, durations) ->
            val child = childId?.let { id -> children.firstOrNull { it.id == id } }
            durations.progress(task, children) to child?.let { durations.progress(parentId, it) }
        }
    }

    val summarySubTodo: StateFlow<SubTodoItemEntity?> = combine(
        state.map { it.completedSummary }.distinctUntilChanged(), subTodos.observeAllActive(),
    ) { summary, rows ->
        if (summary?.subTodoId == null) null else rows.firstOrNull {
            it.id == summary.subTodoId && it.todoId == summary.todoId
        }
    }.stateIn(viewModelScope, sharing, null)

    fun toggleSummarySubTodo() {
        val summary = state.value.completedSummary ?: return
        val sub = summarySubTodo.value ?: return
        if (sub.id == summary.subTodoId && sub.todoId == summary.todoId) {
            viewModelScope.launch { todoRepository.toggleSubTodo(sub) }
        }
    }

    val studyMotto = settings.map { it.studyMotto }.stateIn(viewModelScope, sharing, "")
    val customImages = media.observeAvailable("IMAGE").stateIn(viewModelScope, sharing, emptyList())
    val customAudios = media.observeAvailable("AUDIO").stateIn(viewModelScope, sharing, emptyList())
    var backdrop = "tomato_dusk"
    private val quote = MutableStateFlow(TomatoQuotes.random())
    val currentQuote = quote.asStateFlow()
    private val noise = ProceduralNoiseEngine(viewModelScope)
    private val local = CustomAudioTrackPlayer()
    private var pendingPlayback: Job? = null
    private val mix = MutableStateFlow<Map<String, Float>>(emptyMap())
    val activeNoiseVolumes = mix.asStateFlow()
    private val audioId = MutableStateFlow<String?>(null)
    val activeCustomAudioId = audioId.asStateFlow()
    private val volume = MutableStateFlow(.35f)
    val customVolume = volume.asStateFlow()
    private var savedMix = mapOf("rain" to .35f)
    private var savedAudio: String? = null

    init {
        viewModelScope.launch {
            state.map { (it.running || it.paused) && it.phase == TimerPhase.FOCUS }.distinctUntilChanged().collect {
                if (!it) stopSound()
            }
        }
        viewModelScope.launch {
            customAudios.collect { list ->
                val id = audioId.value
                if (id != null && list.none { it.id == id }) playCustomAudio(null)
            }
        }
    }

    private fun intent(action: String) = Intent(context, FocusTimerService::class.java).setAction(action)
    private fun send(action: String, extras: Intent.() -> Unit = {}) {
        val session = state.value
        if (!session.active) return
        context.startService(intent(action).putExtra(FocusTimerService.EXTRA_SESSION, session.startedAtMillis).apply(extras))
    }

    fun start(target: FocusTarget) {
        if (state.value.active || target.task.isCompleted || target.subTodo?.isCompleted == true) return
        FocusTimerService.start(context, intent(FocusTimerService.ACTION_START).apply {
            putExtra(FocusTimerService.EXTRA_TASK_ID, target.task.id)
            target.subTodo?.let { putExtra(FocusTimerService.EXTRA_SUB_TODO_ID, it.id) }
        })
    }

    fun startFreeFocus(title: String = "自由专注", mode: String = "COUNTDOWN", minutes: Int = 25) {
        if (state.value.active) return
        FocusTimerService.start(context, intent(FocusTimerService.ACTION_START).apply {
            putExtra(FocusTimerService.EXTRA_TITLE, title)
            putExtra(FocusTimerService.EXTRA_MODE, mode)
            putExtra(FocusTimerService.EXTRA_DURATION, minutes.coerceIn(1, 180) * 60L)
        })
    }

    fun startChain(targets: List<FocusTarget>) {
        if (state.value.active || targets.isEmpty()) return
        FocusTimerService.start(context, intent(FocusTimerService.ACTION_START_CHAIN).apply {
            putStringArrayListExtra(FocusTimerService.EXTRA_CHAIN_IDS, ArrayList(targets.map { it.task.id }))
            putStringArrayListExtra(FocusTimerService.EXTRA_CHAIN_SUB_IDS, ArrayList(targets.map { it.subTodo?.id.orEmpty() }))
        })
    }

    fun pauseOrResume() = send(if (state.value.running) FocusTimerService.ACTION_PAUSE else FocusTimerService.ACTION_RESUME)
    fun finish(reason: String? = null, note: String? = null) = send(FocusTimerService.ACTION_FINISH) {
        putExtra(FocusTimerService.EXTRA_REASON, reason)
        putExtra(FocusTimerService.EXTRA_NOTE, note?.take(8000))
    }
    fun updateNote(note: String) = send(FocusTimerService.ACTION_UPDATE_NOTE) { putExtra(FocusTimerService.EXTRA_NOTE, note.take(8000)) }
    fun startBreak() = send(FocusTimerService.ACTION_START_BREAK)
    fun skipBreak() = send(FocusTimerService.ACTION_SKIP_BREAK)
    fun extendBreak() = send(FocusTimerService.ACTION_EXTEND_BREAK)
    fun nextInChain() = send(FocusTimerService.ACTION_NEXT_IN_CHAIN)
    fun dismissSummary() = send(FocusTimerService.ACTION_DISMISS_SUMMARY)
    fun nextQuote() { quote.value = TomatoQuotes.filterNot { it == quote.value }.random() }

    private fun update(block: (UserSettings) -> UserSettings) { viewModelScope.launch { preferences.update(block) } }
    fun setKeepScreenOn(enabled: Boolean) = update { it.copy(focusKeepScreenOn = enabled) }
    fun setClockStyle(style: String) = update { it.copy(focusClockStyle = style) }
    fun setFlipMode(mode: String) = update { it.copy(flipClockPrimaryMode = mode) }
    fun setFlipSeconds(show: Boolean) = update { it.copy(flipClockShowSeconds = show) }
    fun setFlipDark(dark: Boolean) = update { it.copy(flipClockDarkTheme = dark) }

    fun toggleLock() {
        val timer = state.value
        if ((!timer.running && !timer.paused) || timer.phase != TimerPhase.FOCUS) return
        when {
            lockActive.value -> {
                FocusLockService.stopForFocus(context)
                send(FocusTimerService.ACTION_LOCK_STATE) { putExtra(FocusTimerService.EXTRA_STRICT, false) }
            }
            !LockPermissionHelper.hasUsageAccess(context) -> LockPermissionHelper.openUsageAccess(context)
            !LockPermissionHelper.hasOverlay(context) -> LockPermissionHelper.openOverlaySettings(context)
            else -> {
                val seconds = if (timer.mode == TimingMode.COUNTDOWN) timer.remainingSeconds else timer.plannedDurationSeconds
                FocusLockService.startForFocus(context, ((seconds + 59) / 60).toInt().coerceIn(1, 240))
                send(FocusTimerService.ACTION_LOCK_STATE) { putExtra(FocusTimerService.EXTRA_STRICT, lockPolicy.strictMode()) }
            }
        }
    }

    private fun updateSoundRecord() {
        val dominant = mix.value.maxByOrNull { it.value }?.key ?: audioId.value?.let { "custom:$it" }
        send(FocusTimerService.ACTION_NOISE) { putExtra(FocusTimerService.EXTRA_NOISE, dominant) }
    }

    fun setTrackVolume(key: String, volume: Float) {
        if (!state.value.active) return
        val old = mix.value.maxByOrNull { it.value }?.key
        noise.setTrackVolume(key, volume)
        mix.value = noise.activeTracks()
        if (old != mix.value.maxByOrNull { it.value }?.key) updateSoundRecord()
    }

    fun playCustomAudio(id: String?) {
        stopCustomAudio()
        if (id == null || !state.value.active) {
            updateSoundRecord()
            return
        }
        val session = state.value.startedAtMillis
        pendingPlayback = viewModelScope.launch {
            // A private copy may have been removed since the picker was displayed.
            val file = media.observeFile("AUDIO", id).first()
            if (!state.value.active || state.value.startedAtMillis != session) return@launch
            if (file != null && customAudios.value.any { it.id == id && it.file == file }) {
                audioId.value = id
                local.play(file.absolutePath) {
                    audioId.value = null
                    updateSoundRecord()
                    Toast.makeText(context, "音频无法播放，请检查文件格式", Toast.LENGTH_SHORT).show()
                }
            } else Toast.makeText(context, "本地文件不存在，请重新导入", Toast.LENGTH_SHORT).show()
            updateSoundRecord()
        }
    }

    fun setCustomVolume(volume: Float) {
        this.volume.value = volume.coerceIn(0f, 1f)
        local.setVolume(this.volume.value)
    }

    fun toggleSound() {
        if (!state.value.active) return
        if (mix.value.isNotEmpty() || audioId.value != null) {
            savedMix = mix.value
            savedAudio = audioId.value
            stopSound()
            updateSoundRecord()
        } else {
            savedMix.forEach { (kind, gain) -> setTrackVolume(kind, gain) }
            savedAudio?.let(::playCustomAudio)
        }
    }

    private fun stopCustomAudio() {
        pendingPlayback?.cancel()
        local.release()
        audioId.value = null
    }

    private fun stopSound() {
        noise.stopAll()
        stopCustomAudio()
        mix.value = emptyMap()
    }

    override fun onCleared() { stopSound() }
}
