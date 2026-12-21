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

/** One entry of [PaginatedGalleriesDto.result], also the /galleries/popular list shape. */
@Serializable
data class GalleryListItemDto(
    val id: Int,
    val english_title: String = "",
    val japanese_title: String? = null,
    val thumbnail: String = "",
) {
    fun toSManga() = SManga(
        url = "/g/$id/",
        title = english_title.ifBlank { japanese_title.orEmpty() }.ifBlank { "#$id" },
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
