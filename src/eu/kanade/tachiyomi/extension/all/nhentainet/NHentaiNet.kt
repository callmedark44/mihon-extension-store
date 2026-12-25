package eu.kanade.tachiyomi.extension.all.nhentainet

import android.content.SharedPreferences
import android.text.InputType
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.source.KeiSource
import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.Page
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.SMangaUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Source
abstract class NHentaiNet :
    KeiSource(),
    ConfigurableSource {

    override val supportsRelatedMangas = true

    override val supportsFilterFetching = true

    // Optional "Authorization: Key ..." for higher API limits; the API also works unauthenticated.
    override fun OkHttpClient.Builder.configureClient() = apply {
        addInterceptor { chain ->
            val key = apiKey()
            val request = chain.request()
            if (key.isEmpty() || request.url.host != "nhentai.net") {
                chain.proceed(request)
            } else {
                chain.proceed(request.newBuilder().header("Authorization", "Key $key").build())
            }
        }
    }

    /* Popular: today's popular list (no pagination params on the endpoint). */

    override suspend fun getPopularMangaList(page: Int): MangasPage {
        if (page > 1) return MangasPage(emptyList(), false)
        val popular = client.get("$baseUrl/api/v2/galleries/popular", Fetch.XHR)
            .parseAs<List<GalleryListItemDto>>()
        return MangasPage(popular.map { it.toSManga() }, false)
    }

    /* Latest: newest galleries, paginated. */

    override suspend fun getLatestMangaList(page: Int): MangasPage = paginated(
        page,
        "$baseUrl/api/v2/galleries".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("per_page", PER_PAGE.toString())
            .build(),
    )

    /* Search */

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        val id = url.pathSegments.getOrNull(1)?.toIntOrNull() ?: return null
        return fetchDetail(id).toSManga()
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val sort = sortValue(filters.firstInstanceOrNull<SortFilter>()?.state ?: 0)

        // A gallery ID opens it directly: bare ("707846") or pasted nhentai.net/g/<id> URL.
        // A nonexistent ID (404) falls through to plain text search instead of an error screen.
        searchGalleryId(query)?.let { id ->
            try {
                return MangasPage(listOf(fetchDetail(id).toSManga()), false)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }

        // Random ignores the search box, the tags and the sort (see the filter header).
        if (filters.firstInstanceOrNull<RandomFilter>()?.state == true) {
            val id = client.get("$baseUrl/api/v2/galleries/random", Fetch.XHR)
                .parseAs<RandomGalleryDto>().id
            return MangasPage(listOf(fetchDetail(id).toSManga()), false)
        }

        val allTags = filters.firstInstanceOrNull<GenresFilter>()?.state.orEmpty()
        val checkedTags = allTags.filter { it.state }
        val checkedLanguages = filters.firstInstanceOrNull<LanguagesFilter>()?.state
            ?.filter { it.state }.orEmpty()

        // Tag finder box: typed name/fragment resolves to the first matching tag
        // in the list (exact match first, then first containing the fragment).
        val searchedTag = findTagName(
            allTags.map { it.name },
            filters.firstInstanceOrNull<TagSearchFilter>()?.state.orEmpty(),
        )?.let { name -> allTags.firstOrNull { it.name == name } }
        val effectiveTags = (checkedTags + listOfNotNull(searchedTag)).distinctBy { it.tagId }
        val languageNames = checkedLanguages.map { it.searchName }

        // Pure single-axis browse by tag id: exactly one tag and no language, or
        // exactly one language and no tags/text (the tagged endpoint takes one id).
        val taggedId = when {
            checkedLanguages.isEmpty() -> effectiveTags.singleOrNull()?.tagId?.toIntOrNull()
            checkedLanguages.size == 1 && effectiveTags.isEmpty() && query.isBlank() ->
                checkedLanguages.single().languageId.toIntOrNull()
            else -> null
        }
        if (taggedId != null) {
            return paginated(
                page,
                "$baseUrl/api/v2/galleries/tagged".toHttpUrl().newBuilder()
                    .addQueryParameter("tag_id", taggedId.toString())
                    .addQueryParameter("sort", sort)
                    .addQueryParameter("page", page.toString())
                    .addQueryParameter("per_page", PER_PAGE.toString())
                    .build(),
            )
        }

        // Several languages: the API has no usable OR, so fetch each language's
        // results for the same text/tags and merge them (union).
        if (checkedLanguages.size > 1) {
            return mergedLanguageSearch(page, query, languageNames, effectiveTags.map { it.name }, sort)
        }

        // Free text, incl. site syntax: tag:"sole female" artist:"..." language:english -tag:"..."
        // One picked language and several tags combine with that syntax (AND on /search);
        // /search rejects blank queries, so blank becomes "*" (see buildSearchQuery).
        return paginated(page, searchUrl(buildSearchQuery(query, languageNames, effectiveTags.map { it.name }), sort, page))
    }

    private fun searchUrl(searchQuery: String, sort: String, page: Int): HttpUrl =
        "$baseUrl/api/v2/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", searchQuery)
            .addQueryParameter("sort", sort)
            .addQueryParameter("page", page.toString())
            .build()

    private suspend fun mergedLanguageSearch(
        page: Int,
        query: String,
        languages: List<String>,
        tagNames: List<String>,
        sort: String,
    ): MangasPage = coroutineScope {
        // One request per language, in parallel (awaitAll keeps language
        // order, so merging below is unchanged). Pagination is approximate
        // by construction: every language is asked for the same page number,
        // so a union page can repeat or skip entries across page boundaries
        // when languages have different result counts; distinctBy only
        // dedupes within the merged page.
        val pages = languages.map { language ->
            async {
                client.get(searchUrl(buildSearchQuery(query, listOf(language), tagNames), sort, page), Fetch.XHR)
                    .parseAs<PaginatedGalleriesDto>()
            }
        }.awaitAll()
        // Ids grow with upload time, so id-descending approximates the API's date order.
        val merged = pages.flatMap { it.result }.distinctBy { it.id }
            .let { if (sort == "date") it.sortedByDescending { item -> item.id } else it }
        return MangasPage(merged.map { it.toSManga() }, pages.any { page < it.num_pages })
    }

    private suspend fun paginated(page: Int, url: HttpUrl): MangasPage {
        val response = client.get(url, Fetch.XHR).parseAs<PaginatedGalleriesDto>()
        return MangasPage(response.result.map { it.toSManga() }, page < response.num_pages)
    }

    /* Details + pages */

    private suspend fun fetchDetail(id: Int): GalleryDetailDto =
        client.get("$baseUrl/api/v2/galleries/$id", Fetch.XHR).parseAs()

    override suspend fun getRelatedMangaList(manga: SManga): List<SManga> {
        val id = manga.galleryId()
        return client.get("$baseUrl/api/v2/galleries/$id/related", Fetch.XHR)
            .parseAs<PaginatedGalleriesDto>().result.map { it.toSManga() }
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        if (!fetchDetails && !fetchChapters) {
            return SMangaUpdate(manga = { manga }, chapters = { chapters })
        }
        val detail = fetchDetail(manga.galleryId())
        return SMangaUpdate(
            manga = { if (fetchDetails) detail.toSManga() else manga },
            chapters = { if (fetchChapters) listOf(detail.toSChapter()) else chapters },
        )
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val detail = fetchDetail(chapter.url.galleryIdFromUrl())
        return detail.pages.sortedBy { it.number }.map { page ->
            Page(
                index = page.number - 1,
                url = "$baseUrl/g/${detail.id}/${page.number}/",
                imageUrl = detail.imageUrl(page.path),
            )
        }
    }

    override suspend fun getImageUrl(page: Page): String =
        page.imageUrl ?: throw IllegalStateException("Page ${page.index} has no imageUrl")

    private fun GalleryDetailDto.toSManga(): SManga {
        val artists = tags.filter { it.type == "artist" }.joinToString { it.name }
        val baseTitle = title.english.ifBlank { title.pretty }.ifBlank { "#$id" }
        val flags = languageFlags(tags.filter { it.type == "language" }.map { it.name })
        return SManga(
            url = "/g/$id/",
            title = withLanguageFlags(baseTitle, flags),
            thumbnailUrl = thumbnail?.path?.takeIf { it.isNotBlank() }?.let { "$THUMB_HOST/$it" },
            author = artists.ifBlank { null },
            artist = artists.ifBlank { null },
            status = SManga.Status.COMPLETED,
            contentRating = SManga.ContentRating.Adults,
            updateStrategy = keiyoushi.source.model.UpdateStrategy.ONLY_FETCH_ONCE,
            genres = tags.map { it.name },
            description = buildDescription(),
        )
    }

    private fun GalleryDetailDto.buildDescription(): String {
        val groups = listOf("artist" to "Artists", "group" to "Groups", "parody" to "Parodies", "character" to "Characters", "language" to "Languages", "category" to "Categories", "tag" to "Tags")
            .mapNotNull { (type, label) ->
                tags.filter { it.type == type }.joinToString { it.name }
                    .takeIf { it.isNotBlank() }?.let { "**$label**: $it" }
            }
        val uploaded = if (upload_date > 0) {
            DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochSecond(upload_date).atZone(ZoneOffset.UTC))
        } else null
        return (
            listOfNotNull(
                title.japanese?.takeIf { it.isNotBlank() && it != title.english }?.let { "**Japanese**: $it" },
                if (title.pretty.isNotBlank() && title.pretty != title.english) "**Pretty**: ${title.pretty}" else null,
                scanlator.takeIf { it.isNotBlank() }?.let { "**Scanlator**: $it" },
                uploaded?.let { "**Uploaded**: $it" },
                if (num_pages > 0) "**Pages**: $num_pages" else null,
                if (num_favorites > 0) "**Favorites**: $num_favorites" else null,
            ) + groups
            ).joinToString("\n\n")
    }

    private fun GalleryDetailDto.toSChapter() = SChapter(
        url = "/g/$id/",
        name = "Chapter",
        scanlators = (listOf(scanlator) + tags.filter { it.type == "group" }.map { it.name }).filter { it.isNotBlank() }.distinct(),
        dateUpload = upload_date * 1000,
    )

    private fun SManga.galleryId(): Int =
        url.galleryIdFromUrl()

    /* Filters */

    override suspend fun fetchFilterData(): JsonElement {
        // First page only: the API ignores per_page here and returns its 120 most
        // popular tags (all 16 languages fit one page). The rest of the tags are
        // reachable by typing in the search box or the tag finder below.
        // Each fetch fails soft: a network error must not blank the whole filter
        // section (Mihon passes null data in that case, see parseFilterData).
        val tags = runCatching { fetchTagPage("tag") }.getOrDefault(emptyList())
        // Junk community entries contain '|'.
        val languages = runCatching { fetchTagPage("language") }.getOrDefault(emptyList())
            .filter { '|' !in it.name }
            .associate { it.name.capitalized() to it.id.toString() }
            .ifEmpty { DEFAULT_LANGUAGES }
        return FilterDataDto(
            tags = tags.associate { it.name to it.id.toString() },
            languages = languages,
        ).toJsonElement()
    }

    private suspend fun fetchTagPage(type: String): List<TagDto> =
        client.get(
            "$baseUrl/api/v2/tags/$type".toHttpUrl().newBuilder()
                .addQueryParameter("sort", "popular")
                .build(),
            Fetch.XHR,
        ).parseAs<PaginatedTagsDto>().result

    override fun getFilterList(data: JsonElement?): FilterList {
        val (genres, languages) = parseFilterData(data)
        return FilterList(
            buildList {
                add(Filter.Header("Search syntax: tag:\"sole female\" artist:\"...\" language:english -tag:\"...\""))
                add(Filter.Header("Paste a gallery ID or nhentai.net/g/<id> URL to open it directly"))
                add(Filter.Header("Random ignores the search box, the tags and the sort"))
                add(SortFilter())
                if (languages.isNotEmpty()) add(LanguagesFilter(languages))
                add(TagSearchFilter())
                if (genres.isNotEmpty()) add(GenresFilter(genres))
                add(RandomFilter())
            },
        )
    }

    private class SortFilter : Filter.Select<String>("Sort by", SORT_NAMES)

    private class GenreFilter(name: String, val tagId: String) : Filter.CheckBox(name)

    private class GenresFilter(genres: Map<String, String>) :
        Filter.Group<GenreFilter>("Tags", genres.map { (name, id) -> GenreFilter(name, id) })

    private class RandomFilter : Filter.CheckBox("Random gallery")

    private class LanguageFilter(name: String, val languageId: String) : Filter.CheckBox(name) {
        // Display names are capitalised; the search syntax wants the lowercase API name.
        val searchName: String get() = name.lowercase()
    }

    // Multi-select: tick one or several languages. One language restricts the
    // search to it; several show the union (merged per language, see caller).
    private class LanguagesFilter(languages: Map<String, String>) :
        Filter.Group<LanguageFilter>("Languages", languages.map { (name, id) -> LanguageFilter(name, id) })

    // Mihon filter groups have no built-in search box; this text field is the
    // finder: type part of a tag name, tap Search, first match gets applied.
    private class TagSearchFilter : Filter.Text("Find tag by name (type, then Search)")

    /* Preferences */

    private val preferences: SharedPreferences by getPreferencesLazy()

    private fun apiKey(): String = preferences.getString(PREF_API_KEY, "").orEmpty().trim()

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        screen.addPreference(
            EditTextPreference(screen.context).apply {
                key = PREF_API_KEY
                title = "API Key (optional)"
                summary = "Empty = unauthenticated. From nhentai.net account settings."
                setDefaultValue("")
                setOnBindEditTextListener {
                    it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    it.setText(apiKey())
                }
            },
        )
    }

    companion object {
        private const val PREF_API_KEY = "api_key"
        private const val PER_PAGE = 25

        // Restored filter state can hold a stale index after an update; fall back to "Latest".
        internal fun sortValue(index: Int): String = SORTS.getOrElse(index) { SORTS.first() }

        // /search rejects blank queries (400) — exactly what a filters-only browse sends.
        internal fun searchText(query: String): String = query.ifBlank { "*" }

        private val SORT_NAMES = arrayOf("Latest", "Popular", "Popular today", "Popular this week", "Popular this month")

        // /api/v2/search and /galleries/tagged sort values, aligned with SORT_NAMES.
        private val SORTS = listOf("date", "popular", "popular-today", "popular-week", "popular-month")
    }
}

