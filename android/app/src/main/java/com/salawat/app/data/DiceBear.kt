package com.salawat.app.data

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.random.Random

enum class AvatarBackgroundMode(val label: String) {
    SOLID("Solid"),
    GRADIENT("Gradient")
}

enum class TopCategory(val label: String) {
    ALL("All"),
    HEADWEAR("Headwear"),
    SHORT("Short"),
    LONG("Long")
}

data class AvatarSwatch(
    val hex: String,
    val name: String
)

data class AvatarOption(
    val id: String?,
    val label: String,
    val category: TopCategory = TopCategory.ALL
)

data class AvataaarsConfig(
    val skinColor: String = "edb98a",
    val top: String? = "shortFlat",
    val hairColor: String = "2c1b18",
    val hatColor: String = "25557c",
    val eyes: String = "default",
    val eyebrows: String = "defaultNatural",
    val mouth: String = "smile",
    val facialHair: String? = null,
    val facialHairColor: String = "2c1b18",
    val accessories: String? = null,
    val accessoriesColor: String = "262e33",
    val clothing: String = "hoodie",
    val clothesColor: String = "0f6b56",
    val clothingGraphic: String = "diamond",
    val backgroundMode: AvatarBackgroundMode = AvatarBackgroundMode.SOLID,
    val backgroundColor: String = "a7f2d9",
    val backgroundColor2: String = "ffe5b4",
    val flip: Boolean = false
) {
    val isHeadwearTop: Boolean
        get() = top != null && DiceBear.isHeadwear(top)
}

object DiceBear {
    const val API_VERSION = "9.x"
    const val STYLE = "avataaars"
    const val BASE_URL = "https://api.dicebear.com/$API_VERSION/$STYLE"

    private const val PREVIEW_NEUTRAL_BG = "f1f5f9"

    val SKIN_SWATCHES: List<AvatarSwatch> = listOf(
        AvatarSwatch("ffdbb4", "Light"),
        AvatarSwatch("edb98a", "Fair"),
        AvatarSwatch("d08b5b", "Warm Tan"),
        AvatarSwatch("ae5d29", "Brown"),
        AvatarSwatch("614335", "Deep"),
        AvatarSwatch("fd9841", "Golden"),
        AvatarSwatch("f8d25c", "Warm Yellow")
    )

    val HAIR_SWATCHES: List<AvatarSwatch> = listOf(
        AvatarSwatch("2c1b18", "Black"),
        AvatarSwatch("4a312c", "Espresso"),
        AvatarSwatch("724133", "Dark Brown"),
        AvatarSwatch("a55728", "Auburn"),
        AvatarSwatch("b58143", "Light Brown"),
        AvatarSwatch("d6b370", "Blonde"),
        AvatarSwatch("ecdcbf", "Platinum"),
        AvatarSwatch("c93305", "Copper"),
        AvatarSwatch("e8e1e1", "Silver"),
        AvatarSwatch("f59797", "Rose")
    )

    val FABRIC_SWATCHES: List<AvatarSwatch> = listOf(
        AvatarSwatch("0f6b56", "Emerald"),
        AvatarSwatch("262e33", "Charcoal"),
        AvatarSwatch("3c4f5c", "Slate"),
        AvatarSwatch("25557c", "Navy"),
        AvatarSwatch("5199e4", "Cobalt"),
        AvatarSwatch("65c9ff", "Sky"),
        AvatarSwatch("a7ffc4", "Mint"),
        AvatarSwatch("c5932c", "Gold"),
        AvatarSwatch("ffdeb5", "Cream"),
        AvatarSwatch("ffafb9", "Blush"),
        AvatarSwatch("ff5c5c", "Coral"),
        AvatarSwatch("ff488e", "Berry"),
        AvatarSwatch("929598", "Gray"),
        AvatarSwatch("e6e6e6", "Silver"),
        AvatarSwatch("ffffff", "White")
    )

