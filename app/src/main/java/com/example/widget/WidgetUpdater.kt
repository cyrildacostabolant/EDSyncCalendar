package com.example.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object WidgetUpdater {
    suspend fun refreshAll(context: Context) {
        withContext(Dispatchers.IO) {
            runCatching {
                TodayScheduleWidget().updateAll(context.applicationContext)
            }.onFailure { error ->
                Log.w("WidgetUpdater", "Unable to refresh today schedule widgets", error)
            }
        }
    }
}