private val GALLERY_ID_IN_URL = Regex("""(?:^|/)g/(\d+)(?:/|$)""")

/**
 * Gallery id typed in the search box: a bare positive number, or one inside a pasted
 * nhentai.net/g/<id> URL. Zero, negatives and non-numbers return null (plain text search).
 */
internal fun searchGalleryId(query: String): Int? {
    val trimmed = query.trim()
    trimmed.toIntOrNull()?.let { return it.takeIf { id -> id > 0 } }
    return GALLERY_ID_IN_URL.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
}

/** Parses the gallery id out of our own stored urls ("/g/<id>/"). */
internal fun String.galleryIdFromUrl(): Int =
    trim('/').substringAfterLast('/').toIntOrNull()
        ?: throw IllegalArgumentException("Cannot parse gallery id from: $this")

/**
 * Builds the /search query from the text box, the picked language(s) and tags.
 * Languages and tags combine with site syntax (AND). Callers pass at most one
 * language here: several languages are merged per language by the caller, since
 * the API has no usable OR. A single tag with no language never reaches here
 * (the caller uses /galleries/tagged for it).
 * Blank everything becomes "*" because /search rejects empty queries (400).
 */
internal fun buildSearchQuery(text: String, languages: List<String>, tagNames: List<String>): String {
    val parts = mutableListOf<String>()
    parts += languages.map { "language:\"" + it.replace("\"", "") + "\"" }
    if (tagNames.size > 1 || (tagNames.size == 1 && languages.isNotEmpty())) {
        parts += tagNames.map { "tag:\"" + it.replace("\"", "") + "\"" }
    }
    if (text.isNotBlank()) {
        parts += text.trim()
    }
    return parts.joinToString(" ").ifBlank { NHentaiNet.searchText(text) }
}

