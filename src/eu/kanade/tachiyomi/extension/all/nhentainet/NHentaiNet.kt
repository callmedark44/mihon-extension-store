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
import kotlinx.serialization.json.JsonElement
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

        val checkedTags = filters.firstInstanceOrNull<GenresFilter>()?.state
            ?.filter { it.state }.orEmpty()

        // Exactly one picked tag browses by tag id (the tagged endpoint takes one id).
        checkedTags.singleOrNull()?.tagId?.toIntOrNull()?.let { tagId ->
            return paginated(
                page,
                "$baseUrl/api/v2/galleries/tagged".toHttpUrl().newBuilder()
                    .addQueryParameter("tag_id", tagId.toString())
                    .addQueryParameter("sort", sort)
                    .addQueryParameter("page", page.toString())
                    .addQueryParameter("per_page", PER_PAGE.toString())
                    .build(),
            )
        }

        // Free text, incl. site syntax: tag:"sole female" artist:"..." language:english -tag:"..."
        // Several picked tags combine with that same syntax (AND semantics on /search).
        // /search rejects empty queries (400 "at least 1 character") — exactly the
        // filters-only browse Mihon sends — so blank becomes the match-all "*" (searchText).
        val searchQuery = if (checkedTags.size > 1) {
            checkedTags.joinToString(" ") { "tag:\"" + it.name.replace("\"", "") + "\"" }
        } else {
            searchText(query)
        }
        return paginated(
            page,
            "$baseUrl/api/v2/search".toHttpUrl().newBuilder()
                .addQueryParameter("query", searchQuery)
                .addQueryParameter("sort", sort)
                .addQueryParameter("page", page.toString())
                .build(),
        )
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
        return SManga(
            url = "/g/$id/",
            title = title.english.ifBlank { title.pretty }.ifBlank { "#$id" },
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
        // popular tags. The rest are reachable by typing in the search box.
        val tags = client.get(
            "$baseUrl/api/v2/tags/tag".toHttpUrl().newBuilder()
                .addQueryParameter("sort", "popular")
                .build(),
            Fetch.XHR,
        ).parseAs<PaginatedTagsDto>()
        // name -> tag id, used by the tag-browsing search above
        return tags.result.associate { it.name to it.id.toString() }.toJsonElement()
    }

    override fun getFilterList(data: JsonElement?): FilterList {
        val genres = data?.parseAs<Map<String, String>>().orEmpty()
        return FilterList(
            buildList {
                add(Filter.Header("Search syntax: tag:\"sole female\" artist:\"...\" language:english -tag:\"...\""))
                add(Filter.Header("Paste a gallery ID or nhentai.net/g/<id> URL to open it directly"))
                add(Filter.Header("Random ignores the search box, the tags and the sort"))
                add(SortFilter())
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
