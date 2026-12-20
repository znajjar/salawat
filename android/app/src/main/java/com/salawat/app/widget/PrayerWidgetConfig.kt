package com.salawat.app.widget

import android.content.Context
import org.json.JSONObject
import kotlin.math.roundToInt

enum class WidgetTheme(
    val key: String,
    val label: String,
    val defaultOpacityPercent: Int
) {
    SYSTEM("system", "System", 94),
    LIGHT("light", "Light", 96),
    DARK("dark", "Dark", 94),
    EMERALD("emerald", "Emerald", 96),
    TRANSPARENT_LIGHT("transparent_light", "Clear (Light text)", 0),
    TRANSPARENT_DARK("transparent_dark", "Clear (Dark text)", 0);

    companion object {
        fun fromKey(key: String?): WidgetTheme =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: SYSTEM
    }
}

enum class WidgetAccent(val key: String, val label: String) {
    EMERALD("emerald", "Emerald"),
    GOLD("gold", "Gold"),
    BLUE("blue", "Blue"),
    ROSE("rose", "Rose"),
    MONOCHROME("mono", "Mono");

    companion object {
        fun fromKey(key: String?): WidgetAccent =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: EMERALD
    }
}

enum class WidgetTimeFormat(val key: String, val label: String) {
    SYSTEM("system", "Auto"),
    H12("12h", "12-hour"),
    H24("24h", "24-hour");

    fun is24Hour(defaultIs24Hour: Boolean): Boolean = when (this) {
        SYSTEM -> defaultIs24Hour
        H12 -> false
        H24 -> true
    }

    companion object {
        fun fromKey(key: String?): WidgetTimeFormat {
            val clean = key?.trim() ?: return SYSTEM
            if (clean.equals("auto", ignoreCase = true)) return SYSTEM
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: SYSTEM
        }
    }
}

enum class WidgetTextSize(
    val key: String,
    val label: String,
    val labelSp: Float,
    val timeSp: Float
) {
    SMALL("small", "Small", 10f, 12.5f),
    MEDIUM("medium", "Medium", 11f, 14f),
    LARGE("large", "Large", 12f, 15.5f);

    companion object {
        fun fromKey(key: String?): WidgetTextSize =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: MEDIUM
    }
}

enum class WidgetCornerStyle(
    val key: String,
    val label: String,
    val radiusDp: Float
) {
    COMPACT("compact", "Compact", 10f),
    ROUNDED("rounded", "Rounded", 20f),
    PILL("pill", "Pill", 28f);

    companion object {
        fun fromKey(key: String?): WidgetCornerStyle =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: ROUNDED
    }
}

data class PrayerWidgetConfig(
    val theme: WidgetTheme = WidgetTheme.SYSTEM,
    val accent: WidgetAccent = WidgetAccent.EMERALD,
    val timeFormat: WidgetTimeFormat = WidgetTimeFormat.SYSTEM,
    val textSize: WidgetTextSize = WidgetTextSize.MEDIUM,
    val cornerStyle: WidgetCornerStyle = WidgetCornerStyle.ROUNDED,
    val backgroundOpacityPercent: Int = WidgetTheme.SYSTEM.defaultOpacityPercent,
    val highlightActivePrayer: Boolean = true,
    val showLoggedStatus: Boolean = true,
    val compactLabels: Boolean = false
) {
    val clampedOpacityPercent: Int
        get() = backgroundOpacityPercent.coerceIn(0, 100)

    fun toJson(): JSONObject = JSONObject()
        .put("theme", theme.key)
        .put("accent", accent.key)
        .put("time_format", timeFormat.key)
        .put("text_size", textSize.key)
        .put("corner_style", cornerStyle.key)
        .put("background_opacity_percent", clampedOpacityPercent)
        .put("highlight_active_prayer", highlightActivePrayer)
        .put("show_logged_status", showLoggedStatus)
        .put("compact_labels", compactLabels)

    companion object {
        fun fromJson(json: JSONObject): PrayerWidgetConfig {
            val theme = WidgetTheme.fromKey(json.optString("theme", ""))
            return PrayerWidgetConfig(
                theme = theme,
                accent = WidgetAccent.fromKey(json.optString("accent", "")),
                timeFormat = WidgetTimeFormat.fromKey(json.optString("time_format", "")),
                textSize = WidgetTextSize.fromKey(json.optString("text_size", "")),
                cornerStyle = WidgetCornerStyle.fromKey(json.optString("corner_style", "")),
                backgroundOpacityPercent = json.optInt(
                    "background_opacity_percent",
                    theme.defaultOpacityPercent
                ).coerceIn(0, 100),
                highlightActivePrayer = json.optBoolean("highlight_active_prayer", true),
                showLoggedStatus = json.optBoolean("show_logged_status", true),
                compactLabels = json.optBoolean("compact_labels", false)
            )
        }
    }
}

