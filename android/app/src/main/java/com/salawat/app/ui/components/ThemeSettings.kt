package com.salawat.app.ui.components

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.TimeFormatMode
import com.salawat.app.ui.theme.SalawatTheme

@Composable
fun rememberSystemIs24Hour(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    var is24Hour by remember(context) {
        mutableStateOf(DateFormat.is24HourFormat(context))
    }

    LaunchedEffect(context, configuration) {
        is24Hour = DateFormat.is24HourFormat(context)
    }

    DisposableEffect(context, lifecycleOwner) {
        val refresh = {
            is24Hour = DateFormat.is24HourFormat(context)
        }
        refresh()

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                refresh()
            }
        }
        val registered = try {
            context.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.TIME_12_24),
                false,
                contentObserver
            )
            true
        } catch (_: Exception) {
            false
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            if (registered) {
                try {
                    context.contentResolver.unregisterContentObserver(contentObserver)
                } catch (_: Exception) {
                    // Ignore
                }
            }
        }
    }

    return is24Hour
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeModeSelector(
    selectedMode: ThemeMode,
    onSelectMode: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val systemInDark = isSystemInDarkTheme()
    val helperText = when (selectedMode) {
        ThemeMode.SYSTEM -> "Matches your device theme (currently ${if (systemInDark) "Dark" else "Light"})."
        ThemeMode.LIGHT -> selectedMode.description
        ThemeMode.DARK -> selectedMode.description
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = ThemeMode.entries.size
                    ),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        inactiveContainerColor = MaterialTheme.colorScheme.surface,
                        inactiveContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    label = {
                        Text(
                            text = mode.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
        Text(
            text = helperText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeFormatSelector(
    selectedMode: TimeFormatMode,
    onSelectMode: (TimeFormatMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val systemIs24Hour = rememberSystemIs24Hour()
    val helperText = when (selectedMode) {
        TimeFormatMode.SYSTEM -> "Matches your device setting (currently ${if (systemIs24Hour) "24-hour" else "12-hour"})."
        TimeFormatMode.H12 -> selectedMode.description
        TimeFormatMode.H24 -> selectedMode.description
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            TimeFormatMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = TimeFormatMode.entries.size
                    ),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        inactiveContainerColor = MaterialTheme.colorScheme.surface,
                        inactiveContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    label = {
                        Text(
                            text = mode.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
        Text(
            text = helperText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun AppSettingsCard(
    themeMode: ThemeMode,
    onThemeModeChanged: (ThemeMode) -> Unit,
    timeFormatMode: TimeFormatMode = TimeFormatMode.SYSTEM,
    onTimeFormatModeChanged: (TimeFormatMode) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "App Settings",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Appearance",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ThemeModeSelector(
                selectedMode = themeMode,
                onSelectMode = onThemeModeChanged
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            Text(
                text = "Time Format",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TimeFormatSelector(
                selectedMode = timeFormatMode,
                onSelectMode = onTimeFormatModeChanged
            )
        }
    }
}

@Composable
fun AppSettingsDialog(
    themeMode: ThemeMode,
    onThemeModeChanged: (ThemeMode) -> Unit,
    timeFormatMode: TimeFormatMode = TimeFormatMode.SYSTEM,
    onTimeFormatModeChanged: (TimeFormatMode) -> Unit = {},
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("App Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ThemeModeSelector(
                    selectedMode = themeMode,
                    onSelectMode = onThemeModeChanged
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(
                    text = "Time Format",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TimeFormatSelector(
                    selectedMode = timeFormatMode,
                    onSelectMode = onTimeFormatModeChanged
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Preview(name = "App Settings Card - Light", showBackground = true)
@Composable
private fun AppSettingsCardLightPreview() {
    SalawatTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            AppSettingsCard(
                themeMode = ThemeMode.SYSTEM,
                onThemeModeChanged = {},
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Preview(name = "App Settings Card - Dark", showBackground = true)
@Composable
private fun AppSettingsCardDarkPreview() {
    SalawatTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            AppSettingsCard(
                themeMode = ThemeMode.DARK,
                onThemeModeChanged = {},
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}
