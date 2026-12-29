package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.voice.VoiceCatalog
import net.akadventure.bendcast.core.voice.VoiceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceCatalogTest {
    private val samsung = VoiceInfo("smt-en-us-fem", "en", "US", notInstalled = false, networkRequired = false)
    private val british = VoiceInfo("en-gb-x-gbb-local", "en", "GB", notInstalled = false, networkRequired = false)
    private val googleUs = VoiceInfo("en-us-x-sfg-local", "en", "US", notInstalled = false, networkRequired = false)
    private val googleUsDownload = VoiceInfo("en-us-x-tpf-network", "en", "US", notInstalled = true, networkRequired = true)
    private val spanish = VoiceInfo("es-es-x-local", "es", "ES", notInstalled = false, networkRequired = false)

    @Test
    fun americanVoicesSortAheadOfOtherLocales() {
        val sorted = VoiceCatalog.sortVoices(listOf(spanish, british, googleUsDownload, googleUs))
        assertEquals(googleUs, sorted[0])
        assertEquals(googleUsDownload, sorted[1])
        assertEquals(british, sorted[2])
        assertEquals(spanish, sorted[3])
        assertTrue(VoiceCatalog.isAmericanEnglish("eng", "USA"))
        assertFalse(VoiceCatalog.isAmericanEnglish("en", "GB"))
    }

    @Test
    fun labelsAreReadableAndNotRawEngineIds() {
        val label = VoiceCatalog.label(googleUs, 0, 1)
        assertTrue(label.startsWith("American English"))
        assertFalse(label.contains("en-us-x-sfg-local"))
        val download = VoiceCatalog.downloadableAmerican(listOf(googleUs, googleUsDownload, british))
        assertEquals(1, download.size)
        assertTrue(download.single().needsDownload)
        assertTrue(download.single().label.contains("needs download"))
    }

    @Test
    fun fewInstalledUsVoicesStillOfferDistinctAmericanChoices() {
        val choices = VoiceCatalog.installedChoices(listOf(samsung, british))
        assertTrue(choices.size >= 3, "choices=$choices")
        assertTrue(choices.any { it.label.startsWith("American English") && it.pitch == 1.0f })
        assertTrue(choices.any { it.id == "preset:lower" })
        assertTrue(choices.any { it.id == "preset:brighter" })
        assertEquals(samsung.name, VoiceCatalog.defaultAmericanVoice(listOf(british, samsung))?.name)
    }

    @Test
    fun upgradeFrom10ClearsVoiceTiedToAnotherEngine() {
        val (engine, voice) = VoiceCatalog.migrateVoice(
            engineKeyPresent = false,
            storedEngine = null,
            storedVoice = "smt-en-us-fem",
        )
        assertNull(engine)
        assertNull(voice)
        assertEquals(VoiceCatalog.GOOGLE_ENGINE, VoiceCatalog.preferredEngine(null, googleInstalled = true))
        assertNull(VoiceCatalog.preferredEngine(null, googleInstalled = false))
        val kept = VoiceCatalog.migrateVoice(true, "com.samsung.SMT", "smt-en-us-fem")
        assertEquals("com.samsung.SMT", kept.first)
        assertEquals("smt-en-us-fem", kept.second)
    }
}
