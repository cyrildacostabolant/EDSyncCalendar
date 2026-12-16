package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Entity(
    tableName = "lesson_snapshots",
    indices = [Index(value = ["eleveId", "date"])]
)
data class LessonSnapshotEntity(
    @PrimaryKey val snapshotKey: String,
    val eleveId: Int,
    val lessonId: Long,
    val date: String,          // YYYY-MM-DD
    val startDateTime: String, // YYYY-MM-DD HH:mm
    val endDateTime: String,   // YYYY-MM-DD HH:mm
    val startTime: String,     // HH:mm
    val endTime: String,       // HH:mm
    val subject: String,
    val codeMatiere: String,
    val teacher: String,
    val room: String,
    val colorHex: String,
    val isCancelled: Boolean,
    val isModified: Boolean,
    val typeCours: String,
    val groupe: String,
    val updatedAt: Long
)

enum class ChangeType {
    CANCELLED,
    REINSTATED,
    TIME_CHANGED,
    ROOM_CHANGED,
    TEACHER_CHANGED,
    MODIFIED_FLAG,
    ADDED
}

@Entity(
    tableName = "schedule_changes",
    indices = [Index(value = ["eleveId", "detectedAt"])]
)
data class ScheduleChangeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val eleveId: Int,
    val eleveName: String,
    val detectedAt: Long,
    val lessonDate: String, // YYYY-MM-DD
    val startTime: String,  // HH:mm
    val endTime: String,    // HH:mm
    val subject: String,
    val changeType: ChangeType,
    val summary: String,
    val details: String,
    val isRead: Boolean = false
)

@Serializable
data class EleveProfile(
    val id: Int,
    val prenom: String,
    val nom: String,
    val classeLibelle: String = ""
) {
    val fullName: String
        get() = listOf(prenom.trim(), nom.trim()).filter { it.isNotBlank() }.joinToString(" ")
}
