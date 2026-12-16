package com.skeler.scanely.core.update

import android.util.Log
import com.skeler.scanely.BuildConfig
import com.skeler.scanely.core.network.TolerantJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

private const val TAG = "ReleaseNotes"

/** Release notes come from this public repo's GitHub Releases, tagged `v<versionName>`. */
const val RELEASES_REPO = "Azyrn/Scanly"

private const val MAX_RELEASES = 5
private const val MAX_BODY_CHARS = 4_000

/** One GitHub release newer than the installed app. */
data class ReleaseNote(val version: String, val body: String)

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false
)

/**
 * The published releases newer than [installedVersion], newest first. Drafts, pre-releases and
 * tags that are not a version are skipped; each body is capped since it is shown as-is.
 */
fun parseReleaseNotes(json: String, installedVersion: String): List<ReleaseNote> {
    val installed = parseVersion(installedVersion) ?: return emptyList()
    return TolerantJson.decodeFromString<List<GitHubRelease>>(json)
        .asSequence()
        .filter { !it.draft && !it.prerelease }
        .mapNotNull { release ->
            val version = release.tagName.removePrefix("v")
            parseVersion(version)?.takeIf { compareVersions(it, installed) > 0 }?.let { parsed ->
                parsed to ReleaseNote(version, release.body.orEmpty().trim().take(MAX_BODY_CHARS))
            }
        }
        .sortedWith { a, b -> compareVersions(b.first, a.first) }
        .map { it.second }
        .take(MAX_RELEASES)
        .toList()
}

/** "3.6.4" → [3, 6, 4]; a suffix after the numbers ("3.6.4-debug") is ignored. */
internal fun parseVersion(version: String): List<Int>? {
    val numbers = Regex("""^\d+(\.\d+)*""").find(version)?.value ?: return null
    return numbers.split('.').map { it.toIntOrNull() ?: return null }
}

internal fun compareVersions(a: List<Int>, b: List<Int>): Int {
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff
    }
    return 0
}

/** Empty when GitHub cannot be reached or has nothing newer: the update is offered without notes. */
suspend fun fetchReleaseNotes(
    client: OkHttpClient,
    installedVersion: String,
    repo: String = RELEASES_REPO
): List<ReleaseNote> = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url("https://api.github.com/repos/$repo/releases?per_page=20")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .header("User-Agent", "Scanly/${BuildConfig.VERSION_NAME}")
        .build()
    try {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "GitHub releases answered ${response.code}")
                emptyList()
            } else {
                parseReleaseNotes(response.body.string(), installedVersion)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        // Offline, rate-limited (60 unauthenticated calls an hour per IP) or a malformed answer.
        Log.w(TAG, "Release notes unavailable", e)
        emptyList()
    }
}
