package com.omnitrack.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SeriesDto(
    val id: String,
    val title: String,
    @SerialName("clean_title") val cleanTitle: String? = null,
    val rating: Int? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class SeriesTitleDto(
    val id: String,
    val title: String
)

@Serializable
data class MediaEntryDto(
    val id: String,
    @SerialName("series_id") val seriesId: String? = null,
    val title: String,
    val type: String = "novel",
    @SerialName("sequence_number") val sequenceNumber: Double? = null,
    @SerialName("user_status") val userStatus: String,
    @SerialName("publishing_status") val publishingStatus: String = "releasing",
    @SerialName("current_unit") val currentUnit: Double = 0.0,
    @SerialName("is_canon") val isCanon: Boolean = true,
    @SerialName("unit_name") val unitName: String = "Chapter",
    @SerialName("source_url") val sourceUrl: String? = null,
    @SerialName("platform_id") val platformId: String? = null,
    val platform: PlatformDto? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    val series: EntrySeriesDto? = null,
)

@Serializable
data class EntrySeriesDto(
    val title: String
)

@Serializable
data class EntryAuthorWithAuthorDto(
    @SerialName("author_id") val authorId: String,
    val role: String,
    val author: AuthorDto?
)

@Serializable
data class PlatformDto(
    val id: String,
    val name: String,
    @SerialName("website_url") val websiteUrl: String? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
)

@Serializable
data class ExternalLinkDto(
    val id: Long,
    @SerialName("series_id") val seriesId: String? = null,
    @SerialName("entry_id") val entryId: String? = null,
    val platform: String,
    @SerialName("display_name") val displayName: String,
    val url: String,
    @SerialName("icon_key") val iconKey: String,
    @SerialName("is_primary") val isPrimary: Boolean,
)

@Serializable
data class CreateSeriesRequest(
    val title: String,
    val rating: Int? = null,
)

@Serializable
data class UpdateSeriesRequest(
    val title: String,
    val rating: Int? = null,
)

@Serializable
data class CreateEntryRequest(
    @SerialName("series_id") val seriesId: String? = null,
    val title: String,
    val type: String,
    @SerialName("sequence_number") val sequenceNumber: Double?,
    @SerialName("user_status") val userStatus: String,
    @SerialName("publishing_status") val publishingStatus: String = "releasing",
    @SerialName("current_unit") val currentUnit: Double = 0.0,
    @SerialName("is_canon") val isCanon: Boolean = true,
    @SerialName("unit_name") val unitName: String = "Chapter",
    @SerialName("source_url") val sourceUrl: String? = null,
    @SerialName("platform_id") val platformId: String? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
)

@Serializable
data class UpdateEntryRequest(
    val title: String,
    val type: String,
    @SerialName("series_id") val seriesId: String?,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("source_url") val sourceUrl: String? = null,
    @SerialName("platform_id") val platformId: String? = null,
    @SerialName("user_status") val userStatus: String,
    @SerialName("publishing_status") val publishingStatus: String,
    @SerialName("sequence_number") val sequenceNumber: Double?,
    @SerialName("current_unit") val currentUnit: Double,
    @SerialName("unit_name") val unitName: String,
    @SerialName("is_canon") val isCanon: Boolean,
)

@Serializable
data class CreatePlatformRequest(
    val name: String,
    @SerialName("website_url") val websiteUrl: String? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
)

@Serializable
data class UpdatePlatformRequest(
    val name: String,
    @SerialName("website_url") val websiteUrl: String? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
)

@Serializable
data class AuthorDto(
    val id: String,
    val name: String,
    @SerialName("native_name") val nativeName: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    val bio: String? = null,
)

@Serializable
data class EntryAuthorDto(
    @SerialName("entry_id") val entryId: String,
    @SerialName("author_id") val authorId: String,
    @SerialName("role") val role: String = "author"
)

@Serializable
data class AlternateTitleDto(
    @SerialName("id") val id: Long? = null,
    @SerialName("series_id") val seriesId: String? = null,
    @SerialName("entry_id") val entryId: String? = null,
    @SerialName("title") val title: String,
    @SerialName("clean_title") val cleanTitle: String? = null,
    @SerialName("language") val language: String? = null,
    @SerialName("is_primary") val isPrimary: Boolean = false
)

@Serializable
data class ProgressHistoryRequest(
    @SerialName("entry_id") val entryId: String,
    @SerialName("activity_date") val activityDate: String,
    @SerialName("previous_unit") val previousUnit: Double,
    @SerialName("new_unit") val newUnit: Double,
    val source: String
)

@Serializable
data class ProgressHistoryDto(
    val id: Long? = null,
    @SerialName("entry_id") val entryId: String,
    @SerialName("activity_date") val activityDate: String,
    @SerialName("previous_unit") val previousUnit: Double,
    @SerialName("new_unit") val newUnit: Double,
    val source: String = "android_app",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