/** Tag finder: exact name match (ignore case) first, else first name containing the text. */
internal fun findTagName(names: List<String>, query: String): String? {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return null
    return names.firstOrNull { it.equals(trimmed, ignoreCase = true) }
        ?: names.firstOrNull { it.contains(trimmed, ignoreCase = true) }
}

/**
 * Built-in language list (name -> id, popular order, junk '|' entries excluded).
 * Mihon caches fetchFilterData output across extension updates, so after an
 * upgrade the cached data has no languages until it is refetched; this keeps the
 * Languages section visible in that window (and when the fetch itself fails).
 */
internal val DEFAULT_LANGUAGES: Map<String, String> = linkedMapOf(
    "Japanese" to "6346",
    "Translated" to "17249",
    "Chinese" to "29963",
    "English" to "12227",
    "Textless" to "165194",
    "Ukrainian" to "145695",
    "Textless narrative" to "165826",
    "Hebrew" to "160067",
    "Arabic" to "141693",
    "Sanskrit" to "171739",
    "Khmer" to "163209",
    "Romanian" to "158626",
    "Greek" to "156976",
    "Turkish" to "145530",
    "Czech" to "142066",
)

/** Display names start with a capital ("english" -> "English"); ids/search names stay lowercase. */
internal fun String.capitalized(): String =
    if (isEmpty()) this else replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

