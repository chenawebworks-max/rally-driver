package net.akadventure.bendcast.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
)

object UpdateLogic {
    const val MANIFEST_URL = "https://akadventure.net/apps/bendcast/latest.json"
    const val PACKAGE_NAME = "net.akadventure.bendcast"

    fun parse(json: String): UpdateManifest {
        val obj = Json.parseToJsonElement(json).jsonObject
        val versionCode = obj.getValue("versionCode").jsonPrimitive.int
        val versionName = obj.getValue("versionName").jsonPrimitive.content.trim()
        val apkUrl = obj.getValue("apkUrl").jsonPrimitive.content.trim()
        val sha256 = obj.getValue("sha256").jsonPrimitive.content.trim().lowercase()
        val notes = obj["notes"]?.jsonPrimitive?.content?.trim().orEmpty()
        require(versionCode > 0) { "versionCode must be positive" }
        require(versionName.isNotEmpty()) { "versionName is required" }
        require(isHttps(apkUrl)) { "apkUrl must be HTTPS" }
        require(sha256.matches(Regex("[0-9a-f]{64}"))) { "sha256 must be 64 hex characters" }
        return UpdateManifest(versionCode, versionName, apkUrl, sha256, notes)
    }

    fun isNewer(manifest: UpdateManifest, localVersionCode: Int): Boolean {
        return manifest.versionCode > localVersionCode
    }

    fun shouldOfferAutomatically(manifest: UpdateManifest, localVersionCode: Int, driveInProgress: Boolean): Boolean {
        return isNewer(manifest, localVersionCode) && !driveInProgress
    }

    fun isHttps(url: String): Boolean = url.startsWith("https://")

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256Matches(bytes: ByteArray, expected: String): Boolean {
        return sha256Hex(bytes).equals(expected.trim(), ignoreCase = true)
    }

    fun isSameApp(packageName: String?): Boolean = packageName == PACKAGE_NAME
}
