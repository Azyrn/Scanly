package com.skeler.scanely.core.ai

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Persist a random job ID before upload. Only a fingerprint and the ID survive a lost response. */
@Singleton
class PendingJobKeys internal constructor(private val directory: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, "pending-jobs"))

    internal class Job(val key: String, val marker: File)

    internal suspend fun begin(source: File, parameters: String): Job = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(parameters.toByteArray())
        digest.update(0.toByte())
        source.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val marker = File(directory, digest.digest().joinToString("") { "%02x".format(it) })
        synchronized(this@PendingJobKeys) {
            if (marker.exists()) return@synchronized Job(marker.readText(), marker)
            directory.mkdirs()
            val key = UUID.randomUUID().toString()
            val temp = File(directory, key)
            try {
                temp.writeText(key)
                if (!temp.renameTo(marker)) throw IOException("Could not save request ID")
            } finally {
                temp.delete()
            }
            Job(key, marker)
        }
    }

    /** Leave the marker after an ambiguous failure so a restarted app can collect the paid result. */
    internal suspend fun complete(job: Job) = withContext(Dispatchers.IO) {
        synchronized(this@PendingJobKeys) {
            try {
                if (job.marker.exists() && job.marker.readText() == job.key) job.marker.delete()
            } catch (_: IOException) {
                // Keeping the replay key is safe. Never discard a delivered result over cleanup.
            }
        }
    }
}
