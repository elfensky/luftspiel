package io.github.jqssun.airplay

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Asks GitHub for the number of the newest release. The app never downloads or installs it.
 * docs/privacy.md describes this request: change it together with this file.
 */
object Updates {
    internal var api = "https://api.github.com/repos/elfensky/luftspiel/releases/latest"
    // the answer is about 4000 bytes, most of it release notes
    private const val MAX_BYTES = 256 * 1024
    val VERSION = Regex("[0-9]{1,6}(\\.[0-9]{1,6}){0,3}")

    /** Null without a valid answer. Takes only the number: an address in the answer is never used. */
    fun newest(): String? = runCatching {
        val http = URL(api).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 10_000
            http.readTimeout = 10_000
            http.instanceFollowRedirects = false
            // without this, Android sends its version and the model of the device
            http.setRequestProperty("User-Agent", "Luftspiel")
            if (http.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = ByteArray(MAX_BYTES + 1)
            var size = 0
            http.inputStream.use { input ->
                while (size < bytes.size) {
                    val read = input.read(bytes, size, bytes.size - size)
                    if (read < 0) break
                    size += read
                }
            }
            if (size > MAX_BYTES) return null
            (JSONObject(String(bytes, 0, size)).opt("tag_name") as? String)?.removePrefix("v")?.takeIf(VERSION::matches)
        } finally {
            http.disconnect()
        }
    }.getOrNull()

    fun isNewer(version: String, installed: String = BuildConfig.VERSION_NAME): Boolean {
        val (a, b) = listOf(version, installed).map { v -> v.split('.').map { it.toIntOrNull() ?: 0 } }
        for (i in 0 until maxOf(a.size, b.size)) {
            val order = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (order != 0) return order > 0
        }
        return false
    }
}

/**
 * Not where a store does the updates. F-Droid publishes the same APK as GitHub, so only the installer tells the two apart.
 * R8 removes the request and the texts from the Google Play build.
 */
@Suppress("DEPRECATION")
fun Context.hasUpdateCheck(): Boolean =
    !BuildConfig.PLAY && packageManager.getInstallerPackageName(packageName)?.startsWith("org.fdroid.") != true
