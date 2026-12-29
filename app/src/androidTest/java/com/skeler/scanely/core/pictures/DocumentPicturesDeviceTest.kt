package com.skeler.scanely.core.pictures

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.text.MdPicture
import com.skeler.scanely.core.text.MdPictures
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Every kind of picture a document can carry in itself, and what only claims to be one. */
@RunWith(AndroidJUnit4::class)
class DocumentPicturesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val source = DocumentPictures(context) { OkHttpClient() }

    @After
    fun close() = source.close()

    private fun load(vararg addresses: String): MdPictures {
        val found = ConcurrentHashMap<String, MdPicture>()
        runBlocking { source.inTheFile(addresses.toList()) { address, picture -> found[address] = picture } }
        return found
    }

    private fun coded(width: Int, height: Int, format: Bitmap.CompressFormat): ByteArray {
        val bitmap = createBitmap(width, height).apply { eraseColor(Color.RED) }
        return ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
    }

    private fun address(bytes: ByteArray, type: String) =
        "data:image/$type;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun centre(picture: MdPicture): Int =
        decodePicture(picture, picture.width)!!.let { it.getPixel(it.width / 2, it.height / 2) }

    @Test
    fun photosAreKeptAsTheyAre() {
        val png = address(coded(40, 20, Bitmap.CompressFormat.PNG), "png")
        val jpeg = address(coded(30, 60, Bitmap.CompressFormat.JPEG), "jpeg")
        val found = load(png, jpeg)
        assertEquals(MdPicture.Format.PNG to (40 to 20), found.getValue(png).run { format to (width to height) })
        assertEquals(MdPicture.Format.JPEG to (30 to 60), found.getValue(jpeg).run { format to (width to height) })
        assertEquals(Color.RED, centre(found.getValue(png)))
    }

    @Test
    fun aFormatWordCannotReadIsRewritten() {
        @Suppress("DEPRECATION")
        val webp = address(coded(40, 20, Bitmap.CompressFormat.WEBP), "webp")
        val picture = load(webp).getValue(webp)
        assertTrue(picture.format in setOf(MdPicture.Format.PNG, MdPicture.Format.JPEG))
        assertEquals(40 to 20, picture.width to picture.height)
    }

    @Test
    fun aTurnedPhotoStandsUpright() {
        val file = File.createTempFile("turned", ".jpg", context.cacheDir)
        try {
            file.writeBytes(coded(60, 30, Bitmap.CompressFormat.JPEG))
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val turned = address(file.readBytes(), "jpeg")
            val picture = load(turned).getValue(turned)
            assertEquals(30 to 60, picture.width to picture.height)
            val drawn = decodePicture(picture, 30)!!
            assertEquals(30 to 60, drawn.width to drawn.height)
        } finally {
            file.delete()
        }
    }

    @Test
    fun aDrawingIsShownInItsOwnSize() {
        val sized = "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='90' height='20'%3E" +
            "%3Crect width='90' height='20' fill='%23f00'/%3E%3C/svg%3E"
        val boxed = address(
            "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 12'><rect width='24' height='12' fill='red'/></svg>"
                .toByteArray(),
            "svg+xml"
        )
        val found = load(sized, boxed)
        assertEquals(90 to 20, found.getValue(sized).run { width to height })
        assertEquals(24 to 12, found.getValue(boxed).run { width to height })
        found.values.forEach { assertEquals(Color.RED, centre(it)) }
    }

    @Test
    fun whatIsNoPictureIsOnlyNotShown() {
        val bomb = "<svg xmlns='http://www.w3.org/2000/svg'>" + "<g>".repeat(60_000) + "</svg>"
        val entities = ('b'..'j').joinToString("") { "<!ENTITY $it \"${"&${it - 1};".repeat(10)}\">" }
        val laughs = "<!DOCTYPE svg [<!ENTITY a \"ha\">$entities]>" +
            "<svg xmlns='http://www.w3.org/2000/svg'><text>&j;</text></svg>"
        load(address(laughs.toByteArray(), "svg+xml"))
        val none = load(
            "data:image/png;base64,%%%",
            "data:image/png",
            address("not a picture".toByteArray(), "png"),
            address("<svg".toByteArray(), "svg+xml"),
            address(bomb.toByteArray(), "svg+xml")
        )
        assertEquals(emptySet<String>(), none.keys)
    }
}
