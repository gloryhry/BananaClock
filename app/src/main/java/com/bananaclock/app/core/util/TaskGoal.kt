package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable

const val MAX_GOAL_MINUTES = 6_000_000

enum class GoalUnit { MINUTE, HOUR }

private val hoursPattern = Regex("(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)")
private val minutesPerHour = BigDecimal.valueOf(60)
private val maxMinutes = BigDecimal.valueOf(MAX_GOAL_MINUTES.toLong())

/** Keep uncommitted input (including invalid text) separate from the persisted whole minutes. */
@Serializable
data class GoalDraft(val text: String, val unit: GoalUnit) {
    val minutes: Int? = parseMinutes(text.trim(), unit)
    val invalid: Boolean get() = text.isNotBlank() && minutes == null

    fun switchTo(next: GoalUnit): GoalDraft =
        if (invalid || next == unit) this else from(minutes, next)

    companion object {
        fun from(minutes: Int?, unit: GoalUnit): GoalDraft {
            // Four decimal hours resolve to better than 1/100 minute, even for 1 minute.
            val text = when {
                minutes == null -> ""
                unit == GoalUnit.MINUTE -> minutes.toString()
                else -> minutes.toBigDecimal().divide(minutesPerHour, 4, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString()
            }
            return GoalDraft(text, unit)
        }

        private fun parseMinutes(text: String, unit: GoalUnit): Int? {
            if (text.isEmpty()) return null
            if (unit == GoalUnit.MINUTE) {
                if (text.any { it !in '0'..'9' }) return null
                return text.toIntOrNull()?.takeIf { it in 1..MAX_GOAL_MINUTES }
            }
            if (!hoursPattern.matches(text)) return null
            val minutes = (text.replace(',', '.').toBigDecimalOrNull() ?: return null) * minutesPerHour
            if (minutes < BigDecimal.ONE || minutes > maxMinutes) return null
            return minutes.setScale(0, RoundingMode.HALF_UP).toInt()
        }
    }
}

fun TodoItemEntity.manualGoalMinutes(): Int? {
    val enabled = manualGoalEnabled ?: (type == "GOAL" || (type == "HABIT" && habitGoalEnabled))
    return goalTargetMinutes.takeIf { enabled && it in 1..MAX_GOAL_MINUTES }
}

fun TodoItemEntity.goalDraft() = GoalDraft.from(manualGoalMinutes(),
    if (goalInputUnit == GoalUnit.MINUTE.name) GoalUnit.MINUTE else GoalUnit.HOUR)

fun SubTodoItemEntity.goalDraft() = GoalDraft.from(goalTargetMinutes,
    if (goalInputUnit == GoalUnit.HOUR.name) GoalUnit.HOUR else GoalUnit.MINUTE)

data class TaskGoal(val manualMinutes: Int?, val childMinutes: Long) {
    val shortfall: Long get() = manualMinutes?.let { (childMinutes - it).coerceAtLeast(0L) } ?: 0L
    // Legacy or independently synced rows can conflict. Never rewrite the manual value on read.
    val effectiveMinutes: Long? get() = maxOf(manualMinutes?.toLong() ?: 0L, childMinutes).takeIf { it > 0L }
}

fun TodoItemEntity.resolveGoal(children: List<SubTodoItemEntity>): TaskGoal {
    val total = children.sumOf { child ->
        val value = child.goalTargetMinutes
        if (child.todoId == id && !child.isDeleted && value != null && value in 1..MAX_GOAL_MINUTES) value.toLong() else 0L
    }
    return TaskGoal(manualGoalMinutes(), total)
}

fun exactGoalText(minutes: Long): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0L -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}
