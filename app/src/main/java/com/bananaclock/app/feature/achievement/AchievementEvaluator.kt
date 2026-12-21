package com.bananaclock.app.feature.achievement

data class AchievementDefinition(val id: String, val title: String, val description: String, val target: Long, val metric: String)
data class AchievementProgress(val definition: AchievementDefinition, val current: Long, val unlockedAtMillis: Long?) {
    val unlocked: Boolean get() = unlockedAtMillis != null || current >= definition.target
    val fraction: Float get() = (current.toFloat() / definition.target.coerceAtLeast(1)).coerceIn(0f, 1f)
}
data class AchievementMetrics(
    val totalMinutes: Long = 0,
    val streakDays: Long = 0,
    val maxDailyMinutes: Long = 0,
    val wakeCheckins: Long = 0,
    val sleepCheckins: Long = 0,
    val completedWithoutInterruptionInARow: Long = 0,
    val habitStreak: Long = 0,
    val strictFocusSessions: Long = 0,
    val studyRoomFocusSessions: Long = 0,
)

object AchievementEvaluator {
    val catalog = listOf(
        AchievementDefinition("first_focus", "第一颗香蕉", "完成第一次专注", 1, "sessions"),
        AchievementDefinition("hour_1", "一小时起步", "累计专注 1 小时", 60, "minutes"),
        AchievementDefinition("hour_10", "专注新芽", "累计专注 10 小时", 600, "minutes"),
        AchievementDefinition("hour_50", "稳定前进", "累计专注 50 小时", 3_000, "minutes"),
        AchievementDefinition("hour_100", "百小时俱乐部", "累计专注 100 小时", 6_000, "minutes"),
        AchievementDefinition("hour_500", "深度投入", "累计专注 500 小时", 30_000, "minutes"),
        AchievementDefinition("hour_1000", "千小时旅程", "累计专注 1000 小时", 60_000, "minutes"),
        AchievementDefinition("hour_10000", "万小时征途", "累计专注 10000 小时", 600_000, "minutes"),
        AchievementDefinition("streak_3", "连续三天", "连续专注 3 天", 3, "streak"),
        AchievementDefinition("streak_7", "一周不断线", "连续专注 7 天", 7, "streak"),
        AchievementDefinition("streak_30", "月度同行者", "连续专注 30 天", 30, "streak"),
        AchievementDefinition("streak_100", "百日专注", "连续专注 100 天", 100, "streak"),
        AchievementDefinition("day_120", "今日有收获", "单日专注达到 2 小时", 120, "daily"),
        AchievementDefinition("day_240", "高效半日", "单日专注达到 4 小时", 240, "daily"),
        AchievementDefinition("day_480", "沉浸的一天", "单日专注达到 8 小时", 480, "daily"),
        AchievementDefinition("wake_7", "晨光来信", "起床打卡 7 次", 7, "wake"),
        AchievementDefinition("wake_30", "清晨骑士", "起床打卡 30 次", 30, "wake"),
        AchievementDefinition("sleep_7", "晚安练习", "睡前打卡 7 次", 7, "sleep"),
        AchievementDefinition("sleep_30", "规律作息", "睡前打卡 30 次", 30, "sleep"),
        AchievementDefinition("zero_5", "不被打断", "连续 5 次完整专注", 5, "zero"),
        AchievementDefinition("zero_20", "心流守护者", "连续 20 次完整专注", 20, "zero"),
        AchievementDefinition("habit_30", "习惯养成", "习惯连续打卡达到 30 天", 30, "habit"),
        AchievementDefinition("lock_10", "学霸模式先锋", "学霸模式下完成 10 次专注", 10, "lock"),
        AchievementDefinition("room_10", "自习室伙伴", "在自习室完成 10 次专注", 10, "room"),
    )

    fun evaluate(metrics: AchievementMetrics, completedSessions: Long, unlockedAt: Map<String, Long> = emptyMap()): List<AchievementProgress> = catalog.map { definition ->
        val current = when (definition.metric) {
            "sessions" -> completedSessions
            "minutes" -> metrics.totalMinutes
            "streak" -> metrics.streakDays
            "daily" -> metrics.maxDailyMinutes
            "wake" -> metrics.wakeCheckins
            "sleep" -> metrics.sleepCheckins
            "zero" -> metrics.completedWithoutInterruptionInARow
            "habit" -> metrics.habitStreak
            "lock" -> metrics.strictFocusSessions
            "room" -> metrics.studyRoomFocusSessions
            else -> 0
        }
        AchievementProgress(definition, current, unlockedAt[definition.id])
    }
}
