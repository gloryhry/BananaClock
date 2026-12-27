package com.bananaclock.app.feature.lock

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bananaclock.app.data.local.dao.LockScheduleDao
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import com.bananaclock.app.service.LockScheduleCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.Collator
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@HiltViewModel
class LockViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val schedulesDao: LockScheduleDao,
    private val coordinator: LockScheduleCoordinator,
    private val policy: LockPolicyStore,
) : ViewModel() {
    val schedules = schedulesDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val mutableAllowed = MutableStateFlow(policy.allowedPackages())
    val allowed = mutableAllowed.asStateFlow()
    private val mutableStrict = MutableStateFlow(policy.strictMode())
    val strict = mutableStrict.asStateFlow()
    private val mutableApps = MutableStateFlow<List<LaunchableApp>>(emptyList())
    val apps = mutableApps.asStateFlow()
    private val loading = MutableStateFlow(false)
    val loadingApps = loading.asStateFlow()
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()
    private var appQuery: Job? = null
    private val scheduleWrites = Mutex()
    private var exactAlarmGranted: Boolean? = null

    fun loadApps() {
        if (appQuery?.isActive == true) return
        appQuery = viewModelScope.launch {
            loading.value = true
            try {
                mutableApps.value = withContext(Dispatchers.IO) {
                    val pm = context.packageManager
                    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    val collator = Collator.getInstance()
                    @Suppress("DEPRECATION")
                    val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                    resolved.mapNotNull { info ->
                        ensureActive()
                        val activity = info.activityInfo ?: return@mapNotNull null
                        val pkg = activity.packageName
                        if (pkg == context.packageName || !activity.exported || !activity.enabled) return@mapNotNull null
                        val label = runCatching { info.loadLabel(pm).toString().trim() }.getOrNull().orEmpty()
                        val flags = activity.applicationInfo.flags
                        LaunchableApp(pkg, label.ifBlank { pkg }, flags and SYSTEM_FLAGS != 0)
                    }.distinctBy { it.packageName }.sortedWith { a, b -> collator.compare(a.label, b.label) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notices.trySend("未能读取应用列表，请稍后重试")
            } finally {
                loading.value = false
            }
        }
    }

    fun setAllowed(packageName: String, enabled: Boolean) {
        val current = mutableAllowed.value
        val next = if (enabled) current + packageName else current - packageName
        policy.setAllowedPackages(next)
        mutableAllowed.value = next
    }

    fun setStrict(enabled: Boolean) {
        policy.setStrictMode(enabled)
        mutableStrict.value = enabled
    }

    fun saveSchedule(item: LockScheduleEntity) {
        if (item.name.isBlank() || item.daysOfWeekMask !in 1..127 ||
            item.startMinutesOfDay !in 0..1439 || item.endMinutesOfDay !in 0..1439 ||
            item.startMinutesOfDay == item.endMinutesOfDay
        ) {
            notices.trySend("请检查名称、时间和重复日期")
            return
        }
        persist(item.copy(name = item.name.trim()))
    }

    fun setScheduleEnabled(item: LockScheduleEntity, enabled: Boolean) {
        if (enabled) saveSchedule(item.copy(isEnabled = true)) else persist(item.copy(isEnabled = false))
    }

    fun deleteSchedule(item: LockScheduleEntity) = persist(item.copy(isDeleted = true))

    private fun persist(item: LockScheduleEntity) {
        updateAlarms {
            val updated = item.copy(updatedAt = System.currentTimeMillis())
            schedulesDao.upsert(updated)
            coordinator.reconcile(setOf(updated.id))
        }
    }

    // Replacing an inexact alarm after a settings round trip requires scheduling it again.
    fun onAlarmPermissionChanged(granted: Boolean) {
        val previous = exactAlarmGranted
        exactAlarmGranted = granted
        if (previous != granted) {
            // Revoking exact-alarm access can kill the process and cancel alarms. Reconcile on first entry too.
            updateAlarms { coordinator.reconcileAll() }
        }
    }

    private fun updateAlarms(block: suspend () -> LockScheduleCoordinator.Result) {
        viewModelScope.launch {
            try {
                scheduleWrites.withLock {
                    val result = withContext(Dispatchers.IO) { block() }
                    result.warnings.forEach { notices.trySend(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notices.trySend("定时锁机更新失败，请检查系统闹钟权限后重试")
            }
        }
    }

    private companion object {
        const val SYSTEM_FLAGS = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
    }
}

data class LaunchableApp(val packageName: String, val label: String, val isSystem: Boolean = false)

/** Shared by the picker and the service. Never retain a Context or an entire list of drawables. */
internal object LockAppIcons {
    private val cache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun load(context: Context, packageName: String): Bitmap? = withContext(Dispatchers.IO) {
        val size = (context.resources.displayMetrics.density * 44).roundToInt().coerceIn(36, 192)
        val pm = context.packageManager
        try {
            @Suppress("DEPRECATION")
            val info = pm.getApplicationInfo(packageName, 0)
            val key = "$packageName:${info.sourceDir}:$size"
            cache.get(key) ?: info.loadIcon(pm).toBitmap(size, size, Bitmap.Config.ARGB_8888).also {
                cache.put(key, it)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null // Uninstalled between the launcher query and binding the row.
        } catch (_: RuntimeException) {
            null // A broken third-party icon must not take down the reminder.
        }
    }
}
