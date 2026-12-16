package com.example.data

import com.example.data.local.LessonSnapshotEntity
import com.example.data.local.MonitoringSettings
import com.example.data.local.ScheduleChangeEntity
import com.example.data.local.SecurePreferences
import com.example.data.local.StoredSession
import com.example.data.local.TimetableDao
import com.example.data.remote.DoubleAuthChallenge
import com.example.data.remote.DoubleAuthOption
import com.example.data.remote.EcoleDirecteApiClient
import com.example.data.remote.LoginOutcome
import com.example.data.remote.TimetableFetchOutcome
import com.example.domain.TimetableDiffEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import java.time.format.DateTimeFormatter

sealed class SyncResult {
    data class Success(
        val changesDetected: List<ScheduleChangeEntity>,
        val lessonCount: Int,
        val wasInitialSync: Boolean
    ) : SyncResult()

    data object NotLoggedIn : SyncResult()
    data object NeedsDoubleAuth : SyncResult()
    data class Error(val message: String, val isNetworkError: Boolean = false) : SyncResult()
}

class TimetableRepository(
    private val apiClient: EcoleDirecteApiClient,
    daoProvider: () -> TimetableDao,
    private val prefs: SecurePreferences,
    private val onTimetableUpdated: suspend () -> Unit = {}
) {
    private val dao: TimetableDao by lazy(daoProvider)

    val sessionFlow: Flow<StoredSession> = prefs.sessionFlow
    val monitoringSettingsFlow: Flow<MonitoringSettings> = prefs.monitoringSettingsFlow

    fun observeLessons(eleveId: Int): Flow<List<LessonSnapshotEntity>> =
        dao.observeLessonsForEleve(eleveId).flowOn(Dispatchers.IO)

    fun observeChanges(eleveId: Int): Flow<List<ScheduleChangeEntity>> =
        dao.observeChangesForEleve(eleveId).flowOn(Dispatchers.IO)

    fun observeUnreadCount(eleveId: Int): Flow<Int> =
        dao.observeUnreadCount(eleveId).flowOn(Dispatchers.IO)

    suspend fun login(identifiant: String, password: String): LoginOutcome {
        val current = prefs.getSession()
        val outcome = apiClient.login(
            identifiant = identifiant.trim(),
            motdepasse = password,
            faCn = if (current.identifiant == identifiant.trim()) current.faCn else "",
            faCv = if (current.identifiant == identifiant.trim()) current.faCv else ""
        )
        if (outcome is LoginOutcome.Success) {
            val defaultEleveId = outcome.eleves.firstOrNull()?.id ?: -1
            prefs.saveLoginSession(
                identifiant = identifiant.trim(),
                password = password,
                token = outcome.token,
                faCn = outcome.faCn,
                faCv = outcome.faCv,
                accountHolderName = outcome.accountHolderName,
                accountType = outcome.accountType,
                eleves = outcome.eleves,
                selectedEleveId = defaultEleveId
            )
            syncTimetable(eleveIdOverride = defaultEleveId, isBackground = false)
        }
        return outcome
    }

    suspend fun submitDoubleAuth(
        identifiant: String,
        password: String,
        challenge: DoubleAuthChallenge,
        selectedOption: DoubleAuthOption
    ): LoginOutcome {
        val outcome = apiClient.submitDoubleAuthAnswer(
            identifiant = identifiant.trim(),
            motdepasse = password,
            challenge = challenge,
            selectedOption = selectedOption
        )
        if (outcome is LoginOutcome.Success) {
            val defaultEleveId = outcome.eleves.firstOrNull()?.id ?: -1
            prefs.saveLoginSession(
                identifiant = identifiant.trim(),
                password = password,
                token = outcome.token,
                faCn = outcome.faCn,
                faCv = outcome.faCv,
                accountHolderName = outcome.accountHolderName,
                accountType = outcome.accountType,
                eleves = outcome.eleves,
                selectedEleveId = defaultEleveId
            )
            syncTimetable(eleveIdOverride = defaultEleveId, isBackground = false)
        }
        return outcome
    }

    suspend fun selectEleve(eleveId: Int) {
        prefs.selectEleve(eleveId)
        onTimetableUpdated()
        syncTimetable(eleveIdOverride = eleveId, isBackground = false)
    }

    suspend fun markAllChangesRead(eleveId: Int) {
        dao.markAllAsRead(eleveId)
    }

    suspend fun markChangeRead(changeId: Long) {
        dao.markAsRead(changeId)
    }

    suspend fun updateMonitoringConfig(
        enabled: Boolean? = null,
        intervalMinutes: Long? = null,
        activeHoursOnly: Boolean? = null,
        pauseWeekends: Boolean? = null
    ) {
        prefs.updateMonitoringConfig(
            enabled = enabled,
            intervalMinutes = intervalMinutes,
            activeHoursOnly = activeHoursOnly,
            pauseWeekends = pauseWeekends
        )
        onTimetableUpdated()
    }

    suspend fun getMonitoringSettings(): MonitoringSettings = prefs.getMonitoringSettings()

    suspend fun getSession(): StoredSession = prefs.getSession()

    suspend fun logout() {
        prefs.clearSession()
        dao.clearAllLessons()
        dao.clearAllChanges()
        onTimetableUpdated()
    }

    suspend fun syncTimetable(
        eleveIdOverride: Int? = null,
        isBackground: Boolean = false
    ): SyncResult {
        val session = prefs.getSession()
        if (!session.isLoggedIn) {
            return SyncResult.NotLoggedIn
        }
        val eleve = if (eleveIdOverride != null) {
            session.eleves.firstOrNull { it.id == eleveIdOverride } ?: session.selectedEleve
        } else {
            session.selectedEleve
        } ?: return SyncResult.NotLoggedIn

        val today = LocalDate.now()
        val windowStart = today.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val windowEnd = today.plusDays(14).format(DateTimeFormatter.ISO_LOCAL_DATE)
        val now = System.currentTimeMillis()

        var activeToken = session.token
        var fetchOutcome = if (activeToken.isNotBlank()) {
            apiClient.fetchTimetable(eleve.id, activeToken, windowStart, windowEnd)
        } else {
            TimetableFetchOutcome.TokenExpired
        }

        if (fetchOutcome is TimetableFetchOutcome.TokenExpired) {
            when (val relogin = apiClient.login(
                identifiant = session.identifiant,
                motdepasse = session.password,
                faCn = session.faCn,
                faCv = session.faCv
            )) {
                is LoginOutcome.Success -> {
                    activeToken = relogin.token
                    prefs.updateToken(activeToken)
                    if (relogin.faCn.isNotBlank() && relogin.faCv.isNotBlank()) {
                        prefs.saveFaDeviceToken(relogin.faCn, relogin.faCv)
                    }
                    fetchOutcome = apiClient.fetchTimetable(eleve.id, activeToken, windowStart, windowEnd)
                }
                is LoginOutcome.NeedsDoubleAuth -> {
                    prefs.recordCheckResult(
                        timestamp = now,
                        success = false,
                        statusMessage = "Validation de sécurité QCM requise",
                        errorMessage = "Ouvrez l'application pour valider le QCM EcoleDirecte."
                    )
                    return SyncResult.NeedsDoubleAuth
                }
                is LoginOutcome.Failure -> {
                    prefs.recordCheckResult(
                        timestamp = now,
                        success = false,
                        statusMessage = "Échec de reconnexion",
                        errorMessage = relogin.message
                    )
                    return SyncResult.Error(relogin.message, isNetworkError = true)
                }
            }
        }

        return when (fetchOutcome) {
            is TimetableFetchOutcome.Success -> {
                dao.deleteHolidayChanges()
                val previousLessons = dao.getLessonsInWindow(eleve.id, windowStart, windowEnd)
                val newSnapshots = TimetableDiffEngine.toSnapshotEntities(
                    eleveId = eleve.id,
                    remoteLessons = fetchOutcome.lessons,
                    updatedAt = now
                )
                val isInitial = !session.hasCompletedInitialSync && previousLessons.isEmpty()
                val storedMaxDate = prefs.getLastSyncedMaxDate(eleve.id)
                val baselineMaxDate = storedMaxDate ?: previousLessons.maxOfOrNull { it.date }
                val changes = TimetableDiffEngine.computeChanges(
                    eleveId = eleve.id,
                    eleveName = eleve.fullName,
                    previousLessons = previousLessons,
                    newLessons = newSnapshots,
                    isInitialSync = isInitial,
                    detectedAt = now,
                    previouslyBaselinedMaxDate = baselineMaxDate
                )

                dao.replaceWindowLessons(eleve.id, windowStart, windowEnd, newSnapshots)
                prefs.updateLastSyncedMaxDate(eleve.id, windowEnd)
                if (!session.hasCompletedInitialSync) {
                    prefs.markInitialSyncCompleted(eleve.id)
                }
                if (changes.isNotEmpty()) {
                    dao.insertChanges(changes)
                }

                val prefix = if (isBackground) "Vérif auto" else "Vérif manuelle"
                val statusMsg = when {
                    isInitial -> "Emploi du temps initialisé (${newSnapshots.size} cours)"
                    changes.isEmpty() -> "$prefix : aucun changement (${newSnapshots.size} cours)"
                    else -> "$prefix : ${changes.size} changement(s) détecté(s)"
                }
                prefs.recordCheckResult(
                    timestamp = now,
                    success = true,
                    statusMessage = statusMsg,
                    errorMessage = null
                )
                onTimetableUpdated()

                SyncResult.Success(
                    changesDetected = changes,
                    lessonCount = newSnapshots.size,
                    wasInitialSync = isInitial
                )
            }
            is TimetableFetchOutcome.TokenExpired -> {
                val msg = "Session expirée après reconnexion."
                prefs.recordCheckResult(now, false, "Session expirée", msg)
                SyncResult.Error(msg)
            }
            is TimetableFetchOutcome.Failure -> {
                prefs.recordCheckResult(now, false, "Erreur de synchronisation", fetchOutcome.message)
                SyncResult.Error(fetchOutcome.message, isNetworkError = fetchOutcome.code == -1)
            }
        }
    }
}
