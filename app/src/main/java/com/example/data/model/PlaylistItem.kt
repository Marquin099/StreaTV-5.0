package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "playlist_items")
data class PlaylistItem(
    @PrimaryKey val id: Int = 0,
    val title: String,
    val url: String,
    val logoUrl: String? = null,
    val groupName: String,
    val type: String, // "live", "movie", "series"
    val backdropUrl: String? = null,
    val titleLogoUrl: String? = null,
    val logo: String? = null,
    val description: String? = null,
    val year: String? = null,
    val genre: String? = null,
    val rating: String? = null,
    val cleanTitle: String? = null
) : Serializable {
    companion object {
        fun generateStableId(title: String, url: String, type: String): Int {
            var hash = 17
            hash = 31 * hash + title.hashCode()
            hash = 31 * hash + url.hashCode()
            hash = 31 * hash + type.hashCode()
            return if (hash == 0) 1 else kotlin.math.abs(hash)
        }
    }
}
