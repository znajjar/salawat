package com.salawat.app.data

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.random.Random

data class DiceBearStyle(
    val id: String,
    val label: String,
    val category: String
)

enum class DiceBearBackgroundMode(val label: String) {
    AUTO("Auto"),
    SOLID("Solid"),
    GRADIENT("Gradient")
}

data class DiceBearSwatch(
    val hex: String,
    val name: String
)

data class DiceBearConfig(
    val style: String = "adventurer",
    val seed: String = "Salawat",
    val flip: Boolean = false,
    val scale: Int = 100,
    val rotate: Int = 0,
    val backgroundMode: DiceBearBackgroundMode = DiceBearBackgroundMode.AUTO,
    val backgroundColor: String = "a7f2d9",
    val backgroundColor2: String = "ffe5b4",
    val styleOptions: Map<String, String> = emptyMap()
)

sealed class DiceBearTraitOption {
    abstract val key: String
    abstract val label: String

    data class Variant(
        override val key: String,
        override val label: String,
        val values: List<String>,
        val probabilityKey: String? = null
    ) : DiceBearTraitOption()

    data class Color(
        override val key: String,
        override val label: String,
        val swatches: List<String>
    ) : DiceBearTraitOption()
}

object DiceBear {
    const val API_VERSION = "9.x"
    const val BASE_URL = "https://api.dicebear.com/$API_VERSION"

    val STYLES: List<DiceBearStyle> = listOf(
        DiceBearStyle("adventurer", "Adventurer", "Characters"),
        DiceBearStyle("avataaars", "Avataaars", "Characters"),
        DiceBearStyle("lorelei", "Lorelei", "Characters"),
        DiceBearStyle("micah", "Micah", "Characters"),
        DiceBearStyle("notionists", "Notionists", "Characters"),
        DiceBearStyle("open-peeps", "Open Peeps", "Characters"),
        DiceBearStyle("personas", "Personas", "Characters"),
        DiceBearStyle("big-smile", "Big Smile", "Characters"),
        DiceBearStyle("big-ears", "Big Ears", "Characters"),
        DiceBearStyle("miniavs", "Miniavs", "Characters"),
        DiceBearStyle("dylan", "Dylan", "Characters"),
        DiceBearStyle("pixel-art", "Pixel Art", "Retro"),
        DiceBearStyle("bottts", "Bottts", "Fun"),
        DiceBearStyle("bottts-neutral", "Bottts Face", "Fun"),
        DiceBearStyle("fun-emoji", "Fun Emoji", "Fun"),
        DiceBearStyle("thumbs", "Thumbs", "Fun"),
        DiceBearStyle("croodles", "Croodles", "Fun"),
        DiceBearStyle("adventurer-neutral", "Simple Face", "Minimal"),
        DiceBearStyle("lorelei-neutral", "Line Face", "Minimal"),
        DiceBearStyle("initials", "Initials", "Minimal"),
        DiceBearStyle("shapes", "Shapes", "Abstract"),
        DiceBearStyle("rings", "Rings", "Abstract"),
        DiceBearStyle("glass", "Glass", "Abstract"),
        DiceBearStyle("icons", "Icons", "Abstract"),
        DiceBearStyle("identicon", "Identicon", "Abstract")
    )

    val BACKGROUND_SWATCHES: List<DiceBearSwatch> = listOf(
        DiceBearSwatch("a7f2d9", "Mint"),
        DiceBearSwatch("0f6b56", "Emerald"),
        DiceBearSwatch("ffe5b4", "Sand Gold"),
        DiceBearSwatch("c5932c", "Amber"),
        DiceBearSwatch("b6e3f4", "Sky"),
        DiceBearSwatch("c0aede", "Lavender"),
        DiceBearSwatch("d1d4f9", "Periwinkle"),
        DiceBearSwatch("ffd5dc", "Blush"),
        DiceBearSwatch("ffdfbf", "Peach"),
        DiceBearSwatch("c7f9cc", "Sage"),
        DiceBearSwatch("fde68a", "Sunbeam"),
        DiceBearSwatch("fbcfe8", "Rose"),
        DiceBearSwatch("e2e8f0", "Mist"),
        DiceBearSwatch("1e293b", "Night"),
        DiceBearSwatch("312e81", "Indigo"),
        DiceBearSwatch("transparent", "Clear")
    )

    private val SEED_ADJECTIVES = listOf(
        "Fajr", "Noor", "Qamar", "Sabr", "Barakah", "Huda", "Salam", "Safa",
        "Marwa", "Hilal", "Najm", "Rayan", "Zayd", "Ameen", "Kareem", "Sadiq"
    )

    private val URL_REGEX = Regex(
        """^https?://api\.dicebear\.com/9\.x/([a-z0-9-]+)/(png|svg|webp|jpg)(?:\?(.*))?$""",
        RegexOption.IGNORE_CASE
    )

