package com.salawat.app.data

enum class ThemeMode(
    val storageKey: String,
    val label: String,
    val description: String
) {
    SYSTEM("system", "System", "Match device theme"),
    LIGHT("light", "Light", "Always use light theme"),
    DARK("dark", "Dark", "Always use dark theme");

    fun isDark(systemInDarkTheme: Boolean): Boolean = when (this) {
        SYSTEM -> systemInDarkTheme
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.storageKey.equals(value?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}
