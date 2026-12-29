/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.markdown

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R

/** Above the text, for as long as some of its pictures wait for a tap. */
@Composable
internal fun PictureOffers(pictures: ReaderPictures, onShowWeb: () -> Unit, onChooseFolder: () -> Unit) {
    val webFailed = pictures.web == PictureOffer.SOME_MISSING
    PictureOfferCard(
        offer = pictures.web,
        message = if (webFailed) {
            R.string.pdf_tool_markdown_pictures_web_missing
        } else {
            R.string.pdf_tool_markdown_pictures_web
        },
        action = if (webFailed) R.string.pdf_tool_try_again else R.string.pdf_tool_markdown_pictures_show,
        onClick = onShowWeb
    )
    val folderFailed = pictures.folder == PictureOffer.SOME_MISSING
    PictureOfferCard(
        offer = pictures.folder,
        message = if (folderFailed) {
            R.string.pdf_tool_markdown_pictures_folder_missing
        } else {
            R.string.pdf_tool_markdown_pictures_folder
        },
        action = R.string.pdf_tool_markdown_pictures_choose_folder,
        onClick = onChooseFolder
    )
}

@Composable
private fun PictureOfferCard(
    offer: PictureOffer,
    @StringRes message: Int,
    @StringRes action: Int,
    onClick: () -> Unit
) {
    if (offer == PictureOffer.NONE) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
    ) {
        Row(
            modifier = Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)
            )
            if (offer == PictureOffer.LOADING) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(end = 12.dp).size(20.dp))
            } else {
                TextButton(onClick = onClick) { Text(stringResource(action)) }
            }
        }
    }
}