    private val HEX_6_REGEX = Regex("^[a-fA-F0-9]{6}$")

    fun randomSeed(): String {
        val word = SEED_ADJECTIVES[Random.nextInt(SEED_ADJECTIVES.size)]
        val suffix = Random.nextInt(100, 999)
        return "$word-$suffix"
    }

    fun randomStyleId(): String = STYLES[Random.nextInt(STYLES.size)].id

    fun schemaUrl(styleId: String): String = "$BASE_URL/${sanitizeStyle(styleId)}/schema.json"

    fun stylePreviewUrl(styleId: String, seed: String, size: Int = 96): String {
        val cleanSeed = seed.ifBlank { "Salawat" }
        val encodedSeed = encodeParam(cleanSeed)
        return "$BASE_URL/${sanitizeStyle(styleId)}/png?seed=$encodedSeed&size=${size.coerceIn(32, 256)}"
    }

    fun buildUrl(config: DiceBearConfig, size: Int = 256): String {
        val style = sanitizeStyle(config.style)
        val params = mutableListOf<Pair<String, String>>()

        params += "seed" to config.seed.trim().ifEmpty { "Salawat" }
        params += "size" to size.coerceIn(32, 512).toString()

        if (config.flip) {
            params += "flip" to "true"
        }

        val clampedScale = config.scale.coerceIn(50, 150)
        if (clampedScale != 100) {
            params += "scale" to clampedScale.toString()
        }

        val normalizedRotate = ((config.rotate % 360) + 360) % 360
        if (normalizedRotate != 0) {
            params += "rotate" to normalizedRotate.toString()
        }

        when (config.backgroundMode) {
            DiceBearBackgroundMode.AUTO -> Unit
            DiceBearBackgroundMode.SOLID -> {
                val c1 = sanitizeColor(config.backgroundColor)
                params += "backgroundType" to "solid"
                params += "backgroundColor" to c1
            }
            DiceBearBackgroundMode.GRADIENT -> {
                val c1 = sanitizeColor(config.backgroundColor, fallback = "a7f2d9")
                val c2 = sanitizeColor(config.backgroundColor2, fallback = "ffe5b4")
                params += "backgroundType" to "gradientLinear"
                params += "backgroundColor" to "$c1,$c2"
            }
        }

        config.styleOptions
            .entries
            .sortedBy { it.key }
            .forEach { (key, value) ->
                val cleanKey = key.trim()
                val cleanVal = value.trim()
                if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) {
                    params += cleanKey to cleanVal
                }
            }

        val query = params.joinToString("&") { (k, v) ->
            "${encodeParam(k)}=${encodeParam(v)}"
        }
        return "$BASE_URL/$style/png?$query"
    }

    fun parseUrl(url: String?): DiceBearConfig? {
        if (url.isNullOrBlank()) return null
        val match = URL_REGEX.matchEntire(url.trim()) ?: return null
        val style = match.groupValues[1].lowercase()
        val rawQuery = match.groupValues.getOrNull(3).orEmpty()

        var seed = "Salawat"
        var flip = false
        var scale = 100
        var rotate = 0
        var bgType: String? = null
        var bgColors: List<String> = emptyList()
        val styleOptions = linkedMapOf<String, String>()

        if (rawQuery.isNotEmpty()) {
            rawQuery.split("&").forEach { pair ->
                if (pair.isBlank()) return@forEach
                val idx = pair.indexOf('=')
                val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
                val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
                val key = decodeParam(rawKey)
                val value = decodeParam(rawVal)
                when (key) {
                    "seed" -> if (value.isNotBlank()) seed = value
                    "size", "radius" -> Unit
                    "flip" -> flip = value.equals("true", ignoreCase = true)
                    "scale" -> scale = value.toIntOrNull()?.coerceIn(50, 150) ?: 100
                    "rotate" -> rotate = value.toIntOrNull()?.let { ((it % 360) + 360) % 360 } ?: 0
                    "backgroundType" -> bgType = value
                    "backgroundColor" -> {
                        bgColors = value.split(",").mapNotNull { part ->
                            val clean = part.trim().removePrefix("#").lowercase()
                            if (clean == "transparent" || HEX_6_REGEX.matches(clean)) clean else null
                        }
                    }
                    else -> {
                        if (key.isNotBlank() && value.isNotBlank()) {
                            styleOptions[key] = value
                        }
                    }
                }
            }
        }

        val backgroundMode = when {
            bgType.equals("gradientLinear", ignoreCase = true) && bgColors.size >= 2 ->
                DiceBearBackgroundMode.GRADIENT
            bgColors.size >= 2 ->
                DiceBearBackgroundMode.GRADIENT
            bgColors.isNotEmpty() ->
                DiceBearBackgroundMode.SOLID
            else ->
                DiceBearBackgroundMode.AUTO
        }

        return DiceBearConfig(
            style = style,
            seed = seed,
            flip = flip,
            scale = scale,
            rotate = rotate,
            backgroundMode = backgroundMode,
            backgroundColor = bgColors.getOrNull(0) ?: "a7f2d9",
            backgroundColor2 = bgColors.getOrNull(1) ?: "ffe5b4",
            styleOptions = styleOptions
        )
    }

    fun formatLabel(raw: String): String {
        if (raw.isBlank()) return raw
        val spaced = raw
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace(Regex("([a-zA-Z])(\\d+)"), "$1 $2")
            .replace('_', ' ')
            .replace('-', ' ')
            .trim()
        return spaced.split(Regex("\\s+")).joinToString(" ") { word ->
            val numeric = word.toIntOrNull()
            if (numeric != null) {
                numeric.toString()
            } else {
                word.replaceFirstChar { it.uppercaseChar() }
            }
        }
    }

    private fun sanitizeStyle(styleId: String): String {
        val clean = styleId.trim().lowercase().replace(Regex("[^a-z0-9-]"), "")
        return clean.ifEmpty { "adventurer" }
    }

    private fun sanitizeColor(color: String, fallback: String = "a7f2d9"): String {
        val clean = color.trim().removePrefix("#").lowercase()
        return when {
            clean == "transparent" -> "transparent"
            HEX_6_REGEX.matches(clean) -> clean
            else -> fallback
        }
    }

    private fun encodeParam(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun decodeParam(value: String): String =
        try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
}

