package com.salawat.app

import com.salawat.app.data.DiceBear
import com.salawat.app.data.DiceBearBackgroundMode
import com.salawat.app.data.DiceBearConfig
import com.salawat.app.data.DiceBearSchemaParser
import com.salawat.app.data.DiceBearTraitOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiceBearTest {

    @Test
    fun buildUrl_defaultConfig_producesCleanCompactUrl() {
        val url = DiceBear.buildUrl(DiceBearConfig(style = "adventurer", seed = "Ahmad"))
        assertEquals("https://api.dicebear.com/9.x/adventurer/png?seed=Ahmad&size=256", url)
    }

    @Test
    fun buildAndParseUrl_roundTripsFullConfiguration() {
        val original = DiceBearConfig(
            style = "avataaars",
            seed = "Fajr Champion",
            flip = true,
            scale = 120,
            rotate = 15,
            backgroundMode = DiceBearBackgroundMode.GRADIENT,
            backgroundColor = "a7f2d9",
            backgroundColor2 = "ffe5b4",
            styleOptions = mapOf(
                "accessories" to "kurt",
                "accessoriesProbability" to "100",
                "hairColor" to "2c1b18"
            )
        )

        val url = DiceBear.buildUrl(original, size = 256)
        assertTrue(url.contains("seed=Fajr%20Champion"))
        assertTrue(url.contains("flip=true"))
        assertTrue(url.contains("scale=120"))
        assertTrue(url.contains("rotate=15"))
        assertTrue(url.contains("backgroundType=gradientLinear"))
        assertTrue(url.contains("backgroundColor=a7f2d9%2Cffe5b4"))
        assertTrue(url.contains("accessories=kurt"))
        assertTrue(url.contains("accessoriesProbability=100"))

        val parsed = DiceBear.parseUrl(url)
        assertNotNull(parsed)
        assertEquals(original, parsed)
    }

    @Test
    fun parseUrl_nonDiceBearUrl_returnsNull() {
        assertNull(DiceBear.parseUrl("https://lh3.googleusercontent.com/a/some-photo"))
        assertNull(DiceBear.parseUrl(null))
        assertNull(DiceBear.parseUrl(""))
    }

    @Test
    fun schemaParser_extractsVariantsColorsAndProbabilities() {
        val sampleSchema = """
            {
              "properties": {
                "seed": { "type": "string" },
                "flip": { "type": "boolean" },
                "backgroundColor": { "type": "array", "items": { "type": "string" } },
                "glasses": {
                  "type": "array",
                  "items": { "type": "string", "enum": ["variant01", "variant02"] }
                },
                "glassesProbability": {
                  "type": "integer",
                  "minimum": 0,
                  "maximum": 100
                },
                "skinColor": {
                  "type": "array",
                  "items": { "type": "string", "pattern": "^(transparent|[a-fA-F0-9]{6})$" },
                  "default": ["f2d3b1", "ecad80", "9e5622"]
                },
                "eyes": {
                  "type": "array",
                  "items": { "type": "string", "enum": ["variant01", "variant02", "variant03"] }
                }
              }
            }
        """.trimIndent()

        val traits = DiceBearSchemaParser.parse(sampleSchema)
        assertEquals(3, traits.size)

        // Priority order: skinColor, eyes, glasses
        val skin = traits[0] as DiceBearTraitOption.Color
        assertEquals("skinColor", skin.key)
        assertEquals("Skin Color", skin.label)
        assertEquals(listOf("f2d3b1", "ecad80", "9e5622"), skin.swatches)

        val eyes = traits[1] as DiceBearTraitOption.Variant
        assertEquals("eyes", eyes.key)
        assertNull(eyes.probabilityKey)
        assertEquals(3, eyes.values.size)

        val glasses = traits[2] as DiceBearTraitOption.Variant
        assertEquals("glasses", glasses.key)
        assertEquals("glassesProbability", glasses.probabilityKey)
        assertEquals(listOf("variant01", "variant02"), glasses.values)
        assertFalse(traits.any { it.key == "seed" || it.key == "glassesProbability" })
    }

    @Test
    fun formatLabel_formatsCamelCaseAndNumbers() {
        assertEquals("Hair Color", DiceBear.formatLabel("hairColor"))
        assertEquals("Variant 1", DiceBear.formatLabel("variant01"))
        assertEquals("Short 12", DiceBear.formatLabel("short12"))
        assertEquals("Pixel Art", DiceBear.formatLabel("pixel-art"))
    }
}
