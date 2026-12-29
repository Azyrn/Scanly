package com.skeler.scanely.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.pictures.decodePicture
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.MdPicture
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.core.text.MdSize
import com.skeler.scanely.core.text.picturesIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pictures of the document being drawn, where it has any that could be fetched. They come in one by one. */
internal val LocalPictures = compositionLocalOf<MdPictures> { emptyMap() }

@Composable
internal fun WithPictures(pictures: MdPictures, content: @Composable () -> Unit) {
    DisposableEffect(Unit) { onDispose { shownPictures.evictAll() } }
    CompositionLocalProvider(LocalPictures provides pictures, content = content)
}

/** Those of [text] that are at hand, in letters of [em] page pixels; null when it has none. */
@Composable
internal fun picturesOf(text: String, em: Float): InlinePictures? {
    val all = LocalPictures.current
    val own = remember(text, all) {
        if (all.isEmpty()) {
            emptyMap()
        } else {
            picturesIn(text).mapNotNull { image -> all[image.url]?.let { image.url to it } }.toMap()
        }
    }
    return if (own.isEmpty()) null else InlinePictures(own, em)
}

/** On a line of its own: as large as the document has it, or as the screen allows. */
@Composable
internal fun BlockPicture(block: MdBlock.Image, picture: MdPicture) {
    val description = block.alt.ifBlank { stringResource(R.string.cmp_embedded_image) }
    PictureImage(
        picture = picture,
        modifier = Modifier
            .width(picture.sizeIn(block).width.dp)
            .semantics {
                contentDescription = description
                role = Role.Image
            }
    )
}

/** Its name in a frame, for a picture that is not at hand. */
@Composable
internal fun MissingPicture(alt: String, style: TextStyle) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Image,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.size(10.dp))
        Text(
            text = alt.ifBlank { stringResource(R.string.cmp_embedded_image) },
            style = style,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Keeps its place from the start, and its pixels only while it is on the screen: a guide with a hundred
 * screenshots would need more memory than the phone gives the app.
 */
@Composable
internal fun PictureImage(picture: MdPicture, modifier: Modifier = Modifier) {
    var isOnScreen by remember(picture) { mutableStateOf(false) }
    val widest = LocalWindowInfo.current.containerSize.width
    val bitmap by produceState(shownPictures[picture.file.path], picture, isOnScreen, widest) {
        value = if (isOnScreen) {
            shownPictures[picture.file.path] ?: withContext(Dispatchers.IO) {
                decodePicture(picture, widest)?.also { shownPictures.put(picture.file.path, it) }
            }
        } else {
            null
        }
    }
    Column(
        modifier
            .aspectRatio(picture.width.toFloat() / picture.height)
            .onVisibilityChanged(minFractionVisible = 0f) { isOnScreen = it }
    ) {
        bitmap?.let {
            Image(
                bitmap = remember(it) { it.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().aspectRatio(picture.width.toFloat() / picture.height)
            )
        }
    }
}

/** The last ones shown, so scrolling back does not read them again. */
private val shownPictures = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

/** The room a column of a table gives the pictures in [texts]. */
internal fun widestPicture(texts: List<String>, pictures: MdPictures): Dp =
    texts.flatMap(::picturesIn).maxOfOrNull { pictures[it.url]?.sizeIn(it)?.width ?: 0f }?.dp ?: 0.dp

/** A picture in a line of text, [size] in ems. */
@Immutable
internal class DrawnPicture(val picture: MdPicture, private val size: MdSize) : InlineDrawing {
    override val width: Float get() = size.width
    override fun half(middle: Float): Float = size.height / 2
}
