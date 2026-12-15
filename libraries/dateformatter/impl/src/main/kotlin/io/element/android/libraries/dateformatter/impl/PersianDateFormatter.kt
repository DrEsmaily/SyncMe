/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.element.android.libraries.dateformatter.impl

import android.icu.util.Calendar
import android.icu.util.TimeZone
import android.icu.util.ULocale
import dev.zacsweers.metro.Inject
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.toLocalDateTime

/** ICU's Persian chronology handles Nowruz and leap years; timestamps are interpreted in the device time zone. */
@Inject
class PersianDateFormatter(private val timezoneProvider: TimezoneProvider, private val clock: Clock) {
    internal data class Date(val year: Int, val month: Int, val day: Int, val weekday: Int, val hour: Int, val minute: Int)

    private data class TodaySnapshot(val epochMinute: Long, val zoneId: String, val date: Date)

    @Volatile
    private var cachedToday: TodaySnapshot? = null

    internal fun date(timestamp: Long): Date {
        val local = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(timezoneProvider.provide())
        val calendar = requireNotNull(persianCalendarThreadLocal.get())
        // Convert the already-local civil date at UTC noon, avoiding a second timezone/DST interpretation by ICU.
        calendar.timeInMillis = local.date.toEpochDays() * 86400000L + 43200000L
        return Date(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH),
            calendar.get(Calendar.DAY_OF_WEEK),
            local.hour,
            local.minute,
        )
    }

    private fun today(): Date {
        val nowMillis = clock.now().toEpochMilliseconds()
        val epochMinute = nowMillis / 60_000L
        val zoneId = timezoneProvider.provide().id
        val snapshot = cachedToday
        if (snapshot != null && snapshot.epochMinute == epochMinute && snapshot.zoneId == zoneId) {
            return snapshot.date
        }
        val computed = date(nowMillis)
        cachedToday = TodaySnapshot(epochMinute, zoneId, computed)
        return computed
    }

    internal val cacheKey: String get() {
        val today = today()
        return "${timezoneProvider.provide().id}:${today.year}-${today.month}-${today.day}"
    }

    fun format(timestamp: Long, mode: DateFormatterMode): String {
        val value = date(timestamp)
        val time = String.format(Locale.ROOT, "%02d:%02d", value.hour, value.minute)
        if (mode == DateFormatterMode.TimeOnly) return time
        val short = "${value.day} ${months[value.month]}"
        val full = "$short ${value.year}"
        return when (mode) {
            DateFormatterMode.Full -> "$full · $time"
            DateFormatterMode.Month -> "${months[value.month]} ${value.year}"
            DateFormatterMode.Day -> {
                val today = today()
                "${weekdays[value.weekday - 1]}, " + if (today.year == value.year) short else full
            }
            DateFormatterMode.TimeOrDate -> {
                val today = today()
                if (value.year == today.year && value.month == today.month && value.day == today.day) time
                else if (value.year == today.year) short else full
            }
            DateFormatterMode.TimeOnly -> time
        }
    }

    private companion object {
        val utcTimeZone: TimeZone = TimeZone.getTimeZone("UTC")
        val persianLocale = ULocale("en_US@calendar=persian")
        val persianCalendarThreadLocal = object : ThreadLocal<Calendar>() {
            override fun initialValue(): Calendar = Calendar.getInstance(utcTimeZone, persianLocale).also {
                check(it.type == "persian")
            }
        }
        val months = listOf("Farvardin", "Ordibehesht", "Khordad", "Tir", "Mordad", "Shahrivar", "Mehr", "Aban", "Azar", "Dey", "Bahman", "Esfand")
        val weekdays = listOf("Yekshanbe", "Doshanbe", "Seshanbe", "Chaharshanbe", "Panjshanbe", "Jome", "Shanbe")
    }
}
