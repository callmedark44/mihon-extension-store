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
import keiyoushi.network.post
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
import keiyoushi.utils.toJsonRequestBody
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
        val sort = SORTS[filters.firstInstanceOrNull<SortFilter>()?.state ?: 0]

        // Typing a gallery ID (or a nhentai.net/g/<id> URL, see getSearchManga) opens it directly.
        query.trim().toIntOrNull()?.let { id ->
            return MangasPage(listOf(fetchDetail(id).toSManga()), false)
        }

        if (filters.firstInstanceOrNull<RandomFilter>()?.state == true) {
            val id = client.get("$baseUrl/api/v2/galleries/random", Fetch.XHR)
                .parseAs<RandomGalleryDto>().id
            return MangasPage(listOf(fetchDetail(id).toSManga()), false)
        }

        // A picked tag filter, or a plain query that exactly matches a tag/artist/etc.
        // (this is what Mihon sends when a genre is tapped), browses by tag id.
        val tagId = filters.firstInstanceOrNull<GenresFilter>()?.state
            ?.firstOrNull { it.state }?.tagId?.toIntOrNull()
            ?: query.takeIf { it.isNotBlank() }?.let { lookupTagId(it) }

        if (tagId != null) {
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
        // /search rejects empty queries (400 "at least 1 character") — exactly the
        // filters-only browse Mihon sends — so blank becomes the match-all "*".
        return paginated(
            page,
            "$baseUrl/api/v2/search".toHttpUrl().newBuilder()
                .addQueryParameter("query", query.ifBlank { "*" })
                .addQueryParameter("sort", sort)
                .addQueryParameter("page", page.toString())
                .build(),
        )
    }

    // Hits only; misses re-resolve (cheap) so a transient failure is never cached.
    private val tagIdCache = android.util.LruCache<String, Int>(64)

    /** Resolves a plain query to a tag id via the autocomplete endpoint, on an exact name/slug match only. */
    private suspend fun lookupTagId(query: String): Int? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.any { it in ":\":" }) return null
        val cacheKey = trimmed.lowercase()
        tagIdCache.get(cacheKey)?.let { return it }
        // Best-effort (same payload the website sends: {"limit":10,"query":"..."}):
        // a failure here, e.g. rate limiting, must not fail the actual search.
        val tags = runCatching {
            client.post(
                "$baseUrl/api/v2/tags/search",
                Fetch.XHR,
                AutocompleteRequestDto(query = trimmed, limit = 10).toJsonRequestBody(),
            ).parseAs<List<TagDto>>()
        }.getOrDefault(emptyList())
        val slug = trimmed.replace(' ', '-')
        return tags.firstOrNull {
            it.name.equals(trimmed, ignoreCase = true) || it.slug.equals(slug, ignoreCase = true)
        }?.id?.also { tagIdCache.put(cacheKey, it) }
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

    private fun String.galleryIdFromUrl(): Int =
        trim('/').substringAfterLast('/').toIntOrNull()
            ?: throw IllegalArgumentException("Cannot parse gallery id from: $this")

    /* Filters */

    override suspend fun fetchFilterData(): JsonElement {
        val tags = client.get(
            "$baseUrl/api/v2/tags/tag".toHttpUrl().newBuilder()
                .addQueryParameter("sort", "popular")
                .addQueryParameter("page", "1")
                .addQueryParameter("per_page", "100")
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
        private const val THUMB_HOST = "https://t1.nhentai.net"

        private val SORT_NAMES = arrayOf("Latest", "Popular", "Popular today", "Popular this week", "Popular this month")

        // /api/v2/search and /galleries/tagged sort values, aligned with SORT_NAMES.
        private val SORTS = listOf("date", "popular", "popular-today", "popular-week", "popular-month")
    }
}
