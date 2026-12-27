package com.bananaclock.app.feature.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bananaclock.app.core.designsystem.TomatoInputField
import com.bananaclock.app.core.designsystem.TomatoSegmentBar
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.GoalDraft
import com.bananaclock.app.core.util.GoalUnit
import com.bananaclock.app.core.util.TaskGoal
import com.bananaclock.app.core.util.exactGoalText
import com.bananaclock.app.data.repository.GoalSaveResult

@Composable
internal fun GoalDurationField(draft: GoalDraft, parent: Boolean = false, onChange: (GoalDraft) -> Unit) {
    val hours = draft.unit == GoalUnit.HOUR
    val colors = BananaTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (parent) "目标总时长（选填）" else "目标时长（选填）",
            style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            TomatoInputField(draft.text, { onChange(draft.copy(text = it)) },
                if (hours) "例如 1.5" else "例如 90", modifier = Modifier.weight(1f),
                keyboardType = if (hours) KeyboardType.Decimal else KeyboardType.Number)
            TomatoSegmentBar(listOf("分钟", "小时"), draft.unit.ordinal, { index ->
                val next = draft.switchTo(GoalUnit.entries[index])
                if (next != draft) onChange(next)
            }, Modifier.width(114.dp))
        }
        if (draft.invalid) {
            val range = if (hours) "请输入有效小时数（1 分钟至 100000 小时）" else "请输入 1 至 6000000 的整数分钟"
            Text("$range，或清空后切换单位。", color = colors.danger, fontSize = 12.sp)
        } else if (hours && draft.minutes != null) {
            Text("按 ${draft.minutes} 分钟计算", color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}

private fun exceededText(total: Long, shortfall: Long) =
    "子任务合计 ${exactGoalText(total)}，超出母任务目标 ${exactGoalText(shortfall)}。"

@Composable
internal fun GoalSummary(goal: TaskGoal, editingChild: Boolean = false) {
    val exceeded = goal.shortfall > 0
    val text = when {
        exceeded -> exceededText(goal.childMinutes, goal.shortfall) + if (editingChild) "请调低子任务目标或先修改母任务。" else "请提高或清空母任务目标，或调低子任务目标。"
        editingChild -> return
        goal.manualMinutes == null && goal.childMinutes == 0L -> "未设置目标。留空时自动汇总子任务目标。"
        goal.manualMinutes == null -> "自动汇总：${exactGoalText(goal.childMinutes)}"
        goal.childMinutes > 0 -> "子任务合计 ${exactGoalText(goal.childMinutes)}，母任务目标不能低于此值。"
        else -> return
    }
    Text(text, color = if (exceeded) BananaTheme.colors.danger else BananaTheme.colors.textSecondary, fontSize = 13.sp)
}

internal fun GoalSaveResult.errorText(): String? = when (this) {
    GoalSaveResult.Saved -> null
    GoalSaveResult.Stale -> "任务已变更，请重新打开编辑。"
    GoalSaveResult.Failed -> "保存失败，请重试。"
    is GoalSaveResult.Exceeded -> exceededText(totalMinutes, shortfall) + "请调整目标后重试。"
}
