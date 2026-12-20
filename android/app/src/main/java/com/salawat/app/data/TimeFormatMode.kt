package com.salawat.app.data

enum class TimeFormatMode(
    val storageKey: String,
    val label: String,
    val description: String
) {
    SYSTEM("system", "System", "Match device time format"),
    H12("12h", "12-hour", "Always use 12-hour time (e.g. 5:30 PM)"),
    H24("24h", "24-hour", "Always use 24-hour time (e.g. 17:30)");

    fun is24Hour(systemIs24Hour: Boolean): Boolean = when (this) {
        SYSTEM -> systemIs24Hour
        H12 -> false
        H24 -> true
    }

    companion object {
        fun fromStorage(value: String?): TimeFormatMode =
            entries.firstOrNull { it.storageKey.equals(value?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}
