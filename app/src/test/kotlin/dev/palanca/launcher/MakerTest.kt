package dev.palanca.launcher

import dev.palanca.launcher.system.Maker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MakerTest {
    @Test fun recognisesEachMaker() {
        assertEquals(Maker.RETROID, Maker.of("Moorechip", "Retroid", "Retroid Pocket 6"))
        assertEquals(Maker.AYN, Maker.of("AYN", "qti", "Odin3"))
        assertEquals(Maker.AYN, Maker.of("unknown", null, "Odin 3"))
        assertEquals(Maker.OTHER, Maker.of("Google", "google", "Pixel 9"))
    }

    @Test fun retroidKeepsItsFanModes() =
        assertEquals(listOf(4, 5, 6), Maker.RETROID.fanModes(true).map { it.first })

    @Test fun aynAddsQuietAndOnlyOffersCustomWithSpeedKey() {
        assertEquals(listOf(1, 4, 5), Maker.AYN.fanModes(false).map { it.first })
        assertEquals(listOf(1, 4, 5, 6), Maker.AYN.fanModes(true).map { it.first })
    }

    @Test fun fanOffIsNeverOffered() =
        Maker.entries.forEach { m -> assertFalse(m.fanModes(true).any { it.first == 0 }) }
}
