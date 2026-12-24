package com.skeler.scanely.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.ai.PayloadFactory
import com.skeler.scanely.ui.viewmodel.decodeScaled
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** A photo saved turned or mirrored, with the EXIF tag that says so, must reach every reader upright. */
class UprightPhotoDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Upright, the picture is 200x400 with a red corner at the top left and a blue one at the top right. */
    private fun photo(orientation: Int): Uri {
        val upright = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888)
        Canvas(upright).apply {
            drawColor(Color.WHITE)
            val paint = android.graphics.Paint()
            paint.color = Color.RED
            drawRect(0f, 0f, 80f, 80f, paint)
            paint.color = Color.BLUE
            drawRect(120f, 0f, 200f, 80f, paint)
        }
        val undo = android.graphics.Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> undo.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> undo.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> undo.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { undo.setRotate(90f); undo.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> undo.setRotate(-90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { undo.setRotate(-90f); undo.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> undo.setRotate(90f)
        }
        val stored = Bitmap.createBitmap(upright, 0, 0, 200, 400, undo, true)
        val file = File(context.cacheDir, "scans/upright-$orientation.jpg").apply { parentFile!!.mkdirs() }
        file.outputStream().use { stored.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun look(bitmap: Bitmap): String {
        fun name(x: Int, y: Int): String {
            val c = bitmap.getPixel(x, y)
            return when {
                Color.red(c) > 180 && Color.blue(c) < 90 -> "red"
                Color.blue(c) > 180 && Color.red(c) < 90 -> "blue"
                else -> "white"
            }
        }
        val w = bitmap.width
        val h = bitmap.height
        return "${w}x$h ${name(30, 30)} ${name(w - 30, 30)} ${name(30, h - 30)} ${name(w - 30, h - 30)}"
    }

    private fun check(path: String, read: (Uri) -> Bitmap) {
        val wrong = (1..8).mapNotNull { orientation ->
            val seen = look(read(photo(orientation)))
            if (seen == UPRIGHT) null else "$orientation: $seen"
        }
        assertEquals("$path: wrong way round", emptyList<String>(), wrong)
    }

    @Test
    fun aiScanUploadsUpright() = check("AI scan") { uri ->
        val bytes = (PayloadFactory(context).create(uri) as PayloadFactory.Payload.File).bytes.toByteArray()
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    @Test
    fun documentScanDecodesUpright() = check("Document scan") { decodeScaled(context.contentResolver, it) }

    @Test
    fun customProviderAndChatDecodeUpright() = check("Shared loader") { context.contentResolver.decodeUpright(it, 1536)!! }

    /** HEIC carries its turn twice, as EXIF and in the container; it must be applied once. */
    @Test
    fun turnedHeicIsTurnedOnce() {
        val file = File(context.cacheDir, "scans/turned.heic").apply { parentFile!!.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("photos/turned.heic").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        assertEquals(UPRIGHT, look(context.contentResolver.decodeUpright(Uri.fromFile(file), 1536)!!))
    }

    private companion object {
        const val UPRIGHT = "200x400 red blue white white"
    }
}
