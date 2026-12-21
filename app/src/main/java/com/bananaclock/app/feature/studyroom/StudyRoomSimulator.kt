package com.bananaclock.app.feature.studyroom

import com.bananaclock.app.data.local.dao.StudyRoomDao
import com.bananaclock.app.data.local.entity.StudyRoomEntity
import com.bananaclock.app.data.local.entity.StudyRoomMemberEntity
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal val roomCategories = listOf("全部", "考研", "编程", "阅读", "深夜", "自定义")
private const val MINUTE = 60_000L

interface StudyRoomRemoteDataSource {
    suspend fun listRooms(): List<StudyRoomEntity>
    suspend fun members(roomId: String): List<StudyRoomMemberEntity>
    suspend fun createRoom(name: String, slogan: String, category: String, targetDailyMinutes: Int): StudyRoomEntity
    suspend fun joinRoom(code: String): StudyRoomEntity?
    suspend fun encourage(roomId: String, memberId: String): Boolean
}

class StudyRoomSimulator(private val seed: Int = 2026) {
    private val presets = listOf(
        StudyRoomEntity(id = "room-exam", name = "考研冲刺自习室", joinCode = "BANANA", slogan = "今天也要比昨天多坚持一点", category = "考试", targetDailyMinutes = 240),
        StudyRoomEntity(id = "room-code", name = "独立开发与编程屋", joinCode = "KOTLIN", slogan = "安静写代码，认真做产品", category = "编程", targetDailyMinutes = 180),
        StudyRoomEntity(id = "room-english", name = "英语沉浸阅读角", joinCode = "FOCUS1", slogan = "一次读好一页书", category = "阅读", targetDailyMinutes = 120),
        StudyRoomEntity(id = "room-night", name = "深夜静修馆", joinCode = "NIGHT8", slogan = "夜深了，心要静", category = "深夜", targetDailyMinutes = 180),
        StudyRoomEntity(id = "room-math", name = "考研数学研习社", joinCode = "MATH25", slogan = "独立思考，再对答案", category = "考研", targetDailyMinutes = 150),
        StudyRoomEntity(id = "room-algorithm", name = "算法练习小组", joinCode = "CODE88", slogan = "从写出第一行开始", category = "编程", targetDailyMinutes = 90),
        StudyRoomEntity(id = "room-library", name = "窗边图书馆", joinCode = "BOOK42", slogan = "留一段不被打扰的阅读时间", category = "阅读", targetDailyMinutes = 60),
        StudyRoomEntity(id = "room-moon", name = "月光下的书桌", joinCode = "MOON66", slogan = "整理今天的收获，然后好好休息", category = "深夜", targetDailyMinutes = 45),
    )

    fun initialRooms(): List<StudyRoomEntity> = presets.take(4)
    fun plazaRooms(): List<StudyRoomEntity> = presets

    fun classify(room: StudyRoomEntity): String = when {
        room.createdBySelf -> "自定义"
        room.category == "考试" || room.category == "考研" -> "考研"
        room.category in listOf("编程", "阅读", "深夜") -> room.category
        else -> "自定义"
    }

    fun initialMembers(roomId: String, nowMillis: Long = System.currentTimeMillis()): List<StudyRoomMemberEntity> {
        val names = listOf("小柚子", "橘子汽水", "慢慢来", "晴天", "一页书", "小树洞", "麦芽", "林间风", "知夏", "阿青", "小北", "青柠")
        val tasks = when (presets.find { it.id == roomId }?.let(::classify)) {
            "考研" -> listOf("数学真题", "英语精读", "整理错题", "专业课复习")
            "编程" -> listOf("写单元测试", "阅读源码", "算法练习", "开发新功能")
            "阅读" -> listOf("精读原文", "读书笔记", "词汇复习", "文献阅读")
            "深夜" -> listOf("整理笔记", "每日复盘", "睡前阅读", "明日计划")
            else -> listOf("自主学习", "整理笔记", "阅读", "课后复习")
        }
        val random = Random(seed xor roomId.hashCode())
        val anchor = Math.floorDiv(nowMillis, MINUTE) * MINUTE
        val minuteOfDay = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay() / 60
        val startSeed = random.nextInt(100_000)
        return names.shuffled(random).take(random.nextInt(5, 9)).mapIndexed { index, name ->
            val avatar = startSeed + index * 5
            val minutes = random.nextInt(30, 210).coerceAtMost(minuteOfDay)
            StudyRoomMemberEntity(
                id = "$roomId-seat-$index", roomId = roomId, displayName = name, avatarSeed = avatar,
                status = status(anchor, avatar), currentTaskTitle = tasks.random(random),
                todayFocusMinutes = minutes, totalFocusMinutes = random.nextInt(240, 3600) + minutes,
                lastActiveMillis = anchor, updatedAt = anchor,
            )
        }
    }

