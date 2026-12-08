package me.rerere.rikkahub.workflow.trigger

import java.time.Duration
import java.time.ZonedDateTime

/**
 * Small cron dialect for workflow triggers:
 *  - 5-field UNIX cron: minute hour day-of-month month day-of-week
 *  - @hourly / @daily / @weekly
 *  - @every Ns / Nm / Nh
 *
 * Supports `*`, step values, lists, and ranges in each field. It intentionally does not try to
 * be a full cron implementation (no names, no step-on-range), keeping the dependency surface
 * at zero.
 */
object CronSchedule {
    fun next(expression: String, after: ZonedDateTime): ZonedDateTime? {
        val expr = expression.trim()
        if (expr.isEmpty()) return null
        if (expr.startsWith("@every ")) {
            val duration = parseEvery(expr.removePrefix("@every ").trim()) ?: return null
            return after.plus(duration)
        }
        when (expr.lowercase()) {
            "@hourly" -> return next("0 * * * *", after)
            "@daily", "@midnight" -> return next("0 0 * * *", after)
            "@weekly" -> return next("0 0 * * 0", after)
        }
        val fields = expr.split(Regex("\\s+"))
        if (fields.size != 5) return null
        val minutes = parseField(fields[0], 0..59) ?: return null
        val hours = parseField(fields[1], 0..23) ?: return null
        val days = parseField(fields[2], 1..31) ?: return null
        val months = parseField(fields[3], 1..12) ?: return null
        val weekdays = parseField(fields[4], 0..7) ?: return null
        val normalizedWeekdays = weekdays.map { if (it == 7) 0 else it }.toSet()

        var candidate = after.withSecond(0).withNano(0).plusMinutes(1)
        val limit = after.plusDays(366)
        while (!candidate.isAfter(limit)) {
            if (candidate.minute in minutes &&
                candidate.hour in hours &&
                candidate.dayOfMonth in days &&
                candidate.monthValue in months &&
                candidate.dayOfWeek.value % 7 in normalizedWeekdays
            ) {
                return candidate
            }
            candidate = candidate.plusMinutes(1)
        }
        return null
    }

    private fun parseEvery(raw: String): Duration? {
        val match = Regex("^(\\d+)([smh])$").find(raw.lowercase()) ?: return null
        val value = match.groupValues[1].toLongOrNull() ?: return null
        return when (match.groupValues[2]) {
            "s" -> Duration.ofSeconds(value)
            "m" -> Duration.ofMinutes(value)
            "h" -> Duration.ofHours(value)
            else -> null
        }
    }

    private fun parseField(raw: String, range: IntRange): Set<Int>? {
        val values = mutableSetOf<Int>()
        raw.split(',').forEach { part ->
            val token = part.trim()
            if (token.isEmpty()) return null
            when {
                token == "*" -> values += range
                token.startsWith("*/") -> {
                    val step = token.removePrefix("*/").toIntOrNull() ?: return null
                    if (step <= 0) return null
                    var value = range.first
                    while (value <= range.last) {
                        values += value
                        value += step
                    }
                }
                '-' in token -> {
                    val bounds = token.split('-', limit = 2)
                    val start = bounds[0].toIntOrNull() ?: return null
                    val end = bounds[1].toIntOrNull() ?: return null
                    if (start > end || start !in range || end !in range) return null
                    values += start..end
                }
                else -> {
                    val value = token.toIntOrNull() ?: return null
                    if (value !in range) return null
                    values += value
                }
            }
        }
        return values.takeIf { it.isNotEmpty() }
    }
}
