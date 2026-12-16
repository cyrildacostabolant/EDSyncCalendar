package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.notifications.NotificationHelper
import com.example.ui.EdAlerteRoot
import com.example.ui.MainViewModel
import com.example.ui.theme.EdAlerteTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var openAlertsFromIntent by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openAlertsFromIntent =
            intent?.getStringExtra(NotificationHelper.EXTRA_OPEN_TAB) == NotificationHelper.TAB_ALERTS

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            EdAlerteTheme {
                EdAlerteRoot(
                    uiState = uiState,
                    openAlertsInitially = openAlertsFromIntent,
                    viewModel = viewModel
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(NotificationHelper.EXTRA_OPEN_TAB) == NotificationHelper.TAB_ALERTS) {
            openAlertsFromIntent = true
        }
    }
}
