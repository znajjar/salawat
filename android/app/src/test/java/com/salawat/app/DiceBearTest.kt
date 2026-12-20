package com.salawat.app

import com.salawat.app.data.AvataaarsConfig
import com.salawat.app.data.AvatarBackgroundMode
import com.salawat.app.data.DiceBear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiceBearTest {

    @Test
    fun buildAndParseUrl_roundTripsHairConfig() {
        val original = AvataaarsConfig(
            skinColor = "d08b5b",
            top = "shortWaved",
            hairColor = "4a312c",
            eyes = "happy",
            eyebrows = "raisedExcitedNatural",
            mouth = "twinkle",
            facialHair = "beardMedium",
            facialHairColor = "4a312c",
            accessories = "round",
            accessoriesColor = "262e33",
            clothing = "hoodie",
            clothesColor = "0f6b56",
            backgroundMode = AvatarBackgroundMode.GRADIENT,
            backgroundColor = "a7f2d9",
            backgroundColor2 = "ffe5b4",
            flip = true
        )

        val url = DiceBear.buildUrl(original, size = 256)
        assertTrue(url.startsWith("https://api.dicebear.com/9.x/avataaars/png?"))
        assertTrue(url.contains("top=shortWaved"))
        assertTrue(url.contains("topProbability=100"))
        assertTrue(url.contains("hairColor=4a312c"))
        assertFalse(url.contains("hatColor="))
        assertTrue(url.contains("facialHair=beardMedium"))
        assertTrue(url.contains("facialHairProbability=100"))
        assertTrue(url.contains("accessories=round"))
        assertTrue(url.contains("accessoriesProbability=100"))
        assertTrue(url.contains("backgroundType=gradientLinear"))
        assertTrue(url.contains("flip=true"))

        val parsed = DiceBear.parseUrl(url)
        assertNotNull(parsed)
        assertEquals(original, parsed)
    }

    @Test
    fun buildAndParseUrl_headwearUsesHatColorAndBaldSetsTopProbabilityZero() {
        val hijabConfig = AvataaarsConfig(
            top = "hijab",
            hatColor = "0f6b56",
            facialHair = null,
            accessories = null
        )
        val hijabUrl = DiceBear.buildUrl(hijabConfig)
        assertTrue(hijabUrl.contains("top=hijab"))
        assertTrue(hijabUrl.contains("hatColor=0f6b56"))
        assertFalse(hijabUrl.contains("hairColor="))
        assertTrue(hijabUrl.contains("facialHairProbability=0"))
        assertTrue(hijabUrl.contains("accessoriesProbability=0"))
        assertEquals("hijab", DiceBear.parseUrl(hijabUrl)?.top)
        assertEquals("0f6b56", DiceBear.parseUrl(hijabUrl)?.hatColor)

        val baldConfig = AvataaarsConfig(top = null)
        val baldUrl = DiceBear.buildUrl(baldConfig)
        assertTrue(baldUrl.contains("topProbability=0"))
        assertNull(DiceBear.parseUrl(baldUrl)?.top)
    }

    @Test
    fun parseUrl_nonAvataaarsUrl_returnsNull() {
        assertNull(DiceBear.parseUrl("https://api.dicebear.com/9.x/adventurer/png?seed=Ahmad"))
        assertNull(DiceBear.parseUrl("https://lh3.googleusercontent.com/a/some-photo"))
        assertNull(DiceBear.parseUrl(null))
        assertNull(DiceBear.parseUrl(""))
    }

    @Test
    fun defaultConfigForName_isDeterministic() {
        val a = DiceBear.defaultConfigForName("Ahmad")
        val b = DiceBear.defaultConfigForName("  ahmad ")
        assertEquals(a, b)
    }

    @Test
    fun optionPreviewUrls_applyFocusedZoomFraming() {
        val base = DiceBear.defaultConfigForName("Zaid")
        val eyesUrl = DiceBear.eyesPreviewUrl(base, "wink")
        assertTrue(eyesUrl.contains("eyes=wink"))
        assertTrue(eyesUrl.contains("scale=128"))

        val outfitUrl = DiceBear.clothingPreviewUrl(base, "blazerAndShirt")
        assertTrue(outfitUrl.contains("clothing=blazerAndShirt"))
        assertTrue(outfitUrl.contains("translateY=-20"))
    }
}