object DiceBearSchemaParser {
    private val IGNORED_KEYS = setOf(
        "seed",
        "flip",
        "rotate",
        "scale",
        "radius",
        "size",
        "backgroundColor",
        "backgroundType",
        "backgroundRotation",
        "translateX",
        "translateY",
        "clip",
        "randomizeIds"
    )

    private val HEX_6_REGEX = Regex("^[a-fA-F0-9]{6}$")

    private val PRIORITY_ORDER = listOf(
        "skinColor",
        "hair",
        "hairColor",
        "top",
        "eyes",
        "eyebrows",
        "mouth",
        "nose",
        "glasses",
        "accessories",
        "facialHair",
        "facialHairColor",
        "clothing",
        "clothesColor",
        "hat",
        "earrings",
        "features",
        "head",
        "face",
        "baseColor"
    )

    fun parse(schemaJson: String): List<DiceBearTraitOption> {
        val root = JSONObject(schemaJson)
        val props = root.optJSONObject("properties") ?: return emptyList()

        val allKeys = mutableListOf<String>()
        val iter = props.keys()
        while (iter.hasNext()) {
            allKeys += iter.next()
        }

        val probabilityKeys = allKeys
            .filter { it.endsWith("Probability") }
            .toSet()

        val result = mutableListOf<DiceBearTraitOption>()

        for (key in allKeys) {
            if (key in IGNORED_KEYS || key.endsWith("Probability")) continue
            val def = props.optJSONObject(key) ?: continue
            val items = def.optJSONObject("items") ?: continue

            val enumArr = items.optJSONArray("enum")
            if (enumArr != null && enumArr.length() > 0) {
                val values = buildList {
                    for (i in 0 until enumArr.length()) {
                        val v = enumArr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
                if (values.isNotEmpty()) {
                    val probKey = "${key}Probability".takeIf { it in probabilityKeys }
                    result += DiceBearTraitOption.Variant(
                        key = key,
                        label = DiceBear.formatLabel(key),
                        values = values,
                        probabilityKey = probKey
                    )
                }
                continue
            }

            val pattern = items.optString("pattern", "")
            val isColor = pattern.contains("[a-fA-F0-9]{6}") ||
                key.endsWith("Color", ignoreCase = true) ||
                key.equals("color", ignoreCase = true)

            if (isColor) {
                val defaultArr = def.optJSONArray("default")
                val swatches = buildList {
                    if (defaultArr != null) {
                        for (i in 0 until defaultArr.length()) {
                            val raw = defaultArr.optString(i).trim().removePrefix("#").lowercase()
                            if (HEX_6_REGEX.matches(raw) && raw !in this) {
                                add(raw)
                            }
                        }
                    }
                }
                if (swatches.isNotEmpty()) {
                    result += DiceBearTraitOption.Color(
                        key = key,
                        label = DiceBear.formatLabel(key),
                        swatches = swatches
                    )
                }
            }
        }

        return result.sortedWith(
            compareBy<DiceBearTraitOption> { trait ->
                val idx = PRIORITY_ORDER.indexOf(trait.key)
                if (idx >= 0) idx else PRIORITY_ORDER.size
            }.thenBy { it.label }
        )
    }
}
