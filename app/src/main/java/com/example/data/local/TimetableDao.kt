package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableDao {

    @Query("SELECT * FROM lesson_snapshots WHERE eleveId = :eleveId ORDER BY startDateTime ASC")
    fun observeLessonsForEleve(eleveId: Int): Flow<List<LessonSnapshotEntity>>

    @Query("SELECT * FROM lesson_snapshots WHERE eleveId = :eleveId AND date >= :startDate AND date <= :endDate ORDER BY startDateTime ASC")
    suspend fun getLessonsInWindow(
        eleveId: Int,
        startDate: String,
        endDate: String
    ): List<LessonSnapshotEntity>

    @Query("SELECT * FROM lesson_snapshots WHERE eleveId = :eleveId AND date = :date ORDER BY startTime ASC, startDateTime ASC")
    suspend fun getLessonsForDate(eleveId: Int, date: String): List<LessonSnapshotEntity>

    @Query("DELETE FROM lesson_snapshots WHERE eleveId = :eleveId AND date >= :startDate AND date <= :endDate")
    suspend fun deleteLessonsInWindow(eleveId: Int, startDate: String, endDate: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLessons(lessons: List<LessonSnapshotEntity>)

    @Transaction
    suspend fun replaceWindowLessons(
        eleveId: Int,
        startDate: String,
        endDate: String,
        lessons: List<LessonSnapshotEntity>
    ) {
        deleteLessonsInWindow(eleveId, startDate, endDate)
        if (lessons.isNotEmpty()) {
            insertLessons(lessons)
        }
    }

    @Query("SELECT * FROM schedule_changes WHERE eleveId = :eleveId ORDER BY detectedAt DESC, id DESC")
    fun observeChangesForEleve(eleveId: Int): Flow<List<ScheduleChangeEntity>>

    @Query("SELECT COUNT(*) FROM schedule_changes WHERE eleveId = :eleveId AND isRead = 0")
    fun observeUnreadCount(eleveId: Int): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChanges(changes: List<ScheduleChangeEntity>)

    @Query("UPDATE schedule_changes SET isRead = 1 WHERE eleveId = :eleveId")
    suspend fun markAllAsRead(eleveId: Int)

    @Query("UPDATE schedule_changes SET isRead = 1 WHERE id = :changeId")
    suspend fun markAsRead(changeId: Long)

    @Query("DELETE FROM lesson_snapshots WHERE eleveId = :eleveId")
    suspend fun deleteAllLessonsForEleve(eleveId: Int)

    @Query("DELETE FROM schedule_changes WHERE eleveId = :eleveId")
    suspend fun deleteAllChangesForEleve(eleveId: Int)

    @Query("DELETE FROM lesson_snapshots")
    suspend fun clearAllLessons()

    @Query("DELETE FROM schedule_changes")
    suspend fun clearAllChanges()

    @Query("DELETE FROM schedule_changes WHERE UPPER(TRIM(subject)) IN ('CONGÉS', 'CONGES', 'CONGÉ', 'CONGE', 'VACANCES', 'JOUR FÉRIÉ', 'JOURS FÉRIÉS')")
    suspend fun deleteHolidayChanges()
}
