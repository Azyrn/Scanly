/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.signature

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "PictureStore"

data class StoredPicture(
    val id: String,
    val label: String,
    val createdAt: Long,
    /** Page-point aspect ratio, so a placement box can be sized before the bitmap is decoded. */
    val aspectRatio: Float
)

/**
 * A reusable library of extracted signatures.
 *
 * Capturing one is the expensive part of signing — camera, crop, review — so keeping the result
 * makes every later signature pick-and-place. A first-class feature, not a cache.
 */
@Singleton
class SignatureStore @Inject constructor(@ApplicationContext context: Context) :
    PictureStore(context, folder = "signatures", usualLabel = "Signature")

/** The stamps the user brought along, ready to be used again. */
@Singleton
class StampStore @Inject constructor(@ApplicationContext context: Context) :
    PictureStore(context, folder = "stamps", usualLabel = "Stamp")

/**
 * Transparent pictures to place on a page, kept in [folder].
 *
 * Internal storage: a signature or a company's stamp is as sensitive as the physical one and must not be visible
 * to other apps or land in a media scan.
 */
abstract class PictureStore(private val context: Context, private val folder: String, private val usualLabel: String) {

    private val directory: File by lazy {
        File(context.filesDir, folder).apply { mkdirs() }
    }

    private val indexFile: File get() = File(directory, "index.json")

    private val _pictures = MutableStateFlow<List<StoredPicture>>(emptyList())
    val pictures: StateFlow<List<StoredPicture>> = _pictures.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        _pictures.value = readIndex()
    }

    suspend fun save(bitmap: Bitmap, label: String): StoredPicture? = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val target = File(directory, "$id.png")

        val written = runCatching {
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.isSuccess

        if (!written) {
            Log.w(TAG, "Could not write picture $id")
            return@withContext null
        }

        val entry = StoredPicture(
            id = id,
            label = label.ifBlank { usualLabel },
            createdAt = System.currentTimeMillis(),
            aspectRatio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        )
        writeIndex(readIndex() + entry)
        _pictures.value = readIndex()
        entry
    }

    suspend fun bitmapFor(id: String): Bitmap? = withContext(Dispatchers.IO) {
        val file = File(directory, "$id.png")
        if (!file.exists()) return@withContext null
        runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        File(directory, "$id.png").delete()
        writeIndex(readIndex().filterNot { it.id == id })
        _pictures.value = readIndex()
    }

    private fun readIndex(): List<StoredPicture> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(indexFile.readText())
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                StoredPicture(
                    id = item.getString("id"),
                    label = item.optString("label", usualLabel),
                    createdAt = item.optLong("createdAt"),
                    aspectRatio = item.optDouble("aspectRatio", DEFAULT_ASPECT_RATIO).toFloat()
                )
            }
        }.getOrElse {
            Log.w(TAG, "Picture index unreadable; starting empty", it)
            emptyList()
        }.filter { File(directory, "${it.id}.png").exists() }
    }

    private fun writeIndex(entries: List<StoredPicture>) {
        runCatching {
            val array = JSONArray()
            entries.sortedByDescending { it.createdAt }.forEach { entry ->
                array.put(
                    JSONObject()
                        .put("id", entry.id)
                        .put("label", entry.label)
                        .put("createdAt", entry.createdAt)
                        .put("aspectRatio", entry.aspectRatio.toDouble())
                )
            }
            indexFile.writeText(array.toString())
        }.onFailure { Log.w(TAG, "Could not write picture index", it) }
    }
}

/** Width over height assumed for a signature stored before its aspect ratio was recorded. */
private const val DEFAULT_ASPECT_RATIO = 3.0
