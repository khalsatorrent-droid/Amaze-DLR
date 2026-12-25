package com.khalsatorrent.amazedlr.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A version that is newer than the installed one. */
data class AppUpdate(
    val version: String,
    /** What is new, as plain text. */
    val notes: String,
    val url: String,
    val bytes: Long,
    /** Of the APK, when GitHub tells it. */
    val sha256: String?
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        @Serializable
        private data class Release(val tag_name: String, val body: String? = null, val assets: List<Asset> = emptyList())

        @Serializable
        private data class Asset(val name: String, val browser_download_url: String, val size: Long = -1L, val digest: String? = null)

        /** Reads GitHub's description of a release; null when it is not newer than [installed]. */
        fun parse(text: String, installed: String): AppUpdate? {
            val release = json.decodeFromString<Release>(text)
            val version = release.tag_name.removePrefix("v")
            if (!isNewer(version, installed)) return null
            val apk = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) } ?: return null
            return AppUpdate(
                version = version,
                notes = plain(release.body.orEmpty()),
                url = apk.browser_download_url,
                bytes = apk.size,
                sha256 = apk.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
            )
        }

        fun isNewer(version: String, installed: String): Boolean {
            val a = numbers(version) ?: return false
            val b = numbers(installed) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
                if (difference != 0) return difference > 0
            }
            return false
        }

        private fun numbers(version: String): List<Int>? =
            version.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }

        /** Release notes are Markdown; the technical footer below the line is left out. */
        internal fun plain(markdown: String): String = markdown.replace("\r", "")
            .substringBefore("\n---")
            .replace("**", "")
            .replace("`", "")
            .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
            .replace(Regex("""(?m)^#+\s*"""), "")
            .replace(Regex("""(?m)^[-*]\s+"""), "• ")
            .trim()
    }
}
