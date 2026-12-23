package eu.kanade.tachiyomi.extension.all.nhentainet

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun buildSearchQueryCombinesLanguageTagsAndText() {
        assertEquals("*", buildSearchQuery("", emptyList(), emptyList()))
        assertEquals("abc", buildSearchQuery(" abc ", emptyList(), emptyList()))
        assertEquals(
            "language:\"english\"",
            buildSearchQuery("", listOf("english"), emptyList()),
        )
        assertEquals(
            "language:\"english\" pokemon",
            buildSearchQuery("pokemon", listOf("english"), emptyList()),
        )
        assertEquals(
            "language:\"english\" tag:\"sole female\"",
            buildSearchQuery("", listOf("english"), listOf("sole female")),
        )
        assertEquals(
            "tag:\"a\" tag:\"b\"",
            buildSearchQuery("", emptyList(), listOf("a", "b")),
        )
        assertEquals(
            "tag:\"a\" tag:\"b\" x",
            buildSearchQuery("x", emptyList(), listOf("a", "b")),
        )
        // Single tag without a language is handled by the tagged endpoint, not here.
        assertEquals("abc", buildSearchQuery("abc", emptyList(), listOf("sole female")))
    }

    @Test
    fun findTagNameMatchesExactThenFragment() {
        val names = listOf("big breasts", "sole female", "sole male")
        assertEquals("sole female", findTagName(names, "SOLE FEMALE"))
        assertEquals("sole female", findTagName(names, " sole fem "))
        assertNull(findTagName(names, ""))
        assertNull(findTagName(names, "zzz"))
    }

    @Test
    fun isNewFilterDataDetectsCachedFormat() {
        // Mihon caches filter data across updates: old = flat name -> id strings,
        // new = nested {"tags": {...}, "languages": {...}} objects.
        val oldFormat = JsonObject(mapOf("big breasts" to JsonPrimitive("2937")))
        val newFormat = JsonObject(mapOf("tags" to JsonObject(mapOf("big breasts" to JsonPrimitive("2937")))))
        assertFalse(isNewFilterData(oldFormat))
        assertTrue(isNewFilterData(newFormat))
        assertFalse(isNewFilterData(null))
        assertFalse(isNewFilterData(JsonObject(emptyMap())))
        // Built-in fallback must always offer the languages, capitalised for display.
        assertEquals("12227", DEFAULT_LANGUAGES["English"])
        assertTrue(DEFAULT_LANGUAGES.size > 10)
    }

    @Test
    fun capitalizedOnlyTouchesFirstLetter() {
        assertEquals("English", "english".capitalized())
        assertEquals("Textless narrative", "textless narrative".capitalized())
        assertEquals("Japanese", "Japanese".capitalized())
        assertEquals("", "".capitalized())
    }

    @Test
    fun languageFlagsPrefixTitles() {
        assertEquals("🇯🇵", languageFlags(listOf("japanese", "translated")))
        assertEquals("🇯🇵🇬🇧", languageFlags(listOf("Japanese", "english", "japanese")))
        assertEquals("", languageFlags(listOf("translated", "textless")))
        assertEquals("🇬🇧", languageFlagsById(listOf(2937, 12227)))
        assertEquals("", languageFlagsById(listOf(2937)))
        assertEquals("Some title", withLanguageFlags("Some title", ""))
        assertEquals("🇨🇳 Some title", withLanguageFlags("Some title", "🇨🇳"))
        assertEquals("🇯🇵 Some title", withLanguageFlags("Some title", languageFlags(listOf("japanese"))))
    }

    @Test
    fun searchTextTurnsBlankIntoMatchAll() {
        // /search rejects blank queries with 400; filters-only browse sends "".
        assertEquals("*", NHentaiNet.searchText(""))
        assertEquals("*", NHentaiNet.searchText("   "))
        assertEquals("sole female", NHentaiNet.searchText("sole female"))
    }
}
