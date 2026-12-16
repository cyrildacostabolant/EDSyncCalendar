package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.EdAlerteApplication
import com.example.data.SyncResult
import com.example.data.local.LessonSnapshotEntity
import com.example.data.local.MonitoringSettings
import com.example.data.local.ScheduleChangeEntity
import com.example.data.local.StoredSession
import com.example.data.remote.DoubleAuthChallenge
import com.example.data.remote.DoubleAuthOption
import com.example.data.remote.LoginOutcome
import com.example.notifications.NotificationHelper
import com.example.worker.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class AlertFilter(val label: String) {
    ALL("Tout"),
    CANCELLATIONS("Annulations"),
    MODIFICATIONS("Modifications"),
    ADDITIONS("Ajouts")
}

data class MainUiState(
    val isLoadingSession: Boolean = true,
    val session: StoredSession = StoredSession(),
    val settings: MonitoringSettings = MonitoringSettings(),
    val lessons: List<LessonSnapshotEntity> = emptyList(),
    val changes: List<ScheduleChangeEntity> = emptyList(),
    val unreadCount: Int = 0,
    val selectedDate: LocalDate = LocalDate.now(),
    val alertFilter: AlertFilter = AlertFilter.ALL,
    val isSyncing: Boolean = false,
    val loginLoading: Boolean = false,
    val loginError: String? = null,
    val doubleAuthChallenge: DoubleAuthChallenge? = null,
    val pendingIdentifiant: String = "",
    val pendingPassword: String = "",
    val snackbarMessage: String? = null
)