data class WidgetPalette(
    val backgroundRgb: Int,
    val backgroundAlpha: Int,
    val primaryTextColor: Int,
    val secondaryTextColor: Int,
    val loggedLabelColor: Int,
    val highlightBgRgb: Int,
    val highlightBgAlpha: Int,
    val highlightLabelColor: Int,
    val highlightTimeColor: Int,
    val isDarkSurface: Boolean
)

fun resolveWidgetPalette(config: PrayerWidgetConfig, isSystemDark: Boolean): WidgetPalette {
    val isDarkSurface = when (config.theme) {
        WidgetTheme.SYSTEM -> isSystemDark
        WidgetTheme.LIGHT, WidgetTheme.TRANSPARENT_DARK -> false
        WidgetTheme.DARK, WidgetTheme.EMERALD, WidgetTheme.TRANSPARENT_LIGHT -> true
    }

    val backgroundRgb = when (config.theme) {
        WidgetTheme.SYSTEM -> if (isSystemDark) 0xFF171E1B.toInt() else 0xFFFFFFFF.toInt()
        WidgetTheme.LIGHT -> 0xFFFFFFFF.toInt()
        WidgetTheme.DARK -> 0xFF141B18.toInt()
        WidgetTheme.EMERALD -> 0xFF0B4F3F.toInt()
        WidgetTheme.TRANSPARENT_LIGHT -> 0xFF101815.toInt()
        WidgetTheme.TRANSPARENT_DARK -> 0xFFFFFFFF.toInt()
    }

    val backgroundAlpha = ((config.clampedOpacityPercent / 100.0) * 255.0).roundToInt().coerceIn(0, 255)

    val primaryTextColor = if (isDarkSurface) 0xFFF2F7F4.toInt() else 0xFF141E1B.toInt()
    val secondaryTextColor = if (isDarkSurface) 0xFFB8C9C2.toInt() else 0xFF4A5C55.toInt()

    val accentColor = when (config.accent) {
        WidgetAccent.EMERALD -> if (isDarkSurface) 0xFF6CD9BC.toInt() else 0xFF0F6B56.toInt()
        WidgetAccent.GOLD -> if (isDarkSurface) 0xFFE9BA58.toInt() else 0xFFB57F16.toInt()
        WidgetAccent.BLUE -> if (isDarkSurface) 0xFF7CB3FF.toInt() else 0xFF1B5FB8.toInt()
        WidgetAccent.ROSE -> if (isDarkSurface) 0xFFF08CA8.toInt() else 0xFFB3385A.toInt()
        WidgetAccent.MONOCHROME -> primaryTextColor
    }

    val highlightBgRgb = when {
        config.theme == WidgetTheme.EMERALD && config.accent == WidgetAccent.EMERALD -> 0xFFA7F2D9.toInt()
        else -> accentColor
    }
    val highlightBgAlpha = if (isDarkSurface) 54 else 38

    val loggedLabelColor = if (isDarkSurface) {
        0xFF7AE0C1.toInt()
    } else {
        0xFF0F6B56.toInt()
    }

    return WidgetPalette(
        backgroundRgb = backgroundRgb,
        backgroundAlpha = backgroundAlpha,
        primaryTextColor = primaryTextColor,
        secondaryTextColor = secondaryTextColor,
        loggedLabelColor = loggedLabelColor,
        highlightBgRgb = highlightBgRgb,
        highlightBgAlpha = highlightBgAlpha,
        highlightLabelColor = accentColor,
        highlightTimeColor = primaryTextColor,
        isDarkSurface = isDarkSurface
    )
}

class WidgetConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(appWidgetId: Int): PrayerWidgetConfig {
        val raw = prefs.getString(keyFor(appWidgetId), null)
            ?: prefs.getString(KEY_LAST_USED, null)
            ?: return PrayerWidgetConfig()
        return try {
            PrayerWidgetConfig.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            PrayerWidgetConfig()
        }
    }

    fun save(appWidgetId: Int, config: PrayerWidgetConfig) {
        val serialized = config.toJson().toString()
        prefs.edit()
            .putString(keyFor(appWidgetId), serialized)
            .putString(KEY_LAST_USED, serialized)
            .apply()
    }

    fun delete(appWidgetId: Int) {
        prefs.edit().remove(keyFor(appWidgetId)).apply()
    }

    fun loadDefault(): PrayerWidgetConfig {
        val raw = prefs.getString(KEY_LAST_USED, null) ?: return PrayerWidgetConfig()
        return try {
            PrayerWidgetConfig.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            PrayerWidgetConfig()
        }
    }

    private fun keyFor(appWidgetId: Int): String = "widget_cfg_$appWidgetId"

    companion object {
        private const val PREFS_NAME = "salawat_widget_prefs"
        private const val KEY_LAST_USED = "widget_cfg_last_used"
    }
}
