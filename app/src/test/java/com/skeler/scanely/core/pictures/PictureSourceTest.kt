package com.skeler.scanely.core.pictures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureSourceTest {
    @Test
    fun eachAddressLeadsToOnePlace() {
        val places = mapOf(
            "data:image/png;base64,AAAA" to PictureSource.IN_THE_FILE,
            "data:text/html,<b>" to null,
            "https://a.example/b.png" to PictureSource.WEB,
            "http://a.example/b.png" to PictureSource.WEB,
            "//a.example/b.png" to PictureSource.WEB,
            "images/a.png" to PictureSource.FOLDER,
            "../a.png" to PictureSource.FOLDER,
            "/docs/a.png" to PictureSource.FOLDER,
            "content://com.other.app/secret" to null,
            "file:///data/data/x" to null,
            "javascript:alert(1)" to null,
            "" to null,
            "#top" to null,
            ".." to null
        )
        places.forEach { (address, source) -> assertEquals(address, source, pictureSource(address)) }
    }

    @Test
    fun theWebIsReachedOverHttpsAndAGitHubPageAsItsFile() {
        assertEquals("https://a.example/b.png", webAddress("http://a.example/b.png"))
        assertEquals("https://a.example/b.png", webAddress("//a.example/b.png"))
        assertEquals("https://github.com/o/r/raw/main/a.png", webAddress("https://github.com/o/r/blob/main/a.png"))
    }

    @Test
    fun aPathIsReadStepByStep() {
        assertEquals(listOf("my images", "a+b.png"), folderPath("./my%20images/a+b.png?raw=true#x"))
        assertEquals(listOf("images", "100%.png"), folderPath("images\\100%.png"))
        assertEquals(listOf("..", "a.png"), folderPath("../a.png"))
    }

    @Test
    fun aPictureIsLookedForBesideTheDocument() {
        val document = "primary:Repo/docs/README.md"
        assertEquals("primary:Repo/docs/img/a.png", besideInStorage(document, listOf("img", "a.png")))
        assertEquals("primary:Repo/a.png", besideInStorage(document, listOf("..", "a.png")))
        assertNull(besideInStorage(document, listOf("..", "..", "..", "a.png")))
        assertNull(besideInStorage("1234", listOf("a.png")))
    }

    @Test
    fun aFolderHoldsOnlyWhatIsInIt() {
        assertTrue(holdsInStorage("primary:Repo", "primary:Repo/a.png"))
        assertTrue(holdsInStorage("primary:", "primary:Repo/a.png"))
        assertFalse(holdsInStorage("primary:Repo", "primary:Repository/a.png"))
        assertFalse(holdsInStorage("primary:", "1A2B-3C4D:a.png"))
    }
}