/** New format nests maps ({"tags": {...}, "languages": {...}}); the old one is flat. */
internal fun isNewFilterData(data: JsonElement?): Boolean =
    (data as? JsonObject)?.values?.any { it is JsonObject } == true

/**
 * Reads cached filter data in either format. The old flat format must be detected
 * structurally: parsing it as FilterDataDto "succeeds" leniently (unknown keys
 * ignored, all fields defaulted) and would silently blank both filter groups.
 */
internal fun parseFilterData(data: JsonElement?): Pair<Map<String, String>, Map<String, String>> {
    if (data == null) return emptyMap<String, String>() to DEFAULT_LANGUAGES
    if (isNewFilterData(data)) {
        val parsed = runCatching { data.parseAs<FilterDataDto>() }.getOrNull()
        // Capitalise here, not only in fetchFilterData: Mihon may serve cache
        // fetched by an older build whose language names are still lowercase.
        val languages = parsed?.languages?.ifEmpty { DEFAULT_LANGUAGES } ?: DEFAULT_LANGUAGES
        return (parsed?.tags ?: emptyMap()) to languages.mapKeys { it.key.capitalized() }
    }
    val tags = runCatching { data.parseAs<Map<String, String>>() }.getOrDefault(emptyMap())
    return tags to DEFAULT_LANGUAGES
}
