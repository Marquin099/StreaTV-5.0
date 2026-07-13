package com.example.data.database

import androidx.room.*
import com.example.data.model.PlaylistItem
import com.example.data.model.FavoriteItem
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistItemDao {
    @Query("SELECT * FROM playlist_items")
    fun getAllItems(): Flow<List<PlaylistItem>>

    @Query("""
        SELECT * FROM playlist_items 
        WHERE url != 'http://streatv.elementfx.com/get.php' 
          AND url != '' 
          AND type IN (:types)
    """)
    suspend fun getValidItemsByTypes(types: List<String>): List<PlaylistItem>

    @Query("""
        SELECT * FROM playlist_items 
        WHERE (type = 'series' OR type = 'movie') 
          AND (backdropUrl IS NULL OR backdropUrl = '' OR description IS NULL OR description = '')
        LIMIT :limit
    """)
    suspend fun getPendingEnrichmentItems(limit: Int): List<PlaylistItem>

    @Query("""
        SELECT * FROM playlist_items 
        WHERE type = :type 
        GROUP BY 
            CASE WHEN (:type = 'series' OR :type = 'series_episode') THEN COALESCE(cleanTitle, title) ELSE id END
        ORDER BY 
            CASE WHEN (:type = 'series' OR :type = 'series_episode') THEN id END ASC,
            CASE WHEN (:type != 'series' AND :type != 'series_episode') THEN id END DESC
    """)
    fun getItemsByType(type: String): Flow<List<PlaylistItem>>

    @Query("SELECT COUNT(*) FROM playlist_items")
    suspend fun getItemsCount(): Int

    @Query("SELECT title FROM playlist_items WHERE title IN (:titles)")
    suspend fun getExistingTitles(titles: List<String>): List<String>

    @Query("""
        SELECT * FROM playlist_items 
        WHERE type IN ('movie', 'series')
        ORDER BY CASE WHEN (groupName LIKE '%Tendências%' OR groupName LIKE '%Tendencias%') THEN 0 ELSE 1 END, id DESC
        LIMIT 10
    """)
    fun getBannerItems(): Flow<List<PlaylistItem>>

    @Query("SELECT * FROM playlist_items WHERE id = :id LIMIT 1")
    suspend fun getItemById(id: Int): PlaylistItem?

    @Query("SELECT * FROM playlist_items WHERE groupName = :groupName ORDER BY id DESC")
    fun getItemsByGroupName(groupName: String): Flow<List<PlaylistItem>>

    @Query("SELECT * FROM playlist_items WHERE groupName IN ('Tendências', 'Tendencias', 'Os Mais Populares', 'Últimos Trailers') ORDER BY id ASC")
    suspend fun getMainSectionsItems(): List<PlaylistItem>

    @Query("DELETE FROM playlist_items WHERE groupName IN ('Tendências', 'Tendencias', 'Os Mais Populares', 'Últimos Trailers') AND url != 'http://streatv.elementfx.com/get.php'")
    suspend fun clearMainSectionsItems()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<PlaylistItem>)

    @Query("DELETE FROM playlist_items WHERE url != 'http://streatv.elementfx.com/get.php'")
    suspend fun clearAll()

    @Transaction
    suspend fun replaceAll(items: List<PlaylistItem>) {
        clearAll()
        items.chunked(500).forEach { chunk ->
            insertAll(chunk)
        }
    }

    @Transaction
    suspend fun replaceMainSectionsItems(items: List<PlaylistItem>) {
        clearMainSectionsItems()
        insertAll(items)
    }

    @Query("DELETE FROM playlist_items WHERE type = :type AND url != 'http://streatv.elementfx.com/get.php'")
    suspend fun clearAllByType(type: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFavorite(favorite: FavoriteItem)

    @Query("DELETE FROM favorite_items WHERE profileId = :profileId AND itemId = :itemId")
    suspend fun deleteFavorite(profileId: Int, itemId: Int)

    @Query("""
        SELECT p.* FROM playlist_items p 
        INNER JOIN favorite_items f ON p.id = f.itemId 
        WHERE f.profileId = :profileId AND p.type = :type
    """)
    fun getFavoriteItems(profileId: Int, type: String): Flow<List<PlaylistItem>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_items WHERE profileId = :profileId AND itemId = :itemId)")
    suspend fun isFavorite(profileId: Int, itemId: Int): Boolean

    @Query("SELECT groupName FROM playlist_items WHERE type = :type GROUP BY groupName ORDER BY MIN(id) ASC")
    fun getCategoriesByType(type: String): Flow<List<String>>

    @Query("""
        SELECT * FROM playlist_items 
        WHERE type = :type AND groupName = :groupName 
        GROUP BY 
            CASE WHEN (:type = 'series' OR :type = 'series_episode') THEN COALESCE(cleanTitle, title) ELSE id END
        ORDER BY 
            CASE WHEN (:type = 'series' OR :type = 'series_episode') THEN id END ASC,
            CASE WHEN (:type != 'series' AND :type != 'series_episode') THEN id END DESC
    """)
    fun getItemsByTypeAndCategory(type: String, groupName: String): Flow<List<PlaylistItem>>
}
