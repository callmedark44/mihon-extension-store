package eu.kanade.tachiyomi.extension.all.nhentainet

import keiyoushi.source.model.SManga
import kotlinx.serialization.Serializable

// Image hosts from GET /api/v2/cdn (image_servers thumb_servers are i1..i4 / t1..t4 mixes).
private const val IMAGE_HOST = "https://i.nhentai.net"
internal const val THUMB_HOST = "https://t1.nhentai.net"

/** GET /api/v2/galleries, /search, /galleries/tagged, /galleries/{id}/related */
@Serializable
data class PaginatedGalleriesDto(
    val result: List<GalleryListItemDto> = emptyList(),
    val num_pages: Int = 1,
)

private data class LanguageFlag(val name: String, val id: Int, val flag: String)

// Languages with a clear flag emoji, mirroring the site's flag icons. Ids are the
// API's language tag ids (list items carry tag_ids, details carry tag names).
private val LANGUAGE_FLAG_LIST = listOf(
    LanguageFlag("japanese", 6346, "🇯🇵"),
    LanguageFlag("english", 12227, "🇬🇧"),
    LanguageFlag("chinese", 29963, "🇨🇳"),
    LanguageFlag("ukrainian", 145695, "🇺🇦"),
    LanguageFlag("hebrew", 160067, "🇮🇱"),
    LanguageFlag("khmer", 163209, "🇰🇭"),
    LanguageFlag("romanian", 158626, "🇷🇴"),
    LanguageFlag("greek", 156976, "🇬🇷"),
    LanguageFlag("turkish", 145530, "🇹🇷"),
    LanguageFlag("czech", 142066, "🇨🇿"),
)

/** Flag emojis for language names (detail payloads), in order, de-duplicated. */
internal fun languageFlags(names: Iterable<String>): String {
    val byName = LANGUAGE_FLAG_LIST.associateBy { it.name }
    return names.mapNotNull { byName[it.lowercase()]?.flag }.distinct().joinToString("")
}

/** Flag emojis for language tag ids (list payloads), in order, de-duplicated. */
internal fun languageFlagsById(ids: Iterable<Int>): String {
    val byId = LANGUAGE_FLAG_LIST.associateBy { it.id }
    return ids.mapNotNull { byId[it]?.flag }.distinct().joinToString("")
}

/** "🇯🇵 Title" style prefix, like the site's listing flags; unchanged when no flag applies. */
internal fun withLanguageFlags(title: String, flags: String): String =
    if (flags.isEmpty()) title else "$flags $title"

/** One entry of [PaginatedGalleriesDto.result], also the /galleries/popular list shape. */
@Serializable
data class GalleryListItemDto(
    val id: Int,
    val english_title: String = "",
    val japanese_title: String? = null,
    val thumbnail: String = "",
    val tag_ids: List<Int> = emptyList(),
) {
    fun toSManga() = SManga(
        url = "/g/$id/",
        title = withLanguageFlags(
            english_title.ifBlank { japanese_title.orEmpty() }.ifBlank { "#$id" },
            languageFlagsById(tag_ids),
        ),
        thumbnailUrl = if (thumbnail.isBlank()) null else "$THUMB_HOST/$thumbnail",
    )
}

/** GET /api/v2/galleries/{id} */
@Serializable
data class GalleryDetailDto(
    val id: Int,
    val title: TitleDto,
    val thumbnail: CoverDto? = null,
    val scanlator: String = "",
    val upload_date: Long = 0,
    val tags: List<TagDto> = emptyList(),
    val num_pages: Int = 0,
    val num_favorites: Int = 0,
    val pages: List<PageDto> = emptyList(),
) {
    @Serializable
    data class TitleDto(val english: String = "", val japanese: String? = null, val pretty: String = "")

    @Serializable
    data class CoverDto(val path: String = "")

    @Serializable
    data class PageDto(val number: Int, val path: String = "")

    fun imageUrl(path: String) = "$IMAGE_HOST/$path"
}

@Serializable
data class TagDto(
    val id: Int,
    val type: String = "",
    val name: String = "",
)

/** Page wrapper for GET /api/v2/tags/{type} (filter fetching). */
@Serializable
data class PaginatedTagsDto(
    val result: List<TagDto> = emptyList(),
)

/** Cached filter data (fetchFilterData -> getFilterList): tag/language name -> tag id. */
@Serializable
data class FilterDataDto(
    val tags: Map<String, String> = emptyMap(),
    val languages: Map<String, String> = emptyMap(),
)

/** GET /api/v2/galleries/random */
@Serializable
data class RandomGalleryDto(val id: Int)
