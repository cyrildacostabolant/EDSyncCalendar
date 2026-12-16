package com.example.domain

import com.example.data.local.ChangeType
import com.example.data.local.LessonSnapshotEntity
import com.example.data.local.ScheduleChangeEntity
import com.example.data.remote.RemoteLesson
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimetableDiffEngine {

    private val frenchDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH)

    private val combiningMarksRegex = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun toSnapshotEntities(
        eleveId: Int,
        remoteLessons: List<RemoteLesson>,
        updatedAt: Long
    ): List<LessonSnapshotEntity> {
        return remoteLessons.map { lesson ->
            val date = lesson.startDateTime.take(10)
            val startTime = lesson.startDateTime.drop(11).take(5).ifBlank { "00:00" }
            val endTime = lesson.endDateTime.drop(11).take(5).ifBlank { "00:00" }
            val key = if (lesson.id > 0L) {
                "${eleveId}_id_${lesson.id}"
            } else {
                "${eleveId}_${lesson.startDateTime}_${lesson.subject}"
            }
            LessonSnapshotEntity(
                snapshotKey = key,
                eleveId = eleveId,
                lessonId = lesson.id,
                date = date,
                startDateTime = lesson.startDateTime,
                endDateTime = lesson.endDateTime,
                startTime = startTime,
                endTime = endTime,
                subject = lesson.subject,
                codeMatiere = lesson.codeMatiere,
                teacher = lesson.teacher,
                room = lesson.room,
                colorHex = lesson.colorHex,
                isCancelled = lesson.isCancelled,
                isModified = lesson.isModified,
                typeCours = lesson.typeCours,
                groupe = lesson.groupe,
                updatedAt = updatedAt
            )
        }
    }

    fun isIgnoredNonCourse(lesson: LessonSnapshotEntity): Boolean {
        val normType = normalize(lesson.typeCours)
        if (normType == "conges" || normType == "conge" || normType == "ferie" || normType == "vacances") {
            return true
        }
        val normSubject = normalize(lesson.subject)
        return normSubject == "conge" ||
            normSubject == "conges" ||
            normSubject.startsWith("conges ") ||
            normSubject.startsWith("conge ") ||
            normSubject == "vacances" ||
            normSubject.startsWith("vacances ") ||
            normSubject == "jour ferie" ||
            normSubject == "jours feries"
    }

    fun computeChanges(
        eleveId: Int,
        eleveName: String,
        previousLessons: List<LessonSnapshotEntity>,
        newLessons: List<LessonSnapshotEntity>,
        isInitialSync: Boolean,
        detectedAt: Long,
        previouslyBaselinedMaxDate: String? = null
    ): List<ScheduleChangeEntity> {
        if (isInitialSync) {
            return emptyList()
        }

        val filteredPrev = previousLessons.filterNot(::isIgnoredNonCourse)
        val filteredNew = newLessons.filterNot(::isIgnoredNonCourse)

        val changes = mutableListOf<ScheduleChangeEntity>()
        val matchedNewKeys = mutableSetOf<String>()

        val newByLessonId = filteredNew
            .filter { it.lessonId > 0L }
            .associateBy { it.lessonId }

        val newByFallback = filteredNew.groupBy { fallbackSignature(it) }

        for (prev in filteredPrev) {
            val match = when {
                prev.lessonId > 0L && newByLessonId.containsKey(prev.lessonId) ->
                    newByLessonId[prev.lessonId]
                else ->
                    newByFallback[fallbackSignature(prev)]?.firstOrNull { it.snapshotKey !in matchedNewKeys }
            }

            if (match == null) {
                if (!prev.isCancelled &&
                    (previouslyBaselinedMaxDate == null || prev.date <= previouslyBaselinedMaxDate)
                ) {
                    changes.add(
                        ScheduleChangeEntity(
                            eleveId = eleveId,
                            eleveName = eleveName,
                            detectedAt = detectedAt,
                            lessonDate = prev.date,
                            startTime = prev.startTime,
                            endTime = prev.endTime,
                            subject = prev.subject,
                            changeType = ChangeType.CANCELLED,
                            summary = "Cours supprimé : ${prev.subject}",
                            details = "${formatDateFr(prev.date)} • ${prev.startTime}–${prev.endTime} retiré de l'emploi du temps"
                        )
                    )
                }
                continue
            }

            matchedNewKeys.add(match.snapshotKey)
            val dateLabel = formatDateFr(match.date)

            // 1. Cancellation / reinstatement check
            if (!prev.isCancelled && match.isCancelled) {
                val teacherSuffix = if (match.teacher.isNotBlank()) " • ${match.teacher}" else ""
                changes.add(
                    ScheduleChangeEntity(
                        eleveId = eleveId,
                        eleveName = eleveName,
                        detectedAt = detectedAt,
                        lessonDate = match.date,
                        startTime = match.startTime,
                        endTime = match.endTime,
                        subject = match.subject,
                        changeType = ChangeType.CANCELLED,
                        summary = "Cours annulé : ${match.subject}",
                        details = "$dateLabel • ${match.startTime}–${match.endTime}$teacherSuffix"
                    )
                )
                continue
            } else if (prev.isCancelled && !match.isCancelled) {
                changes.add(
                    ScheduleChangeEntity(
                        eleveId = eleveId,
                        eleveName = eleveName,
                        detectedAt = detectedAt,
                        lessonDate = match.date,
                        startTime = match.startTime,
                        endTime = match.endTime,
                        subject = match.subject,
                        changeType = ChangeType.REINSTATED,
                        summary = "Cours rétabli : ${match.subject}",
                        details = "$dateLabel • ${match.startTime}–${match.endTime}" +
                            if (match.room.isNotBlank()) " • Salle ${match.room}" else ""
                    )
                )
            }

            // 2. Time / date shift
            if (prev.date != match.date || prev.startTime != match.startTime || prev.endTime != match.endTime) {
                val prevWindow = if (prev.date != match.date) {
                    "${formatDateFr(prev.date)} ${prev.startTime}–${prev.endTime}"
                } else {
                    "${prev.startTime}–${prev.endTime}"
                }
                val newWindow = "${formatDateFr(match.date)} ${match.startTime}–${match.endTime}"
                changes.add(
                    ScheduleChangeEntity(
                        eleveId = eleveId,
                        eleveName = eleveName,
                        detectedAt = detectedAt,
                        lessonDate = match.date,
                        startTime = match.startTime,
                        endTime = match.endTime,
                        subject = match.subject,
                        changeType = ChangeType.TIME_CHANGED,
                        summary = "Horaire modifié : ${match.subject}",
                        details = "$prevWindow → $newWindow"
                    )
                )
            }

            // 3. Room change
            if (prev.room.trim() != match.room.trim()) {
                val oldRoom = prev.room.trim().ifBlank { "Non définie" }
                val newRoom = match.room.trim().ifBlank { "Non définie" }
                changes.add(
                    ScheduleChangeEntity(
                        eleveId = eleveId,
                        eleveName = eleveName,
                        detectedAt = detectedAt,
                        lessonDate = match.date,
                        startTime = match.startTime,
                        endTime = match.endTime,
                        subject = match.subject,
                        changeType = ChangeType.ROOM_CHANGED,
                        summary = "Salle modifiée : ${match.subject}",
                        details = "$oldRoom → $newRoom • $dateLabel (${match.startTime}–${match.endTime})"
                    )
                )
            }

            // 4. Teacher change
            if (prev.teacher.trim() != match.teacher.trim()) {
                val oldTeacher = prev.teacher.trim().ifBlank { "—" }
                val newTeacher = match.teacher.trim().ifBlank { "—" }
                changes.add(
                    ScheduleChangeEntity(
                        eleveId = eleveId,
                        eleveName = eleveName,
                        detectedAt = detectedAt,
                        lessonDate = match.date,
                        startTime = match.startTime,
                        endTime = match.endTime,
                        subject = match.subject,
                        changeType = ChangeType.TEACHER_CHANGED,
                        summary = "Professeur modifié : ${match.subject}",
                        details = "$oldTeacher → $newTeacher • $dateLabel (${match.startTime})"
                    )
                )
            }

            // 5. Explicit isModified flag transition if no other granular diff fired
            val alreadyFlaggedForThisLesson = changes.any {
                it.lessonDate == match.date && it.startTime == match.startTime && it.subject == match.subject
            }
            if (!alreadyFlaggedForThisLesson && !prev.isModified && match.isModified) {
                changes.add(
                    ScheduleChangeEntity(
                        eleveId = eleveId,
                        eleveName = eleveName,
                        detectedAt = detectedAt,
                        lessonDate = match.date,
                        startTime = match.startTime,
                        endTime = match.endTime,
                        subject = match.subject,
                        changeType = ChangeType.MODIFIED_FLAG,
                        summary = "Cours modifié : ${match.subject}",
                        details = "$dateLabel • ${match.startTime}–${match.endTime}" +
                            if (match.room.isNotBlank()) " • Salle ${match.room}" else ""
                    )
                )
            }
        }

        // 6. Newly added lessons (skip days beyond the previously synced 14-day horizon)
        for (curr in filteredNew) {
            if (curr.snapshotKey in matchedNewKeys) continue
            if (previouslyBaselinedMaxDate != null && curr.date > previouslyBaselinedMaxDate) {
                continue
            }
            val dateLabel = formatDateFr(curr.date)
            val changeType = if (curr.isCancelled) ChangeType.CANCELLED else ChangeType.ADDED
            val summary = if (curr.isCancelled) {
                "Cours annulé : ${curr.subject}"
            } else {
                "Nouveau cours ajouté : ${curr.subject}"
            }
            val roomSuffix = if (curr.room.isNotBlank()) " • Salle ${curr.room}" else ""
            changes.add(
                ScheduleChangeEntity(
                    eleveId = eleveId,
                    eleveName = eleveName,
                    detectedAt = detectedAt,
                    lessonDate = curr.date,
                    startTime = curr.startTime,
                    endTime = curr.endTime,
                    subject = curr.subject,
                    changeType = changeType,
                    summary = summary,
                    details = "$dateLabel • ${curr.startTime}–${curr.endTime}$roomSuffix"
                )
            )
        }

        return changes
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
        return combiningMarksRegex.replace(decomposed, "").lowercase(Locale.ROOT)
    }

    private fun fallbackSignature(lesson: LessonSnapshotEntity): String =
        "${lesson.date}|${lesson.startTime}|${lesson.subject.lowercase(Locale.ROOT)}"

    fun formatDateFr(isoDate: String): String {
        return runCatching {
            val date = LocalDate.parse(isoDate)
            date.format(frenchDateFormatter)
                .replaceFirstChar { it.titlecase(Locale.FRENCH) }
        }.getOrDefault(isoDate)
    }
}
