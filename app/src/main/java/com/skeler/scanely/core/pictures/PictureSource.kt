package com.skeler.scanely.core.pictures

import java.net.URLDecoder

/** Where a picture's address leads. */
enum class PictureSource { IN_THE_FILE, WEB, FOLDER }

private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val GITHUB_PAGE = Regex("^(https://github\\.com/[^/]+/[^/]+)/blob/")

/** Null for what a document has no business to open: other apps' content, files by their whole path. */
fun pictureSource(address: String): PictureSource? = when {
    address.startsWith("data:image/", ignoreCase = true) -> PictureSource.IN_THE_FILE
    address.startsWith("https://", ignoreCase = true) || address.startsWith("http://", ignoreCase = true) ||
        address.startsWith("//") -> PictureSource.WEB
    SCHEME.containsMatchIn(address) -> null
    folderPath(address).any { it != ".." } -> PictureSource.FOLDER
    else -> null
}

/** The app connects over HTTPS only. GitHub shows a file's page at `/blob/` and the file itself at `/raw/`. */
internal fun webAddress(address: String): String {
    val secure = "https://" + address.substringAfter("//")
    return GITHUB_PAGE.replace(secure, "$1/raw/")
}

/** The steps to a picture from the document's folder. */
internal fun folderPath(address: String): List<String> = address.substringBefore('#').substringBefore('?')
    .replace('\\', '/')
    .split('/')
    .map(::decoded)
    .filter { it.isNotBlank() && it != "." }

/** "my%20picture.png". A plus is only a space in forms. */
private fun decoded(step: String): String = try {
    URLDecoder.decode(step.replace("+", "%2B"), "UTF-8")
} catch (ignored: IllegalArgumentException) {
    // "100%.png" is a name too.
    step
}

/**
 * The document id of [path] seen from the file [document], both in the phone's own storage, where an id is the
 * storage's name and the path in it: `primary:Notes/trip.md`. Null when the path leads out of the storage.
 */
internal fun besideInStorage(document: String, path: List<String>): String? {
    val storage = document.substringBefore(':', "")
    if (storage.isEmpty()) return null
    val steps = ArrayDeque(document.substringAfter(':').split('/').filter { it.isNotEmpty() }.dropLast(1))
    path.forEach { step ->
        if (step != "..") {
            steps.addLast(step)
        } else {
            steps.removeLastOrNull() ?: return null
        }
    }
    return "$storage:${steps.joinToString("/")}"
}

/** Whether the folder with the id [tree] holds [id]. */
internal fun holdsInStorage(tree: String, id: String): Boolean =
    if (tree.endsWith(":")) id.startsWith(tree) else id.startsWith("$tree/")