    val BACKGROUND_SWATCHES: List<AvatarSwatch> = listOf(
        AvatarSwatch("a7f2d9", "Mint"),
        AvatarSwatch("0f6b56", "Emerald"),
        AvatarSwatch("ffe5b4", "Sand Gold"),
        AvatarSwatch("c5932c", "Amber"),
        AvatarSwatch("b6e3f4", "Sky"),
        AvatarSwatch("c0aede", "Lavender"),
        AvatarSwatch("d1d4f9", "Periwinkle"),
        AvatarSwatch("ffd5dc", "Blush"),
        AvatarSwatch("ffdfbf", "Peach"),
        AvatarSwatch("c7f9cc", "Sage"),
        AvatarSwatch("fde68a", "Sunbeam"),
        AvatarSwatch("e2e8f0", "Mist"),
        AvatarSwatch("1e293b", "Night"),
        AvatarSwatch("312e81", "Indigo")
    )

    private val HEADWEAR_IDS: Set<String> = setOf(
        "hijab",
        "turban",
        "hat",
        "winterHat1",
        "winterHat02",
        "winterHat03",
        "winterHat04"
    )

    val TOP_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption(null, "None", TopCategory.SHORT),
        // Headwear
        AvatarOption("hijab", "Hijab", TopCategory.HEADWEAR),
        AvatarOption("turban", "Turban", TopCategory.HEADWEAR),
        AvatarOption("hat", "Classic Hat", TopCategory.HEADWEAR),
        AvatarOption("winterHat1", "Beanie", TopCategory.HEADWEAR),
        AvatarOption("winterHat02", "Knit Cap", TopCategory.HEADWEAR),
        AvatarOption("winterHat03", "Pom Beanie", TopCategory.HEADWEAR),
        AvatarOption("winterHat04", "Earflap", TopCategory.HEADWEAR),
        // Short Hair
        AvatarOption("shortFlat", "Short Flat", TopCategory.SHORT),
        AvatarOption("shortRound", "Short Round", TopCategory.SHORT),
        AvatarOption("shortWaved", "Short Waved", TopCategory.SHORT),
        AvatarOption("shortCurly", "Short Curly", TopCategory.SHORT),
        AvatarOption("theCaesar", "Caesar", TopCategory.SHORT),
        AvatarOption("theCaesarAndSidePart", "Side Part", TopCategory.SHORT),
        AvatarOption("shaggy", "Shaggy", TopCategory.SHORT),
        AvatarOption("frizzle", "Frizzle", TopCategory.SHORT),
        AvatarOption("dreads01", "Short Locs", TopCategory.SHORT),
        AvatarOption("dreads02", "Medium Locs", TopCategory.SHORT),
        AvatarOption("sides", "Classic Sides", TopCategory.SHORT),
        AvatarOption("shaggyMullet", "Mullet", TopCategory.SHORT),
        // Long & Medium Hair
        AvatarOption("straight01", "Straight", TopCategory.LONG),
        AvatarOption("straight02", "Long Straight", TopCategory.LONG),
        AvatarOption("straightAndStrand", "Parted", TopCategory.LONG),
        AvatarOption("bob", "Bob", TopCategory.LONG),
        AvatarOption("bun", "Bun", TopCategory.LONG),
        AvatarOption("curly", "Curly", TopCategory.LONG),
        AvatarOption("curvy", "Curvy", TopCategory.LONG),
        AvatarOption("bigHair", "Voluminous", TopCategory.LONG),
        AvatarOption("longButNotTooLong", "Shoulder", TopCategory.LONG),
        AvatarOption("miaWallace", "Bangs Bob", TopCategory.LONG),
        AvatarOption("fro", "Afro", TopCategory.LONG),
        AvatarOption("froBand", "Afro Band", TopCategory.LONG),
        AvatarOption("dreads", "Long Locs", TopCategory.LONG),
        AvatarOption("frida", "Crown Braid", TopCategory.LONG),
        AvatarOption("shavedSides", "Undercut", TopCategory.LONG)
    )

    val EYES_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption("default", "Default"),
        AvatarOption("happy", "Happy"),
        AvatarOption("wink", "Wink"),
        AvatarOption("winkWacky", "Playful"),
        AvatarOption("side", "Side Look"),
        AvatarOption("surprised", "Surprised"),
        AvatarOption("closed", "Peaceful"),
        AvatarOption("squint", "Squint"),
        AvatarOption("hearts", "Hearts"),
        AvatarOption("eyeRoll", "Eye Roll"),
        AvatarOption("cry", "Teary"),
        AvatarOption("xDizzy", "Dizzy")
    )

    val EYEBROWS_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption("defaultNatural", "Natural"),
        AvatarOption("default", "Classic"),
        AvatarOption("raisedExcitedNatural", "Raised"),
        AvatarOption("flatNatural", "Flat"),
        AvatarOption("upDownNatural", "Curious"),
        AvatarOption("sadConcernedNatural", "Soft"),
        AvatarOption("frownNatural", "Focused"),
        AvatarOption("angryNatural", "Stern"),
        AvatarOption("unibrowNatural", "Unibrow"),
        AvatarOption("raisedExcited", "Bold Raised"),
        AvatarOption("upDown", "Bold Curious"),
        AvatarOption("sadConcerned", "Bold Soft"),
        AvatarOption("angry", "Bold Stern")
    )

    val MOUTH_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption("smile", "Smile"),
        AvatarOption("default", "Calm"),
        AvatarOption("twinkle", "Grin"),
        AvatarOption("serious", "Serious"),
        AvatarOption("eating", "Cheeky"),
        AvatarOption("tongue", "Playful"),
        AvatarOption("concerned", "Concerned"),
        AvatarOption("disbelief", "Surprised"),
        AvatarOption("sad", "Sad"),
        AvatarOption("grimace", "Grimace"),
        AvatarOption("screamOpen", "Whoa")
    )

    val FACIAL_HAIR_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption(null, "None"),
        AvatarOption("beardLight", "Light Beard"),
        AvatarOption("beardMedium", "Medium Beard"),
        AvatarOption("beardMajestic", "Full Beard"),
        AvatarOption("moustacheFancy", "Fancy Stache"),
        AvatarOption("moustacheMagnum", "Thick Stache")
    )

    val ACCESSORIES_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption(null, "None"),
        AvatarOption("round", "Round"),
        AvatarOption("prescription01", "Classic"),
        AvatarOption("prescription02", "Modern"),
        AvatarOption("wayfarers", "Wayfarers"),
        AvatarOption("sunglasses", "Sunglasses"),
        AvatarOption("kurt", "Retro"),
        AvatarOption("eyepatch", "Eyepatch")
    )

    val CLOTHING_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption("hoodie", "Hoodie"),
        AvatarOption("collarAndSweater", "Sweater"),
        AvatarOption("blazerAndShirt", "Blazer"),
        AvatarOption("blazerAndSweater", "Blazer Knit"),
        AvatarOption("shirtCrewNeck", "Crew Neck"),
        AvatarOption("shirtVNeck", "V-Neck"),
        AvatarOption("shirtScoopNeck", "Scoop Neck"),
        AvatarOption("graphicShirt", "Graphic Tee"),
        AvatarOption("overall", "Overalls")
    )

    val GRAPHIC_OPTIONS: List<AvatarOption> = listOf(
        AvatarOption("diamond", "Diamond"),
        AvatarOption("bear", "Bear"),
        AvatarOption("deer", "Deer"),
        AvatarOption("pizza", "Pizza"),
        AvatarOption("hola", "Hola"),
        AvatarOption("cumbia", "Cumbia"),
        AvatarOption("bat", "Bat"),
        AvatarOption("resist", "Star")
    )

    private val VALID_TOPS = TOP_OPTIONS.mapNotNull { it.id }.toSet()
    private val VALID_EYES = EYES_OPTIONS.mapNotNull { it.id }.toSet()
    private val VALID_EYEBROWS = EYEBROWS_OPTIONS.mapNotNull { it.id }.toSet()
    private val VALID_MOUTHS = MOUTH_OPTIONS.mapNotNull { it.id }.toSet() + "vomit"
    private val VALID_FACIAL_HAIRS = FACIAL_HAIR_OPTIONS.mapNotNull { it.id }.toSet()
    private val VALID_ACCESSORIES = ACCESSORIES_OPTIONS.mapNotNull { it.id }.toSet()
    private val VALID_CLOTHING = CLOTHING_OPTIONS.mapNotNull { it.id }.toSet()
    private val VALID_GRAPHICS = GRAPHIC_OPTIONS.mapNotNull { it.id }.toSet() + setOf("skull", "skullOutline")

    private val AVATAAARS_URL_REGEX = Regex(
        """^https?://api\.dicebear\.com/9\.x/avataaars/(png|svg|webp|jpg)(?:\?(.*))?$""",
        RegexOption.IGNORE_CASE
    )
    private val HEX_6_REGEX = Regex("^[a-fA-F0-9]{6}$")

    fun isHeadwear(topId: String?): Boolean = topId != null && topId in HEADWEAR_IDS

    fun defaultConfigForName(displayName: String): AvataaarsConfig {
        val seed = abs(displayName.trim().lowercase().ifEmpty { "salawat" }.hashCode())
        val starterSkins = listOf("ffdbb4", "edb98a", "d08b5b", "ae5d29", "614335")
        val starterTops = listOf("shortFlat", "shortWaved", "shortRound", "theCaesar", "hijab", "curly", "bob")
        val starterHair = listOf("2c1b18", "4a312c", "724133", "a55728")
        val starterClothes = listOf("hoodie", "collarAndSweater", "shirtCrewNeck", "blazerAndShirt")
        val starterClothColors = listOf("0f6b56", "25557c", "3c4f5c", "262e33", "5199e4")
        val starterBgs = listOf("a7f2d9", "ffe5b4", "b6e3f4", "c0aede", "c7f9cc", "ffdfbf")

        val hair = starterHair[seed % starterHair.size]
        return AvataaarsConfig(
            skinColor = starterSkins[seed % starterSkins.size],
            top = starterTops[(seed / 3) % starterTops.size],
            hairColor = hair,
            hatColor = starterClothColors[(seed / 5) % starterClothColors.size],
            eyes = "default",
            eyebrows = "defaultNatural",
            mouth = "smile",
            facialHair = null,
            facialHairColor = hair,
            accessories = null,
            accessoriesColor = "262e33",
            clothing = starterClothes[(seed / 7) % starterClothes.size],
            clothesColor = starterClothColors[(seed / 11) % starterClothColors.size],
            clothingGraphic = "diamond",
            backgroundMode = AvatarBackgroundMode.SOLID,
            backgroundColor = starterBgs[(seed / 13) % starterBgs.size],
            backgroundColor2 = "ffe5b4",
            flip = false
        )
    }

    fun randomConfig(rng: Random = Random.Default): AvataaarsConfig {
        val naturalSkins = SKIN_SWATCHES.take(5)
        val naturalHair = HAIR_SWATCHES.take(6)
        val friendlyEyes = listOf("default", "happy", "wink", "side", "surprised")
        val friendlyBrows = listOf("defaultNatural", "default", "raisedExcitedNatural", "flatNatural", "upDownNatural")
        val friendlyMouths = listOf("smile", "default", "twinkle", "serious")

        val skin = naturalSkins[rng.nextInt(naturalSkins.size)].hex
        val hair = naturalHair[rng.nextInt(naturalHair.size)].hex
        val topChoice = TOP_OPTIONS[rng.nextInt(TOP_OPTIONS.size)].id
        val hat = FABRIC_SWATCHES[rng.nextInt(FABRIC_SWATCHES.size)].hex
        val hasBeard = topChoice != "hijab" && rng.nextInt(100) < 30
        val beard = if (hasBeard) {
            val nonNullBeards = FACIAL_HAIR_OPTIONS.mapNotNull { it.id }
            nonNullBeards[rng.nextInt(nonNullBeards.size)]
        } else {
            null
        }
        val hasGlasses = rng.nextInt(100) < 30
        val glasses = if (hasGlasses) {
            val nonNullGlasses = ACCESSORIES_OPTIONS.mapNotNull { it.id }.filter { it != "eyepatch" }
            nonNullGlasses[rng.nextInt(nonNullGlasses.size)]
        } else {
            null
        }
        val cloth = CLOTHING_OPTIONS[rng.nextInt(CLOTHING_OPTIONS.size)].id ?: "hoodie"
        val clothColor = FABRIC_SWATCHES[rng.nextInt(FABRIC_SWATCHES.size)].hex
        val bgMode = if (rng.nextInt(100) < 35) AvatarBackgroundMode.GRADIENT else AvatarBackgroundMode.SOLID
        val bg1 = BACKGROUND_SWATCHES[rng.nextInt(BACKGROUND_SWATCHES.size)].hex
        val bg2 = BACKGROUND_SWATCHES
            .filter { it.hex != bg1 }
            .let { it[rng.nextInt(it.size)].hex }

        return AvataaarsConfig(
            skinColor = skin,
            top = topChoice,
            hairColor = hair,
            hatColor = hat,
            eyes = friendlyEyes[rng.nextInt(friendlyEyes.size)],
            eyebrows = friendlyBrows[rng.nextInt(friendlyBrows.size)],
            mouth = friendlyMouths[rng.nextInt(friendlyMouths.size)],
            facialHair = beard,
            facialHairColor = hair,
            accessories = glasses,
            accessoriesColor = FABRIC_SWATCHES[rng.nextInt(5)].hex,
            clothing = cloth,
            clothesColor = clothColor,
            clothingGraphic = GRAPHIC_OPTIONS[rng.nextInt(GRAPHIC_OPTIONS.size)].id ?: "diamond",
            backgroundMode = bgMode,
            backgroundColor = bg1,
            backgroundColor2 = bg2,
            flip = false
        )
    }

    fun buildUrl(
        config: AvataaarsConfig,
        size: Int = 256,
        format: String = "png",
        scaleOverride: Int? = null,
        translateYOverride: Int? = null
    ): String {
        val params = mutableListOf<Pair<String, String>>()

        if (format == "png") {
            params += "size" to size.coerceIn(32, 512).toString()
        }

        if (config.flip) {
            params += "flip" to "true"
        }

        if (scaleOverride != null && scaleOverride != 100) {
            params += "scale" to scaleOverride.coerceIn(50, 160).toString()
        }

        if (translateYOverride != null && translateYOverride != 0) {
            params += "translateY" to translateYOverride.coerceIn(-40, 40).toString()
        }

        when (config.backgroundMode) {
            AvatarBackgroundMode.SOLID -> {
                params += "backgroundType" to "solid"
                params += "backgroundColor" to sanitizeHex(config.backgroundColor, "a7f2d9")
            }
            AvatarBackgroundMode.GRADIENT -> {
                val c1 = sanitizeHex(config.backgroundColor, "a7f2d9")
                val c2 = sanitizeHex(config.backgroundColor2, "ffe5b4")
                params += "backgroundType" to "gradientLinear"
                params += "backgroundColor" to "$c1,$c2"
            }
        }

        params += "skinColor" to sanitizeHex(config.skinColor, "edb98a")

        if (config.top != null && config.top in VALID_TOPS) {
            params += "top" to config.top
            params += "topProbability" to "100"
            if (isHeadwear(config.top)) {
                params += "hatColor" to sanitizeHex(config.hatColor, "25557c")
            } else {
                params += "hairColor" to sanitizeHex(config.hairColor, "2c1b18")
            }
        } else {
            params += "topProbability" to "0"
        }

        params += "eyes" to (config.eyes.takeIf { it in VALID_EYES } ?: "default")
        params += "eyebrows" to (config.eyebrows.takeIf { it in VALID_EYEBROWS } ?: "defaultNatural")
        params += "mouth" to (config.mouth.takeIf { it in VALID_MOUTHS } ?: "smile")

        if (config.facialHair != null && config.facialHair in VALID_FACIAL_HAIRS) {
            params += "facialHair" to config.facialHair
            params += "facialHairProbability" to "100"
            params += "facialHairColor" to sanitizeHex(config.facialHairColor, config.hairColor)
        } else {
            params += "facialHairProbability" to "0"
        }

        if (config.accessories != null && config.accessories in VALID_ACCESSORIES) {
            params += "accessories" to config.accessories
            params += "accessoriesProbability" to "100"
            params += "accessoriesColor" to sanitizeHex(config.accessoriesColor, "262e33")
        } else {
            params += "accessoriesProbability" to "0"
        }

        val cloth = config.clothing.takeIf { it in VALID_CLOTHING } ?: "hoodie"
        params += "clothing" to cloth
        params += "clothesColor" to sanitizeHex(config.clothesColor, "0f6b56")
        if (cloth == "graphicShirt") {
            params += "clothingGraphic" to (config.clothingGraphic.takeIf { it in VALID_GRAPHICS } ?: "diamond")
        }

        val query = params.joinToString("&") { (k, v) -> "${encodeParam(k)}=${encodeParam(v)}" }
        return "$BASE_URL/$format?$query"
    }

    /**
     * Builds a zoomed, cache-friendly option preview URL anchored on the user's core features
     * so changing unrelated traits (like clothes or backdrop) doesn't invalidate cached tiles.
     */
    fun skinPreviewUrl(base: AvataaarsConfig, skinHex: String, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = skinHex,
                top = base.top,
                hairColor = base.hairColor,
                hatColor = base.hatColor,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = "smile",
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 110
        )

    fun topPreviewUrl(base: AvataaarsConfig, topId: String?, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = topId,
                hairColor = base.hairColor,
                hatColor = base.hatColor,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = "smile",
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 100
        )

    fun eyesPreviewUrl(base: AvataaarsConfig, eyesId: String, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = base.top,
                hairColor = base.hairColor,
                hatColor = base.hatColor,
                eyes = eyesId,
                eyebrows = "defaultNatural",
                mouth = "default",
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 128,
            translateYOverride = 8
        )

    fun eyebrowsPreviewUrl(base: AvataaarsConfig, browsId: String, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = base.top,
                hairColor = base.hairColor,
                hatColor = base.hatColor,
                eyes = "default",
                eyebrows = browsId,
                mouth = "default",
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 128,
            translateYOverride = 10
        )

    fun mouthPreviewUrl(base: AvataaarsConfig, mouthId: String, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = base.top,
                hairColor = base.hairColor,
                hatColor = base.hatColor,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = mouthId,
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 128,
            translateYOverride = -8
        )

    fun facialHairPreviewUrl(base: AvataaarsConfig, facialHairId: String?, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = "shortFlat",
                hairColor = base.hairColor,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = "smile",
                facialHair = facialHairId,
                facialHairColor = base.facialHairColor,
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 122,
            translateYOverride = -8
        )

    fun accessoriesPreviewUrl(base: AvataaarsConfig, accessoriesId: String?, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = base.top,
                hairColor = base.hairColor,
                hatColor = base.hatColor,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = "smile",
                accessories = accessoriesId,
                accessoriesColor = base.accessoriesColor,
                clothing = "shirtCrewNeck",
                clothesColor = "3c4f5c",
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 126,
            translateYOverride = 6
        )

    fun clothingPreviewUrl(base: AvataaarsConfig, clothingId: String, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = null,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = "smile",
                clothing = clothingId,
                clothesColor = base.clothesColor,
                clothingGraphic = base.clothingGraphic,
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 108,
            translateYOverride = -20
        )

    fun graphicPreviewUrl(base: AvataaarsConfig, graphicId: String, size: Int = 96): String =
        buildUrl(
            config = AvataaarsConfig(
                skinColor = base.skinColor,
                top = null,
                eyes = "default",
                eyebrows = "defaultNatural",
                mouth = "smile",
                clothing = "graphicShirt",
                clothesColor = base.clothesColor,
                clothingGraphic = graphicId,
                backgroundMode = AvatarBackgroundMode.SOLID,
                backgroundColor = PREVIEW_NEUTRAL_BG
            ),
            size = size,
            scaleOverride = 115,
            translateYOverride = -26
        )

    fun parseUrl(url: String?): AvataaarsConfig? {
        if (url.isNullOrBlank()) return null
        val match = AVATAAARS_URL_REGEX.matchEntire(url.trim()) ?: return null
        val rawQuery = match.groupValues.getOrNull(2).orEmpty()

        val map = linkedMapOf<String, String>()
        if (rawQuery.isNotEmpty()) {
            rawQuery.split("&").forEach { pair ->
                if (pair.isBlank()) return@forEach
                val idx = pair.indexOf('=')
                val k = decodeParam(if (idx >= 0) pair.substring(0, idx) else pair)
                val v = decodeParam(if (idx >= 0) pair.substring(idx + 1) else "")
                if (k.isNotBlank()) map[k] = v
            }
        }

        val defaults = AvataaarsConfig()

        val topProb = map["topProbability"]?.toIntOrNull()
        val parsedTop = when {
            topProb == 0 -> null
            map["top"] != null && map["top"] in VALID_TOPS -> map["top"]
            else -> defaults.top
        }

        val facialProb = map["facialHairProbability"]?.toIntOrNull()
        val parsedFacialHair = when {
            facialProb == 0 -> null
            map["facialHair"] != null && map["facialHair"] in VALID_FACIAL_HAIRS -> map["facialHair"]
            else -> null
        }

        val accProb = map["accessoriesProbability"]?.toIntOrNull()
        val parsedAccessories = when {
            accProb == 0 -> null
            map["accessories"] != null && map["accessories"] in VALID_ACCESSORIES -> map["accessories"]
            else -> null
        }

        val bgColors = map["backgroundColor"]
            ?.split(",")
            ?.mapNotNull { part ->
                val clean = part.trim().removePrefix("#").lowercase()
                if (HEX_6_REGEX.matches(clean)) clean else null
            }
            .orEmpty()

        val bgType = map["backgroundType"]
        val bgMode = if (bgType.equals("gradientLinear", ignoreCase = true) || bgColors.size >= 2) {
            AvatarBackgroundMode.GRADIENT
        } else {
            AvatarBackgroundMode.SOLID
        }

        val hairColor = sanitizeHex(map["hairColor"] ?: defaults.hairColor, defaults.hairColor)

        return AvataaarsConfig(
            skinColor = sanitizeHex(map["skinColor"] ?: defaults.skinColor, defaults.skinColor),
            top = parsedTop,
            hairColor = hairColor,
            hatColor = sanitizeHex(map["hatColor"] ?: defaults.hatColor, defaults.hatColor),
            eyes = map["eyes"]?.takeIf { it in VALID_EYES } ?: defaults.eyes,
            eyebrows = map["eyebrows"]?.takeIf { it in VALID_EYEBROWS } ?: defaults.eyebrows,
            mouth = map["mouth"]?.takeIf { it in VALID_MOUTHS } ?: defaults.mouth,
            facialHair = parsedFacialHair,
            facialHairColor = sanitizeHex(map["facialHairColor"] ?: hairColor, hairColor),
            accessories = parsedAccessories,
            accessoriesColor = sanitizeHex(map["accessoriesColor"] ?: defaults.accessoriesColor, defaults.accessoriesColor),
            clothing = map["clothing"]?.takeIf { it in VALID_CLOTHING } ?: defaults.clothing,
            clothesColor = sanitizeHex(map["clothesColor"] ?: defaults.clothesColor, defaults.clothesColor),
            clothingGraphic = map["clothingGraphic"]?.takeIf { it in VALID_GRAPHICS } ?: defaults.clothingGraphic,
            backgroundMode = bgMode,
            backgroundColor = bgColors.getOrNull(0) ?: defaults.backgroundColor,
            backgroundColor2 = bgColors.getOrNull(1) ?: defaults.backgroundColor2,
            flip = map["flip"].equals("true", ignoreCase = true)
        )
    }

    private fun sanitizeHex(color: String, fallback: String): String {
        val clean = color.trim().removePrefix("#").lowercase()
        return if (HEX_6_REGEX.matches(clean)) clean else fallback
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