private data class TransientUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val alertFilter: AlertFilter = AlertFilter.ALL,
    val isSyncing: Boolean = false,
    val loginLoading: Boolean = false,
    val loginError: String? = null,
    val doubleAuthChallenge: DoubleAuthChallenge? = null,
    val pendingIdentifiant: String = "",
    val pendingPassword: String = "",
    val snackbarMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as EdAlerteApplication).container.repository
    private val transientState = MutableStateFlow(TransientUiState())

    private val sharedSessionFlow = repository.sessionFlow.shareIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        replay = 1
    )

    private val selectedEleveIdFlow = sharedSessionFlow
        .map { it.selectedEleve?.id ?: -1 }
        .distinctUntilChanged()

    private val lessonsFlow = selectedEleveIdFlow.flatMapLatest { eleveId ->
        if (eleveId > 0) repository.observeLessons(eleveId) else flowOf(emptyList())
    }

    private val changesFlow = selectedEleveIdFlow.flatMapLatest { eleveId ->
        if (eleveId > 0) repository.observeChanges(eleveId) else flowOf(emptyList())
    }

    private val unreadCountFlow = selectedEleveIdFlow.flatMapLatest { eleveId ->
        if (eleveId > 0) repository.observeUnreadCount(eleveId) else flowOf(0)
    }

    val uiState: StateFlow<MainUiState> = combine(
        sharedSessionFlow,
        repository.monitoringSettingsFlow,
        lessonsFlow,
        changesFlow,
        unreadCountFlow,
        transientState
    ) { values ->
        val session = values[0] as StoredSession
        val settings = values[1] as MonitoringSettings
        @Suppress("UNCHECKED_CAST")
        val lessons = values[2] as List<LessonSnapshotEntity>
        @Suppress("UNCHECKED_CAST")
        val changes = values[3] as List<ScheduleChangeEntity>
        val unreadCount = values[4] as Int
        val transient = values[5] as TransientUiState

        MainUiState(
            isLoadingSession = false,
            session = session,
            settings = settings,
            lessons = lessons,
            changes = changes,
            unreadCount = unreadCount,
            selectedDate = transient.selectedDate,
            alertFilter = transient.alertFilter,
            isSyncing = transient.isSyncing,
            loginLoading = transient.loginLoading,
            loginError = transient.loginError,
            doubleAuthChallenge = transient.doubleAuthChallenge,
            pendingIdentifiant = transient.pendingIdentifiant,
            pendingPassword = transient.pendingPassword,
            snackbarMessage = transient.snackbarMessage
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = MainUiState(isLoadingSession = true)
        )

    fun login(identifiant: String, password: String) {
        if (identifiant.isBlank() || password.isBlank()) {
            transientState.update {
                it.copy(loginError = "Veuillez saisir votre identifiant et votre mot de passe EcoleDirecte.")
            }
            return
        }
        viewModelScope.launch {
            transientState.update {
                it.copy(
                    loginLoading = true,
                    loginError = null,
                    pendingIdentifiant = identifiant.trim(),
                    pendingPassword = password
                )
            }
            when (val outcome = repository.login(identifiant, password)) {
                is LoginOutcome.Success -> {
                    val settings = repository.getMonitoringSettings()
                    if (settings.enabled) {
                        WorkScheduler.schedulePeriodicCheck(
                            context = getApplication(),
                            intervalMinutes = settings.intervalMinutes,
                            replaceExisting = true
                        )
                    }
                    transientState.update {
                        it.copy(
                            loginLoading = false,
                            loginError = null,
                            doubleAuthChallenge = null,
                            pendingPassword = "",
                            snackbarMessage = "Connecté ! Surveillance horaire activée."
                        )
                    }
                }
                is LoginOutcome.NeedsDoubleAuth -> {
                    transientState.update {
                        it.copy(
                            loginLoading = false,
                            loginError = null,
                            doubleAuthChallenge = outcome.challenge
                        )
                    }
                }
                is LoginOutcome.Failure -> {
                    transientState.update {
                        it.copy(
                            loginLoading = false,
                            loginError = outcome.message
                        )
                    }
                }
            }
        }
    }

    fun submitDoubleAuth(option: DoubleAuthOption) {
        val state = transientState.value
        val challenge = state.doubleAuthChallenge ?: return
        viewModelScope.launch {
            transientState.update { it.copy(loginLoading = true, loginError = null) }
            when (val outcome = repository.submitDoubleAuth(
                identifiant = state.pendingIdentifiant,
                password = state.pendingPassword,
                challenge = challenge,
                selectedOption = option
            )) {
                is LoginOutcome.Success -> {
                    val settings = repository.getMonitoringSettings()
                    if (settings.enabled) {
                        WorkScheduler.schedulePeriodicCheck(
                            context = getApplication(),
                            intervalMinutes = settings.intervalMinutes,
                            replaceExisting = true
                        )
                    }
                    transientState.update {
                        it.copy(
                            loginLoading = false,
                            loginError = null,
                            doubleAuthChallenge = null,
                            pendingPassword = "",
                            snackbarMessage = "Double authentification validée. Surveillance activée !"
                        )
                    }
                }
                is LoginOutcome.NeedsDoubleAuth -> {
                    transientState.update {
                        it.copy(
                            loginLoading = false,
                            doubleAuthChallenge = outcome.challenge,
                            loginError = "Nouvelle question requise par EcoleDirecte."
                        )
                    }
                }
                is LoginOutcome.Failure -> {
                    transientState.update {
                        it.copy(
                            loginLoading = false,
                            loginError = outcome.message
                        )
                    }
                }
            }
        }
    }

    fun dismissDoubleAuth() {
        transientState.update {
            it.copy(doubleAuthChallenge = null, loginLoading = false)
        }
    }

    fun refreshNow() {
        if (transientState.value.isSyncing) return
        viewModelScope.launch {
            transientState.update { it.copy(isSyncing = true) }
            when (val result = repository.syncTimetable(isBackground = false)) {
                is SyncResult.Success -> {
                    if (result.changesDetected.isNotEmpty()) {
                        val eleveName = uiState.value.session.selectedEleve?.prenom.orEmpty()
                        NotificationHelper.notifyScheduleChanges(
                            context = getApplication(),
                            eleveName = eleveName,
                            changes = result.changesDetected
                        )
                    }
                    val msg = when {
                        result.wasInitialSync -> "Emploi du temps chargé (${result.lessonCount} cours)"
                        result.changesDetected.isEmpty() -> "À jour : aucun changement détecté"
                        else -> "${result.changesDetected.size} changement(s) détecté(s) !"
                    }
                    transientState.update { it.copy(isSyncing = false, snackbarMessage = msg) }
                }
                is SyncResult.NeedsDoubleAuth -> {
                    transientState.update {
                        it.copy(
                            isSyncing = false,
                            snackbarMessage = "Question de sécurité requise : reconnectez-vous dans Paramètres."
                        )
                    }
                }
                is SyncResult.NotLoggedIn -> {
                    transientState.update { it.copy(isSyncing = false) }
                }
                is SyncResult.Error -> {
                    transientState.update {
                        it.copy(isSyncing = false, snackbarMessage = result.message)
                    }
                }
            }
        }
    }

    fun selectDate(date: LocalDate) {
        transientState.update { it.copy(selectedDate = date) }
    }

    fun selectEleve(eleveId: Int) {
        viewModelScope.launch {
            transientState.update { it.copy(isSyncing = true) }
            repository.selectEleve(eleveId)
            transientState.update { it.copy(isSyncing = false) }
        }
    }

    fun setAlertFilter(filter: AlertFilter) {
        transientState.update { it.copy(alertFilter = filter) }
    }

    fun markAllChangesRead() {
        val eleveId = uiState.value.session.selectedEleve?.id ?: return
        viewModelScope.launch {
            repository.markAllChangesRead(eleveId)
        }
    }

    fun markChangeRead(changeId: Long) {
        viewModelScope.launch {
            repository.markChangeRead(changeId)
        }
    }

    fun toggleMonitoring(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateMonitoringConfig(enabled = enabled)
            val settings = repository.getMonitoringSettings()
            if (enabled) {
                WorkScheduler.schedulePeriodicCheck(
                    context = getApplication(),
                    intervalMinutes = settings.intervalMinutes,
                    replaceExisting = true
                )
                transientState.update {
                    it.copy(snackbarMessage = "Surveillance en arrière-plan activée")
                }
            } else {
                WorkScheduler.cancelPeriodicCheck(getApplication())
                transientState.update {
                    it.copy(snackbarMessage = "Surveillance automatique mise en pause")
                }
            }
        }
    }

    fun setCheckInterval(minutes: Long) {
        viewModelScope.launch {
            repository.updateMonitoringConfig(intervalMinutes = minutes)
            val settings = repository.getMonitoringSettings()
            if (settings.enabled) {
                WorkScheduler.schedulePeriodicCheck(
                    context = getApplication(),
                    intervalMinutes = minutes,
                    replaceExisting = true
                )
            }
            val label = when (minutes) {
                30L -> "toutes les 30 min"
                60L -> "toutes les heures"
                else -> "toutes les ${minutes / 60} heures"
            }
            transientState.update {
                it.copy(snackbarMessage = "Fréquence réglée : $label")
            }
        }
    }

    fun setActiveHoursOnly(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateMonitoringConfig(activeHoursOnly = enabled)
        }
    }

    fun setPauseWeekends(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateMonitoringConfig(pauseWeekends = enabled)
        }
    }

    fun sendTestNotification() {
        val context = getApplication<EdAlerteApplication>()
        if (!NotificationHelper.hasNotificationPermission(context)) {
            transientState.update {
                it.copy(snackbarMessage = "Autorisez d'abord les notifications dans la bannière ou les paramètres.")
            }
            return
        }
        val name = uiState.value.session.selectedEleve?.prenom
        NotificationHelper.notifyTestAlert(context, name)
        transientState.update {
            it.copy(snackbarMessage = "Notification de test envoyée !")
        }
    }

    fun logout() {
        viewModelScope.launch {
            WorkScheduler.cancelPeriodicCheck(getApplication())
            repository.logout()
            transientState.update {
                TransientUiState(snackbarMessage = "Déconnecté d'EcoleDirecte")
            }
        }
    }

    fun consumeSnackbar() {
        transientState.update { it.copy(snackbarMessage = null) }
    }
}
