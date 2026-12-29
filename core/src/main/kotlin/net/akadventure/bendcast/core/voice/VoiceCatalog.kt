package net.akadventure.bendcast.core.voice

data class VoiceInfo(
    val name: String,
    val language: String,
    val country: String,
    val notInstalled: Boolean,
    val networkRequired: Boolean,
)

data class VoiceChoice(
    val id: String,
    val label: String,
    val voiceName: String,
    val pitch: Float,
    val needsDownload: Boolean,
)

object VoiceCatalog {
    const val GOOGLE_ENGINE = "com.google.android.tts"
    const val PRESET_LOWER = 0.82f
    const val PRESET_BRIGHTER = 1.18f

    fun isAmericanEnglish(language: String, country: String): Boolean {
        val lang = language.trim().lowercase()
        val region = country.trim().uppercase()
        return (lang == "en" || lang == "eng") && (region == "US" || region == "USA")
    }

    fun isEnglish(language: String): Boolean {
        val lang = language.trim().lowercase()
        return lang == "en" || lang == "eng"
    }

    fun migrateVoice(engineKeyPresent: Boolean, storedEngine: String?, storedVoice: String?): Pair<String?, String?> {
        // 1.0.0 stored only a voice name on the system engine. Upgrades start on Google US.
        if (!engineKeyPresent) return null to null
        return storedEngine to storedVoice
    }

    fun preferredEngine(storedEngine: String?, googleInstalled: Boolean): String? {
        if (!storedEngine.isNullOrBlank()) return storedEngine
        return if (googleInstalled) GOOGLE_ENGINE else null
    }

    fun sortVoices(voices: List<VoiceInfo>): List<VoiceInfo> {
        return voices.sortedWith(
            compareBy<VoiceInfo> { rank(it) }
                .thenBy { it.notInstalled }
                .thenBy { it.networkRequired }
                .thenBy { it.name },
        )
    }

    fun label(voice: VoiceInfo, indexAmongLocale: Int, localeCount: Int): String {
        val base = when {
            isAmericanEnglish(voice.language, voice.country) -> "American English"
            isEnglish(voice.language) -> englishLabel(voice.country)
            else -> otherLabel(voice.language, voice.country)
        }
        val gendered = genderHint(voice.name)
        val numbered = if (localeCount > 1) "$base ${indexAmongLocale + 1}" else base
        val titled = if (gendered != null) "$numbered, $gendered" else numbered
        val availability = when {
            voice.notInstalled -> "needs download"
            voice.networkRequired -> "online"
            else -> "on this phone"
        }
        return "$titled · $availability"
    }

    fun installedChoices(voices: List<VoiceInfo>): List<VoiceChoice> {
        val sorted = sortVoices(voices)
        val installedAmerican = sorted.filter { isAmericanEnglish(it.language, it.country) && !it.notInstalled }
        val localeCounts = sorted.groupingBy { localeKey(it) }.eachCount()
        val localeIndex = mutableMapOf<String, Int>()
        val choices = mutableListOf<VoiceChoice>()
        for (voice in sorted) {
            if (voice.notInstalled) continue
            val key = localeKey(voice)
            val index = localeIndex.getOrDefault(key, 0)
            localeIndex[key] = index + 1
            choices += VoiceChoice(
                id = voice.name,
                label = label(voice, index, localeCounts.getValue(key)),
                voiceName = voice.name,
                pitch = 1.0f,
                needsDownload = false,
            )
        }
        if (installedAmerican.size < 2) {
            val base = installedAmerican.firstOrNull() ?: sorted.firstOrNull { isEnglish(it.language) && !it.notInstalled }
            if (base != null) {
                choices += VoiceChoice("preset:lower", "American English, lower · on this phone", base.name, PRESET_LOWER, false)
                choices += VoiceChoice("preset:brighter", "American English, brighter · on this phone", base.name, PRESET_BRIGHTER, false)
            }
        }
        return choices.distinctBy { it.id }
    }

    fun downloadableAmerican(voices: List<VoiceInfo>): List<VoiceChoice> {
        val pending = sortVoices(voices).filter { isAmericanEnglish(it.language, it.country) && it.notInstalled }
        return pending.mapIndexed { index, voice ->
            VoiceChoice(
                id = "download:${voice.name}",
                label = label(voice, index, pending.size),
                voiceName = voice.name,
                pitch = 1.0f,
                needsDownload = true,
            )
        }
    }

    fun defaultAmericanVoice(voices: List<VoiceInfo>): VoiceInfo? {
        return sortVoices(voices).firstOrNull { isAmericanEnglish(it.language, it.country) && !it.notInstalled }
            ?: sortVoices(voices).firstOrNull { isEnglish(it.language) && !it.notInstalled }
    }

    fun matchesChoice(choice: VoiceChoice, voiceName: String?, pitch: Float): Boolean {
        if (voiceName != choice.voiceName) return false
        return kotlin.math.abs(pitch - choice.pitch) < 0.03f
    }

    private fun rank(voice: VoiceInfo): Int = when {
        isAmericanEnglish(voice.language, voice.country) -> 0
        isEnglish(voice.language) -> 1
        else -> 2
    }

    private fun localeKey(voice: VoiceInfo): String = "${voice.language.lowercase()}-${voice.country.uppercase()}"

    private fun englishLabel(country: String): String = when (country.trim().uppercase()) {
        "GB", "UK" -> "British English"
        "AU" -> "Australian English"
        "IN" -> "Indian English"
        "CA" -> "Canadian English"
        else -> "English"
    }

    private fun otherLabel(language: String, country: String): String {
        val lang = language.trim().ifBlank { "Voice" }
        val region = country.trim()
        return if (region.isBlank()) lang.uppercase() else "${lang.uppercase()} $region"
    }

    private fun genderHint(name: String): String? {
        val lower = name.lowercase()
        return when {
            "female" in lower -> "female"
            "male" in lower -> "male"
            else -> null
        }
    }
}
