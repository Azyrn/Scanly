package com.skeler.scanely.core.ai

import com.skeler.scanely.core.ai.custom.OwnSttDto
import java.security.MessageDigest

/**
 * The idempotency key one transcription is sent with, given where it runs.
 *
 * The recording's own key ([recordingKey]: a job ID retained for the same bytes and options) lets a retry replay a transcript
 * already paid for. Without the route in it, the same recording sent again after the user changed
 * Audio to Text's row (Scanly credits ↔ their key, or another key or model) replayed the earlier
 * answer instead of running where they now chose. On Scanly credits the key is unchanged; on an own
 * key it is a digest that also covers the provider, address, model and key (never the key itself:
 * only its digest enters the header, folded into one more digest).
 */
internal fun transcribeKey(recordingKey: String, ownKey: OwnSttDto?): String {
    if (ownKey == null) return recordingKey
    val route = listOf(recordingKey, ownKey.api, ownKey.url, ownKey.model, sha256(ownKey.key)).joinToString("\n")
    return "own-" + sha256(route)
}

private fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
