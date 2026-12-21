package com.bananaclock.app.feature.studyroom

import com.bananaclock.app.data.local.entity.StudyRoomMemberEntity
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyRoomSimulatorTest {
    @Test fun hasFourPresetRoomsAndUniqueSixCharacterCode() {
        val simulator = StudyRoomSimulator(12)
        assertEquals(4, simulator.initialRooms().size)
        val code = simulator.joinCode(setOf("ABCDEF"))
        assertEquals(6, code.length)
        assertTrue(code !in setOf("ABCDEF"))
    }
    @Test fun evolutionAddsFocusMinutesAndRankingSorts() {
        val simulator = StudyRoomSimulator(42)
        val members = listOf(
            StudyRoomMemberEntity(id = "a", roomId = "r", displayName = "A", avatarSeed = 1, todayFocusMinutes = 20, totalFocusMinutes = 50, lastActiveMillis = 0),
            StudyRoomMemberEntity(id = "b", roomId = "r", displayName = "B", avatarSeed = 2, todayFocusMinutes = 50, totalFocusMinutes = 20, lastActiveMillis = 0),
        )
        val evolved = simulator.evolve(members, nowMillis = 180_000)
        assertTrue(evolved.all { it.todayFocusMinutes >= 20 })
        assertEquals("b", simulator.ranking(evolved).first().id)
        assertEquals("a", simulator.ranking(evolved, total = true).first().id)
    }

    @Test fun plazaExtendsOriginalRoomsAndClassifiesLegacyAndCustomRooms() {
        val simulator = StudyRoomSimulator()
        val plaza = simulator.plazaRooms()
        val original = simulator.initialRooms()
        assertEquals(listOf("room-exam", "room-code", "room-english", "room-night"), original.map { it.id })
        assertEquals(original, plaza.take(4))
        assertEquals(plaza.size, plaza.map { it.joinCode }.distinct().size)
        assertTrue(plaza.all { it.joinCode.length == 6 })
        assertEquals(listOf("考研", "编程", "阅读", "深夜"), original.map(simulator::classify))
        assertTrue(original.map(simulator::classify).all { category -> plaza.count { simulator.classify(it) == category } >= 2 })
        assertEquals("自定义", simulator.classify(original.first().copy(createdBySelf = true)))
        assertEquals("自定义", simulator.classify(original.first().copy(category = "自习")))
    }

    @Test fun refreshDoesNotDiscardPartialMinutesOrSimulateTheUsersTimer() {
        val simulator = StudyRoomSimulator()
        val peer = StudyRoomMemberEntity(id = "peer", roomId = "r", displayName = "同桌", avatarSeed = 0,
            status = "FOCUSING", todayFocusMinutes = 10, totalFocusMinutes = 25, lastActiveMillis = 0)
        val self = peer.copy(id = "self", displayName = "我", isSelf = true, status = "PAUSED")
        val original = listOf(peer, self)
        val partial = simulator.evolve(original, 35_000, ZoneOffset.UTC)
        assertEquals(original, partial)
        val refreshed = simulator.evolve(partial, 90_000, ZoneOffset.UTC)
        assertEquals(60_000L, refreshed.first().lastActiveMillis)
        val complete = simulator.evolve(refreshed, 120_000, ZoneOffset.UTC)
        assertEquals(12, complete.first().todayFocusMinutes)
        assertEquals(27, complete.first().totalFocusMinutes)
        assertEquals(self, complete.last())
        assertEquals(complete, simulator.evolve(complete, 120_000, ZoneOffset.UTC))
        assertEquals(complete, simulator.evolve(complete, 59_000, ZoneOffset.UTC))
    }

    @Test fun evolutionCountsFocusIntervalsRatherThanTheFinalStatus() {
        val simulator = StudyRoomSimulator()
        val peer = StudyRoomMemberEntity(roomId = "r", displayName = "同桌", avatarSeed = 0, lastActiveMillis = 0)
        fun advance(member: StudyRoomMemberEntity, minute: Int) =
            simulator.evolve(listOf(member), minute * 60_000L, ZoneOffset.UTC).single()
        val resting = advance(peer, 6)
        assertEquals("RESTING", resting.status)
        assertEquals(6, resting.todayFocusMinutes)
        val away = advance(resting, 8)
        assertEquals("IDLE", away.status)
        assertEquals(6, away.totalFocusMinutes)
        val returned = advance(away, 9)
        assertEquals("FOCUSING", returned.status)
        assertEquals(advance(peer, 9), returned)
        assertEquals(12, advance(returned, 18).totalFocusMinutes)
    }

    @Test fun midnightResetsDailyMinutesWithoutResettingTheTotal() {
        val simulator = StudyRoomSimulator()
        val peer = StudyRoomMemberEntity(roomId = "r", displayName = "同桌", avatarSeed = 0,
            todayFocusMinutes = 80, totalFocusMinutes = 400, lastActiveMillis = 1438 * 60_000L)
        val nextDay = simulator.evolve(listOf(peer), 1442 * 60_000L, ZoneOffset.UTC).single()
        assertEquals(2, nextDay.todayFocusMinutes)
        assertEquals(402, nextDay.totalFocusMinutes)
    }

    @Test fun localJoinIsCaseInsensitiveAndReturnsTheJoinedRoom() = runBlocking {
        val source = LocalSimulatedStudyRoomDataSource()
        val joined = requireNotNull(source.joinRoom(" banana "))
        assertTrue(joined.isJoined)
        assertEquals(joined, source.listRooms().single { it.id == joined.id })
        val created = source.createRoom(" 早读 ", "每天读两页", "自定义", 45)
        assertEquals("早读", created.name)
        assertEquals(created, source.joinRoom(created.joinCode))
        assertTrue(created.createdBySelf)
    }

    @Test fun generatedCodesSupportMoreThanThirtyTwoLocalRooms() {
        val simulator = StudyRoomSimulator(-42)
        val codes = mutableSetOf<String>()
        repeat(64) { assertTrue(codes.add(simulator.joinCode(codes))) }
    }
}
