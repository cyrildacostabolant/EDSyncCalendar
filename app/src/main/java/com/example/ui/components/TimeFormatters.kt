package com.example.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeFormatters {
    private val frenchFullDate = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
    private val frenchShortDay = DateTimeFormatter.ofPattern("EEE", Locale.FRENCH)
    private val frenchShortDate = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)
    private val frenchTime = DateTimeFormatter.ofPattern("HH:mm", Locale.FRENCH)

    fun formatRelativeMillis(millis: Long): String {
        if (millis <= 0L) return "Jamais vérifié"
        val diffSec = ((System.currentTimeMillis() - millis) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "À l'instant"
            diffSec < 3600L -> "Il y a ${diffSec / 60L} min"
            diffSec < 86400L -> "Il y a ${diffSec / 3600L} h"
            else -> {
                val zdt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
                "${zdt.toLocalDate()} à ${zdt.format(frenchTime)}"
            }
        }
    }

    fun formatTimestampClock(millis: Long): String {
        if (millis <= 0L) return "—"
        val zdt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        val today = LocalDate.now()
        val datePrefix = when (zdt.toLocalDate()) {
            today -> "Aujourd'hui"
            today.minusDays(1) -> "Hier"
            else -> zdt.toLocalDate().format(frenchShortDate)
        }
        return "$datePrefix à ${zdt.format(frenchTime)}"
    }

    fun formatFullDayTitle(date: LocalDate): String {
        val today = LocalDate.now()
        return when (date) {
            today -> "Aujourd'hui • ${date.format(frenchFullDate)}"
            today.plusDays(1) -> "Demain • ${date.format(frenchFullDate)}"
            else -> date.format(frenchFullDate).replaceFirstChar { it.titlecase(Locale.FRENCH) }
        }
    }

    fun formatShortWeekDay(date: LocalDate): String {
        return date.format(frenchShortDay)
            .replace(".", "")
            .take(3)
            .replaceFirstChar { it.titlecase(Locale.FRENCH) }
    }
}
