package com.bananaclock.app.core.util

import java.time.LocalDate
import java.time.temporal.ChronoUnit

object RepeatRuleCalculator {
    private val reviewDays = setOf(0L, 1L, 2L, 4L, 7L, 15L, 30L)

    fun describe(rule: String): String = when {
        rule == "DAILY" -> "每天"
        rule == "EBBINGHAUS" -> "艾宾浩斯复习"
        rule.startsWith("WEEKLY:") -> "每周" + rule.substringAfter(':').split(',')
            .mapNotNull { it.toIntOrNull()?.let { day -> "一二三四五六日".getOrNull(day - 1) } }.joinToString("、")
        rule.startsWith("MONTHLY:") -> "每月 ${rule.substringAfter(':')} 日"
        rule.startsWith("INTERVAL:") -> "每 ${rule.substringAfter(':')} 天"
        else -> "不重复"
    }

    /** Rule formats: NONE, DAILY, WEEKLY:1,2,5 (ISO weekdays), MONTHLY:15, INTERVAL:n. */
    fun occursOn(rule: String, startDate: LocalDate, date: LocalDate): Boolean {
        if (date.isBefore(startDate)) return false
        return when {
            rule == "NONE" -> date == startDate
            rule == "DAILY" -> true
            rule == "EBBINGHAUS" -> ChronoUnit.DAYS.between(startDate, date) in reviewDays
            rule.startsWith("WEEKLY:") -> rule.substringAfter(':').split(',').mapNotNull(String::toIntOrNull).contains(date.dayOfWeek.value)
            rule.startsWith("MONTHLY:") -> rule.substringAfter(':').toIntOrNull() == date.dayOfMonth
            rule.startsWith("INTERVAL:") -> {
                val interval = rule.substringAfter(':').toLongOrNull() ?: return false
                interval > 0 && ChronoUnit.DAYS.between(startDate, date) % interval == 0L
            }
            else -> false
        }
    }
}
