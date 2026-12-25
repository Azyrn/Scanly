package com.skeler.scanely

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.skeler.scanely.core.incoming.IncomingFiles
import com.skeler.scanely.core.incoming.IncomingRequest
import com.skeler.scanely.core.incoming.toIncomingRequest
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

private const val TAG = "IncomingFileActivity"

/**
 * What "Open with" and "Share" start: it hands the files to the one running [MainActivity] and is gone
 * before anything is drawn.
 *
 * The filters are not on [MainActivity] because the calling app would then start a second copy of it
 * inside its own task, sharing one editor session and one set of ViewModels with the first.
 */
class IncomingFileActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingRequest()?.let { request ->
            incomingFiles().arrived(request)
            showApp(request.uris)
        }
        finish()
    }

    /** Extras come from any app and may not even unparcel; that is a file Scanly can't open, not a crash. */
    private fun incomingRequest(): IncomingRequest? {
        val fromOutside = referrer?.host != packageName
        return try {
            intent.toIncomingRequest(fromOutside)
        } catch (@Suppress("TooGenericExceptionCaught") e: RuntimeException) {
            Log.w(TAG, "Unreadable intent: ${e.javaClass.simpleName}")
            IncomingRequest(emptyList(), mimeType = null, opens = false, fromOutside = fromOutside)
        }
    }

    /** Read access lasts as long as the activity it was given to, so it is passed on to [MainActivity]. */
    private fun showApp(uris: List<Uri>) {
        // Exactly the launcher's intent, or tapping the app icon later would open a second Scanly on top.
        val app = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClass(this, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        if (uris.isEmpty()) {
            startActivity(app)
            return
        }
        val withAccess = Intent(app).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply {
            clipData = ClipData.newRawUri(null, uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
        }
        try {
            startActivity(withAccess)
        } catch (e: SecurityException) {
            // The sender gave no access it could pass on. The files may still be public, so go on and see.
            Log.w(TAG, "Read access could not be passed on: ${e.javaClass.simpleName}")
            startActivity(app)
        }
    }

    private fun incomingFiles(): IncomingFiles =
        EntryPointAccessors.fromApplication(applicationContext, IncomingFilesEntryPoint::class.java).incomingFiles()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface IncomingFilesEntryPoint {
    fun incomingFiles(): IncomingFiles
}
