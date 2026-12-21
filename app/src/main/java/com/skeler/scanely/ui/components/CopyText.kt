package com.skeler.scanely.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.widget.Toast
import com.skeler.scanely.R

/** Copies [text] and says so. Android refuses more than about 1 MB with an exception, which a long scan reaches. */
fun copyText(context: Context, text: String, label: String = "Extracted Text") {
    val copied = runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    }.onFailure { Log.w("CopyText", "Clipboard refused ${text.length} characters", it) }.isSuccess
    val message = if (copied) R.string.scr_copied_to_clipboard else R.string.act_err_copy
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
