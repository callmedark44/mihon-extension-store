package eu.kanade.tachiyomi.extension.all.nhentainet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NHentaiNetTest {

    @Test
    fun searchGalleryIdAcceptsBareIdAndPastedUrl() {
        assertTrue(searchGalleryId("707846") == 707846)
        assertTrue(searchGalleryId(" 707846 ") == 707846)
        assertTrue(searchGalleryId("https://nhentai.net/g/707846") == 707846)
        assertTrue(searchGalleryId("https://nhentai.net/g/707846/1/") == 707846)
        assertTrue(searchGalleryId("nhentai.net/g/707846") == 707846)
    }

    @Test
    fun searchGalleryIdRejectsNonPositiveAndText() {
        assertNull(searchGalleryId("0"))
        assertNull(searchGalleryId("-5"))
        assertNull(searchGalleryId("9999999999"))
        assertNull(searchGalleryId("sole female"))
        assertNull(searchGalleryId(""))
        assertNull(searchGalleryId("https://nhentai.net/g/abc"))
    }

    @Test
    fun galleryIdFromUrlParsesStoredUrls() {
        assertTrue("/g/123/".galleryIdFromUrl() == 123)
        assertTrue("/g/123".galleryIdFromUrl() == 123)
        try {
            "garbage".galleryIdFromUrl()
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun sortValueFallsBackToLatestOnStaleIndex() {
        assertEquals("date", NHentaiNet.sortValue(0))
        assertEquals("popular", NHentaiNet.sortValue(1))
        assertEquals("popular-today", NHentaiNet.sortValue(2))
        assertEquals("popular-week", NHentaiNet.sortValue(3))
        assertEquals("popular-month", NHentaiNet.sortValue(4))
        assertEquals("date", NHentaiNet.sortValue(5))
        assertEquals("date", NHentaiNet.sortValue(-1))
    }

    @Test
    fun searchTextTurnsBlankIntoMatchAll() {
        // /search rejects blank queries with 400; filters-only browse sends "".
        assertEquals("*", NHentaiNet.searchText(""))
        assertEquals("*", NHentaiNet.searchText("   "))
        assertEquals("sole female", NHentaiNet.searchText("sole female"))
    }
}
