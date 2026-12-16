package com.example

import android.app.Application
import com.example.data.TimetableRepository
import com.example.data.local.AppDatabase
import com.example.data.local.SecurePreferences
import com.example.data.remote.EcoleDirecteApiClient
import com.example.notifications.NotificationHelper
import com.example.widget.WidgetUpdater
import com.example.worker.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Application) {
    private val appContext = context.applicationContext
    private val database: AppDatabase by lazy { AppDatabase.getInstance(appContext) }
    private val securePreferences: SecurePreferences by lazy { SecurePreferences(appContext) }
    private val apiClient: EcoleDirecteApiClient by lazy { EcoleDirecteApiClient() }

    val repository: TimetableRepository by lazy {
        TimetableRepository(
            apiClient = apiClient,
            daoProvider = { database.timetableDao() },
            prefs = securePreferences,
            onTimetableUpdated = { WidgetUpdater.refreshAll(appContext) }
        )
    }
}

class EdAlerteApplication : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        appScope.launch {
            NotificationHelper.createChannels(this@EdAlerteApplication)
            val session = container.repository.getSession()
            val settings = container.repository.getMonitoringSettings()
            if (session.isLoggedIn && settings.enabled) {
                WorkScheduler.schedulePeriodicCheck(
                    context = this@EdAlerteApplication,
                    intervalMinutes = settings.intervalMinutes,
                    replaceExisting = false
                )
            }
        }
    }
}