    // Nine-minute cycles: six minutes at the desk, two resting and one away.
    private fun phase(millis: Long, avatar: Int) = Math.floorMod(Math.floorDiv(millis, MINUTE) + avatar, 9L).toInt()
    private fun status(millis: Long, avatar: Int) = when (phase(millis, avatar)) {
        in 0..5 -> "FOCUSING"
        6, 7 -> "RESTING"
        else -> "IDLE"
    }

    private fun focusedMinutes(start: Long, minutes: Long, avatar: Int): Int {
        val first = phase(start, avatar)
        val tail = (0 until (minutes % 9).toInt()).count { (first + it) % 9 < 6 }
        return (minutes / 9 * 6 + tail).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun evolve(
        members: List<StudyRoomMemberEntity>, nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
    ): List<StudyRoomMemberEntity> {
        val dayStart = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        return members.map { member ->
            val start = member.lastActiveMillis
            if (member.isSelf || nowMillis <= start) return@map member
            val elapsed = (nowMillis - start) / MINUTE
            if (elapsed == 0L && start >= dayStart) return@map member
            // Keep fractional minutes across refreshes; count each elapsed interval in its own phase.
            val anchor = start + elapsed * MINUTE
            val earned = focusedMinutes(start, elapsed, member.avatarSeed)
            val today = if (start >= dayStart) member.todayFocusMinutes + earned else {
                val sinceMidnight = (nowMillis - dayStart) / MINUTE
                focusedMinutes(dayStart, sinceMidnight, member.avatarSeed)
            }
            member.copy(
                status = status(anchor, member.avatarSeed), todayFocusMinutes = today,
                totalFocusMinutes = member.totalFocusMinutes + earned, lastActiveMillis = anchor,
            )
        }
    }

    fun ranking(members: List<StudyRoomMemberEntity>, total: Boolean = false): List<StudyRoomMemberEntity> =
        members.sortedWith(compareByDescending<StudyRoomMemberEntity> {
            if (total) it.totalFocusMinutes else it.todayFocusMinutes
        }.thenBy { it.displayName }.thenBy { it.id })

    fun joinCode(existing: Set<String> = emptySet()): String {
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val taken = existing.mapTo(mutableSetOf()) { it.uppercase() }
        // A six-digit base-32 counter visits every code, not just 32 rotations of the alphabet.
        val first = Random(seed).nextInt(1 shl 30)
        for (offset in 0..taken.size) {
            var value = first + offset
            val code = buildString(6) {
                repeat(6) { append(letters[value and 31]); value = value ushr 5 }
            }
            if (code !in taken) return code
        }
        error("没有可用的加入码")
    }
}

/** Only memberships and user-created rooms are durable. Simulated desks never enter the user's focus history. */
class LocalSimulatedStudyRoomDataSource(
    private val simulator: StudyRoomSimulator = StudyRoomSimulator(),
    private val dao: StudyRoomDao? = null,
) : StudyRoomRemoteDataSource {
    private val localRooms = MutableStateFlow<List<StudyRoomEntity>>(emptyList())
    private val classmates = mutableMapOf<String, List<StudyRoomMemberEntity>>()
    val rooms = (dao?.observeAll() ?: localRooms).map { saved ->
        (saved + simulator.plazaRooms()).distinctBy { it.id }.sortedByDescending { it.isJoined }
    }

    override suspend fun listRooms(): List<StudyRoomEntity> = rooms.first()

    override suspend fun members(roomId: String): List<StudyRoomMemberEntity> {
        val now = System.currentTimeMillis()
        val previous = classmates[roomId] ?: simulator.initialMembers(roomId, now)
        return simulator.evolve(previous, now).also { classmates[roomId] = it }
    }

    private suspend fun save(room: StudyRoomEntity) {
        if (dao != null) dao.upsert(room)
        else localRooms.value = localRooms.value.filterNot { it.id == room.id } + room
    }

    override suspend fun createRoom(name: String, slogan: String, category: String, targetDailyMinutes: Int): StudyRoomEntity {
        val room = StudyRoomEntity(
            name = name.trim().ifBlank { "我的自习室" }, joinCode = simulator.joinCode(listRooms().map { it.joinCode }.toSet()),
            slogan = slogan.trim().ifBlank { "今天也要专注一点" }, category = category,
            targetDailyMinutes = targetDailyMinutes.coerceIn(1, 1440), isJoined = true, createdBySelf = true,
        )
        save(room)
        return room
    }

    override suspend fun joinRoom(code: String): StudyRoomEntity? {
        val room = listRooms().find { it.joinCode.equals(code.trim(), ignoreCase = true) } ?: return null
        return enter(room)
    }

    suspend fun enter(room: StudyRoomEntity): StudyRoomEntity {
        if (room.isJoined) return room
        val joined = room.copy(isJoined = true, updatedAt = System.currentTimeMillis())
        save(joined)
        return joined
    }

    override suspend fun encourage(roomId: String, memberId: String): Boolean =
        classmates[roomId].orEmpty().any { it.id == memberId && !it.isSelf }
}
