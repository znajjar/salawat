package com.salawat.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.salawat.app.ui.SalawatApp
import com.salawat.app.ui.SalawatViewModel
import com.salawat.app.ui.theme.SalawatTheme

class MainActivity : ComponentActivity() {
    private val viewModel: SalawatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.handleInviteUri(intent?.data)
        setContent {
            SalawatTheme {
                SalawatApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleInviteUri(intent.data)
    }
}
