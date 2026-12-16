package com.example

import com.example.data.local.ChangeType
import com.example.data.local.LessonSnapshotEntity
import com.example.domain.TimetableDiffEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimetableDiffEngineTest {

    private fun lesson(
        id: Long,
        date: String = "2026-12-09",
        startTime: String = "08:00",
        endTime: String = "09:00",
        subject: String = "Mathématiques",
        teacher: String = "M. Martin",
        room: String = "B102",
        isCancelled: Boolean = false,
        isModified: Boolean = false,
        typeCours: String = "COURS"
    ) = LessonSnapshotEntity(
        snapshotKey = "1_id_$id",
        eleveId = 1,
        lessonId = id,
        date = date,
        startDateTime = "$date $startTime",
        endDateTime = "$date $endTime",
        startTime = startTime,
        endTime = endTime,
        subject = subject,
        codeMatiere = "MATH",
        teacher = teacher,
        room = room,
        colorHex = "#1D4ED8",
        isCancelled = isCancelled,
        isModified = isModified,
        typeCours = typeCours,
        groupe = "",
        updatedAt = 1000L
    )

    @Test
    fun initialSyncProducesNoAlertSpam() {
        val current = listOf(lesson(id = 101), lesson(id = 102, isCancelled = true))
        val changes = TimetableDiffEngine.computeChanges(
            eleveId = 1,
            eleveName = "Lucas",
            previousLessons = emptyList(),
            newLessons = current,
            isInitialSync = true,
            detectedAt = 2000L
        )
        assertTrue(changes.isEmpty())
    }

    @Test
    fun detectsCancellationRoomChangeTimeShiftAndAddition() {
        val prev = listOf(
            lesson(id = 1, subject = "Mathématiques", isCancelled = false),
            lesson(id = 2, subject = "Histoire", startTime = "09:00", endTime = "10:00", room = "A12"),
            lesson(id = 3, subject = "Anglais", startTime = "10:00", endTime = "11:00", room = "C03")
        )
        val curr = listOf(
            lesson(id = 1, subject = "Mathématiques", isCancelled = true),
            lesson(id = 2, subject = "Histoire", startTime = "09:00", endTime = "10:00", room = "B204"),
            lesson(id = 3, subject = "Anglais", startTime = "11:00", endTime = "12:00", room = "C03"),
            lesson(id = 4, subject = "EPS", startTime = "14:00", endTime = "15:00", room = "Gymnase")
        )

        val changes = TimetableDiffEngine.computeChanges(
            eleveId = 1,
            eleveName = "Lucas",
            previousLessons = prev,
            newLessons = curr,
            isInitialSync = false,
            detectedAt = 5000L
        )

        assertEquals(4, changes.size)
        assertEquals(ChangeType.CANCELLED, changes[0].changeType)
        assertEquals(ChangeType.ROOM_CHANGED, changes[1].changeType)
        assertEquals(ChangeType.TIME_CHANGED, changes[2].changeType)
        assertEquals(ChangeType.ADDED, changes[3].changeType)
    }

    @Test
    fun detectsRemovedLessonAsCancellation() {
        val prev = listOf(lesson(id = 10, subject = "Physique-Chimie"))
        val changes = TimetableDiffEngine.computeChanges(
            eleveId = 1,
            eleveName = "Lucas",
            previousLessons = prev,
            newLessons = emptyList(),
            isInitialSync = false,
            detectedAt = 6000L
        )

        assertEquals(1, changes.size)
        assertEquals(ChangeType.CANCELLED, changes.first().changeType)
        assertTrue(changes.first().summary.contains("Physique-Chimie"))
    }

    @Test
    fun ignoresNewlyEnteredHorizonDayLessons() {
        val prev = listOf(
            lesson(id = 1, date = "2026-12-24", subject = "Mathématiques")
        )
        val curr = listOf(
            lesson(id = 1, date = "2026-12-24", subject = "Mathématiques"),
            lesson(id = 2, date = "2026-12-24", subject = "SVT"),
            lesson(id = 3, date = "2026-12-25", subject = "Français"),
            lesson(id = 4, date = "2026-12-26", subject = "Anglais")
        )

        val changes = TimetableDiffEngine.computeChanges(
            eleveId = 1,
            eleveName = "Lucas",
            previousLessons = prev,
            newLessons = curr,
            isInitialSync = false,
            detectedAt = 7000L,
            previouslyBaselinedMaxDate = "2026-12-24"
        )

        assertEquals(1, changes.size)
        assertEquals("SVT", changes.first().subject)
    }

    @Test
    fun ignoresCongesAndHolidayEntries() {
        val prev = listOf(
            lesson(id = 1, date = "2026-12-23", subject = "Mathématiques")
        )
        val curr = listOf(
            lesson(id = 1, date = "2026-12-23", subject = "Mathématiques"),
            lesson(id = 2, date = "2026-12-24", subject = "CONGÉS", startTime = "00:00", endTime = "23:59"),
            lesson(id = 3, date = "2026-12-24", subject = "Vacances de Noël", typeCours = "CONGES")
        )

        val changes = TimetableDiffEngine.computeChanges(
            eleveId = 1,
            eleveName = "Lucas",
            previousLessons = prev,
            newLessons = curr,
            isInitialSync = false,
            detectedAt = 8000L,
            previouslyBaselinedMaxDate = "2026-12-24"
        )

        assertTrue(changes.isEmpty())
    }
}
