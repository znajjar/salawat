package com.salawat.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.salawat.app.BuildConfig
import com.salawat.app.data.ThemeMode
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.AppSettingsDialog

@Composable
fun SignInScreen(
    state: SalawatUiState,
    onServerUrlChanged: (String) -> Unit,
    onCheckServer: (String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onDevSignIn: (String, String?) -> Unit,
    onThemeModeChanged: (ThemeMode) -> Unit
) {
    var serverInput by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
    var devName by remember { mutableStateOf("") }
    var devEmail by remember { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val hasWebClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Salawat",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            IconButton(onClick = { showSettingsDialog = true }) {
                Icon(Icons.Default.Settings, contentDescription = "App settings")
            }
        }
        Text(
            text = "Pray on time with your siblings and track your monthly score.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (!state.pendingInviteCode.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Invite code ready: ${state.pendingInviteCode}",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Sign in below and you will automatically join the group.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Backend Server", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = serverInput,
                    onValueChange = {
                        serverInput = it
                        onServerUrlChanged(it)
                    },
                    label = { Text("Server URL") },
                    placeholder = { Text("http://10.0.2.2:8080") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { onCheckServer(serverInput) },
                        enabled = !state.checkingServer
                    ) {
                        Text(if (state.checkingServer) "Checking..." else "Connect")
                    }
                    state.serverConfig?.let { cfg ->
                        val label = buildString {
                            append("Connected")
                            if (cfg.googleAuthEnabled) append(" • Google OK")
                            if (cfg.devAuthEnabled) append(" • Dev Auth ON")
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Sign In", style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = onGoogleSignIn,
                    enabled = !state.isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Sign in with Google")
                }
                if (!hasWebClientId) {
                    Text(
                        text = "Placeholder note: GOOGLE_WEB_CLIENT_ID is empty in android/local.properties. Add your Google OAuth Web Client ID to enable Google Sign-In, or use Dev Sign-In below while testing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.serverConfig != null && !state.serverConfig.googleAuthEnabled) {
                    Text(
                        text = "Server GOOGLE_CLIENT_ID is currently empty in backend/.env.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (state.serverConfig?.devAuthEnabled == true) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Dev Sign-In (Testing Placeholder)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Enabled on your backend via ALLOW_DEV_AUTH=true for quick testing before setting up Google Cloud OAuth.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = devName,
                        onValueChange = { devName = it },
                        label = { Text("Display Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = devEmail,
                        onValueChange = { devEmail = it },
                        label = { Text("Email (optional, keeps identity consistent)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { onDevSignIn(devName, devEmail.ifBlank { null }) },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Continue with Dev Account")
                    }
                }
            }
        }

        if (state.isLoading) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
            }
        }

        // Keep context referenced cleanly for Credential Manager calls
        @Suppress("UNUSED_VARIABLE")
        val unused = context
    }

    if (showSettingsDialog) {
        AppSettingsDialog(
            themeMode = state.themeMode,
            onThemeModeChanged = onThemeModeChanged,
            onDismiss = { showSettingsDialog = false }
        )
    }
}
