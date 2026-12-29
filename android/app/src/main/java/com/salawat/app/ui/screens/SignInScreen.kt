package com.salawat.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.salawat.app.BuildConfig
import com.salawat.app.R
import com.salawat.app.data.GroupRole
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.TimeFormatMode
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.AppSettingsDialog
import com.salawat.app.ui.theme.LocalSalawatExtendedColors
import com.salawat.app.util.formatInviteInvalidReason

@Composable
fun SignInScreen(
    state: SalawatUiState,
    onGoogleSignIn: () -> Unit,
    onPasswordSignIn: (email: String, password: String) -> Unit = { _, _ -> },
    onPasswordRegister: (email: String, password: String, displayName: String) -> Unit = { _, _, _ -> },
    onBrowserSignIn: () -> Unit = {},
    onDevSignIn: (String, String?) -> Unit,
    onRetryConfig: () -> Unit = {},
    onDismissAuthError: () -> Unit = {},
    onThemeModeChanged: (ThemeMode) -> Unit,
    onTimeFormatModeChanged: (TimeFormatMode) -> Unit = {}
) {
    var devName by remember { mutableStateOf("") }
    var devEmail by remember { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }

    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var displayNameInput by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var isRegisterMode by remember { mutableStateOf(false) }
    var showEmailForm by remember { mutableStateOf(false) }

    val serverConfig = state.serverConfig
    val authConfig = serverConfig?.auth
    val effectiveGoogleClientId = authConfig?.googleClientId
        ?: serverConfig?.googleClientId
        ?: BuildConfig.GOOGLE_WEB_CLIENT_ID.takeIf { it.isNotBlank() }
    val hasGoogleClientId = !effectiveGoogleClientId.isNullOrBlank()
    val showDevAuth = serverConfig?.devAuthEnabled == true || authConfig?.features?.devAuth == true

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
            val extended = LocalSalawatExtendedColors.current
            val preview = state.pendingInvitePreview
            val isSpectatorInvite = preview?.isSpectator == true ||
                (preview == null && state.pendingInviteRoleHint == GroupRole.SPECTATOR)
            val isInvalidPreview = preview != null && !preview.valid

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isInvalidPreview -> MaterialTheme.colorScheme.errorContainer
                        isSpectatorInvite -> extended.spectatorBg
                        else -> MaterialTheme.colorScheme.secondaryContainer
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when {
                        preview != null && !preview.valid -> {
                            Text(
                                text = "Invite unavailable (${state.pendingInviteCode})",
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = formatInviteInvalidReason(preview.reason),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        isSpectatorInvite -> {
                            Surface(
                                color = extended.spectatorFg.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_spectator),
                                        contentDescription = null,
                                        tint = extended.spectatorFg,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Spectator Invite",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = extended.spectatorFg
                                    )
                                }
                            }
                            Text(
                                text = if (preview != null) {
                                    "Invited to watch \"${preview.groupName}\" as a Spectator"
                                } else {
                                    "Spectator invite ready: ${state.pendingInviteCode}"
                                },
                                fontWeight = FontWeight.SemiBold,
                                color = extended.spectatorFg
                            )
                            Text(
                                text = "Sign in below to view today's prayers and group progress — no prayer setup needed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.spectatorFg.copy(alpha = 0.88f)
                            )
                        }
                        preview != null -> {
                            Text(
                                text = "Invited to join \"${preview.groupName}\"",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Sign in below and you will automatically join the group.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        else -> {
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
            }
        }

        if (!state.configLoadError.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Unable to reach server",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = state.configLoadError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Button(
                        onClick = onRetryConfig,
                        enabled = !state.isLoading && !state.isLoadingConfig,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isLoadingConfig) "Retrying..." else "Retry")
                    }
                }
            }
        }

        when {
            state.isLoadingConfig && serverConfig == null -> {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Connecting to server...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            serverConfig == null -> {
                if (state.configLoadError.isNullOrBlank()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Sign-in options are currently unavailable.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onRetryConfig,
                                enabled = !state.isLoading && !state.isLoadingConfig,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }
            authConfig != null && authConfig.isOidc -> {
                val features = authConfig.features
                val showNativeGoogle = features.nativeGoogle
                val showPkceBrowser = features.pkceAndroid
                val showPasswordSection = features.nativePassword || features.nativeRegister
                val onlyPasswordAvailable = showPasswordSection && !showNativeGoogle && !showPkceBrowser
                val effectiveRegisterMode = when {
                    features.nativePassword && features.nativeRegister -> isRegisterMode
                    features.nativeRegister -> true
                    else -> false
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Sign In", style = MaterialTheme.typography.titleMedium)

                        if (showNativeGoogle) {
                            Button(
                                onClick = onGoogleSignIn,
                                enabled = !state.isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Continue with Google")
                            }
                            if (!hasGoogleClientId) {
                                Text(
                                    text = "Google Web Client ID is not configured on the server or in android/local.properties.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (showPkceBrowser) {
                            if (showNativeGoogle) {
                                FilledTonalButton(
                                    onClick = onBrowserSignIn,
                                    enabled = !state.isLoading,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Continue with ${authConfig.providerName}")
                                }
                                Text(
                                    text = "Use browser sign-in for SSO, GitHub, or other linked providers.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Button(
                                    onClick = onBrowserSignIn,
                                    enabled = !state.isLoading,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Continue with ${authConfig.providerName}")
                                }
                            }
                        }

                        if (showPasswordSection) {
                            if (showNativeGoogle || showPkceBrowser) {
                                HorizontalDivider()
                                TextButton(
                                    onClick = { showEmailForm = !showEmailForm },
                                    enabled = !state.isLoading,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (showEmailForm) {
                                            "Hide Email & Password"
                                        } else {
                                            "Sign in with Email & Password"
                                        }
                                    )
                                }
                            }

                            if (showEmailForm || onlyPasswordAvailable) {
                                if (features.nativePassword && features.nativeRegister) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FilterChip(
                                            selected = !effectiveRegisterMode,
                                            onClick = { isRegisterMode = false },
                                            label = { Text("Sign In") },
                                            colors = FilterChipDefaults.filterChipColors(
                                                containerColor = MaterialTheme.colorScheme.surface
                                            ),
                                            border = null,
                                            modifier = Modifier.weight(1f)
                                        )
                                        FilterChip(
                                            selected = effectiveRegisterMode,
                                            onClick = { isRegisterMode = true },
                                            label = { Text("Create Account") },
                                            colors = FilterChipDefaults.filterChipColors(
                                                containerColor = MaterialTheme.colorScheme.surface
                                            ),
                                            border = null,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                if (effectiveRegisterMode) {
                                    OutlinedTextField(
                                        value = displayNameInput,
                                        onValueChange = { displayNameInput = it },
                                        label = { Text("Display Name") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            imeAction = ImeAction.Next
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                OutlinedTextField(
                                    value = emailInput,
                                    onValueChange = { emailInput = it },
                                    label = { Text("Email") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Email,
                                        imeAction = ImeAction.Next
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = passwordInput,
                                    onValueChange = { passwordInput = it },
                                    label = { Text("Password") },
                                    singleLine = true,
                                    visualTransformation = if (passwordVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        TextButton(onClick = { passwordVisible = !passwordVisible }) {
                                            Text(if (passwordVisible) "Hide" else "Show")
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password,
                                        imeAction = ImeAction.Done
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Button(
                                    onClick = {
                                        if (effectiveRegisterMode) {
                                            onPasswordRegister(emailInput, passwordInput, displayNameInput)
                                        } else {
                                            onPasswordSignIn(emailInput, passwordInput)
                                        }
                                    },
                                    enabled = !state.isLoading &&
                                        emailInput.isNotBlank() &&
                                        passwordInput.isNotEmpty() &&
                                        (!effectiveRegisterMode || displayNameInput.isNotBlank()),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (effectiveRegisterMode) "Create Account" else "Sign In with Email")
                                }
                            }
                        }

                        if (!showNativeGoogle && !showPkceBrowser && !showPasswordSection) {
                            Text(
                                text = "No Android sign-in methods are currently enabled on this server. Check your server OIDC client configuration.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            else -> {
                // Built-in Google Sign-In mode (confirmed by server /api/config)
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
                        if (!hasGoogleClientId) {
                            Text(
                                text = "Placeholder note: GOOGLE_WEB_CLIENT_ID is empty in android/local.properties. Add your Google OAuth Web Client ID to enable Google Sign-In, or use Dev Sign-In below while testing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!serverConfig.googleAuthEnabled) {
                            Text(
                                text = "Server GOOGLE_CLIENT_ID is currently empty in backend/.env.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (!state.authError.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sign-in failed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        TextButton(onClick = onDismissAuthError) {
                            Text(
                                text = "Dismiss",
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    Text(
                        text = state.authError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        if (showDevAuth) {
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
    }

    if (showSettingsDialog) {
        AppSettingsDialog(
            themeMode = state.themeMode,
            onThemeModeChanged = onThemeModeChanged,
            timeFormatMode = state.timeFormatMode,
            onTimeFormatModeChanged = onTimeFormatModeChanged,
            onDismiss = { showSettingsDialog = false }
        )
    }
}
