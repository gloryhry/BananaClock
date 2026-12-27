package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class TaskGoalTest {
    private val parent = TodoItemEntity(id = "p", title = "阅读", manualGoalEnabled = false)
    private val first = SubTodoItemEntity(id = "a", todoId = "p", title = "第一章", goalTargetMinutes = 30)
    private val second = first.copy(id = "b", isCompleted = true, goalTargetMinutes = 90)
    private val children = listOf(first, second, first.copy(id = "c", goalTargetMinutes = null),
        first.copy(id = "d", isDeleted = true), first.copy(id = "e", todoId = "other"))

    @Test fun allTypesCanHaveNoGoalOrUseTheSumOrAnIndependentManualValue() {
        for (type in listOf("NORMAL", "HABIT", "GOAL")) {
            val auto = parent.copy(type = type)
            assertNull(auto.resolveGoal(emptyList()).effectiveMinutes)
            assertEquals(TaskGoal(null, 120), auto.resolveGoal(children))
            assertEquals(120L, auto.resolveGoal(children).effectiveMinutes)
            assertEquals(30L, auto.resolveGoal(listOf(first)).effectiveMinutes)
            val exact = auto.copy(manualGoalEnabled = true, goalTargetMinutes = 120)
            assertEquals(0L, exact.resolveGoal(children).shortfall)
            assertEquals(120L, exact.resolveGoal(listOf(first)).effectiveMinutes)
            assertEquals(150L, exact.copy(goalTargetMinutes = 150).resolveGoal(children).effectiveMinutes)
            val conflict = exact.copy(goalTargetMinutes = 90).resolveGoal(children)
            assertEquals(30L, conflict.shortfall)
            assertEquals(90, conflict.manualMinutes)
            assertEquals(120L, conflict.effectiveMinutes)
        }
    }

    @Test fun sumDoesNotOverflowIntOrClampToIndividualLimit() {
        val many = List(400) { first.copy(id = it.toString(), goalTargetMinutes = MAX_GOAL_MINUTES) }
        assertEquals(2_400_000_000L, parent.resolveGoal(many).effectiveMinutes)
        assertEquals(144_000_000_000L, TaskDurations.from(emptyList()).progress(parent, many).goalSeconds)
    }

    @Test fun onlyValidPositiveTargetsContribute() {
        val invalid = listOf(0, -1, MAX_GOAL_MINUTES + 1).map { first.copy(id = it.toString(), goalTargetMinutes = it) }
        assertNull(parent.resolveGoal(invalid).effectiveMinutes)
        assertEquals("1 小时 1 分钟", exactGoalText(61))
        assertEquals("2 小时", exactGoalText(120))
        assertEquals("1 分钟", exactGoalText(1))
    }

    @Test fun validatesIntegerMinutesAndDecimalHoursBeforeRounding() {
        assertEquals(90, GoalDraft(" 90 ", GoalUnit.MINUTE).minutes)
        for (unit in GoalUnit.entries) {
            val clear = GoalDraft(" ", unit)
            assertFalse(clear.invalid)
            assertNull(clear.minutes)
            assertTrue(clear.switchTo(GoalUnit.HOUR).text.isBlank())
            for (value in listOf("0", "-1", "+1", "NaN", "1e3", "12..3", "abc", "6000001")) {
                val draft = GoalDraft(value, unit)
                assertTrue(value, draft.invalid)
                assertEquals(draft, draft.switchTo(GoalUnit.MINUTE))
            }
        }
        assertTrue(GoalDraft("1.5", GoalUnit.MINUTE).invalid)
        assertEquals(MAX_GOAL_MINUTES, GoalDraft("6000000", GoalUnit.MINUTE).minutes)
        assertEquals(MAX_GOAL_MINUTES, GoalDraft("100000", GoalUnit.HOUR).minutes)
        assertTrue(GoalDraft("100000.0001", GoalUnit.HOUR).invalid)
        assertTrue(GoalDraft("0.0166", GoalUnit.HOUR).invalid)
        assertEquals(2, GoalDraft("0.025", GoalUnit.HOUR).minutes)
        assertEquals(90, GoalDraft("1,5", GoalUnit.HOUR).minutes)
        assertEquals(90, GoalDraft("1.5", GoalUnit.HOUR).minutes)
    }

    @Test fun repeatedUnitSwitchesAndRestoringDraftsKeepMinutesAndInvalidText() {
        assertEquals("1.5", second.goalDraft().switchTo(GoalUnit.HOUR).text)
        assertEquals(GoalUnit.HOUR, parent.copy(goalInputUnit = "unknown").goalDraft().unit)
        assertEquals(GoalUnit.MINUTE, first.copy(goalInputUnit = "unknown").goalDraft().unit)
        for (n in (1..120) + listOf(5999999, MAX_GOAL_MINUTES)) {
            var draft = GoalDraft.from(n, GoalUnit.MINUTE)
            repeat(5) { draft = draft.switchTo(GoalUnit.HOUR).switchTo(GoalUnit.MINUTE) }
            assertEquals(n, draft.minutes)
        }
        val drafts = mapOf("a" to GoalDraft("1..", GoalUnit.HOUR), "b" to second.goalDraft())
        assertEquals(drafts, Json.decodeFromString<Map<String, GoalDraft>>(Json.encodeToString(drafts)))
    }
}
