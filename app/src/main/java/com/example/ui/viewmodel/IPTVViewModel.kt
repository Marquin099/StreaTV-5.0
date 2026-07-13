package com.example.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.PlaylistItem
import com.example.data.model.UserProfile
import com.example.data.model.CastMember
import com.example.data.model.Episode
import com.example.data.model.Season
import com.example.data.repository.IPTVRepository
import com.example.data.util.cleanSeriesName
import com.example.data.util.groupSeriesList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

sealed class Screen {
    object Splash : Screen()
    object Login : Screen()
    object ProfileSelection : Screen()
    object Main : Screen()
    data class Player(val item: PlaylistItem) : Screen()
    data class Detail(val item: PlaylistItem, val autoPlay: Boolean = false) : Screen()
}

sealed class SyncState {
    object Idle : SyncState()
    data class Syncing(val message: String, val progress: Float) : SyncState()
    object Success : SyncState()
    data class Error(val message: String) : SyncState()
}

class IPTVViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = IPTVRepository(application)
    private val attemptedEnrichments = java.util.Collections.synchronizedSet(mutableSetOf<Int>())

    // Screen State Machine
    private val _currentScreen = MutableStateFlow<Screen>(Screen.Splash)
    val currentScreen: StateFlow<Screen> = _currentScreen.asStateFlow()

    // Sync / Login State
    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    // Profiles Flow
    val profiles: StateFlow<List<UserProfile>> = repository.allProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedProfile = MutableStateFlow<UserProfile?>(null)
    val selectedProfile: StateFlow<UserProfile?> = _selectedProfile.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val continueWatching: StateFlow<List<PlaylistItem>> = _selectedProfile
        .flatMapLatest { profile ->
            if (profile != null) {
                repository.getContinueWatching(profile.id)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Selected Navigation Tab: "Inicio", "Canais", "Filmes", "Series"
    private val _selectedTab = MutableStateFlow("Inicio")
    val selectedTab: StateFlow<String> = _selectedTab.asStateFlow()

    // Playlist Content Flows (Filtered dynamically)
    val allItems: StateFlow<List<PlaylistItem>> = repository.allItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Search Query
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // TMDB Banner Slideshow State
    private val _bannerIndex = MutableStateFlow(0)
    val bannerIndex: StateFlow<Int> = _bannerIndex.asStateFlow()
    
    private var bannerJob: Job? = null

    // TMDB Curated Banner List (Populates dynamically from Tendências category)
    val bannerItems: StateFlow<List<PlaylistItem>> = repository.bannerItems
        .map { list ->
            val uniqueList = list.distinctBy { it.title.trim().lowercase() }
            uniqueList.forEach { item ->
                if (item.backdropUrl.isNullOrEmpty() || (item.titleLogoUrl.isNullOrEmpty() && item.logo.isNullOrEmpty())) {
                    enrichItemOnDemand(item)
                }
            }
            uniqueList
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Helper to detect live TV channels or live category groups
    private fun isLiveCategory(group: String): Boolean {
        val upper = group.uppercase()
        return upper.contains("CANAIS") ||
               upper.contains("LIVE") ||
               upper.contains("TV ") ||
               upper.contains(" TV") ||
               upper.contains("TELEVISÃO") ||
               upper.contains("TELEVISAO") ||
               upper.contains("EPG") ||
               upper.contains("NOTICIAS") ||
               upper.contains("ESPORTES") ||
               upper.contains("AO VIVO") ||
               upper.contains("NEWS") ||
               upper.contains("SPORTS") ||
               upper.contains("RADIOS") ||
               upper.contains("RÁDIOS") ||
               upper.contains("24H") ||
               upper.contains("24/7") ||
               upper.contains("TELECINE") ||
               upper.contains("HBO") ||
               upper.contains("GLOBOPLAY") ||
               upper.contains("NETFLIX") ||
               upper.contains("24 HORAS") ||
               upper.contains("CAMPEONATO") ||
               upper.contains("FUTEBOL") ||
               upper.contains("PREMIERE") ||
               upper.contains("ESPORTE") ||
               upper.contains("BRASILEIRÃO") ||
               upper.contains("BRASILEIRAO") ||
               upper.contains("COPA")
    }

    // Live Channels Flow
    val channels: StateFlow<List<PlaylistItem>> = repository.getItemsByType("live")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val groupedChannels: StateFlow<Map<String, List<PlaylistItem>>> = channels
        .map { list -> list.groupBy { it.groupName } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // Movies Flow (Only show provider's films by filtering out TMDB-specific group names and live channels/categories)
    val movies: StateFlow<List<PlaylistItem>> = repository.getItemsByType("movie")
        .map { list -> 
            list.filter { item -> 
                item.groupName !in listOf("Tendências", "Tendencias", "Os Mais Populares", "Últimos Trailers")
            } 
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val groupedMovies: StateFlow<Map<String, List<PlaylistItem>>> = movies
        .map { list -> list.groupBy { it.groupName } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // Series Flow (Only show provider's series by filtering out TMDB-specific group names and live channels/categories)
    val series: StateFlow<List<PlaylistItem>> = combine(
        repository.getItemsByType("series"),
        repository.getItemsByType("series_episode")
    ) { seriesList, episodesList ->
        val combined = seriesList + episodesList
        val filtered = combined.filter { item -> 
            item.groupName !in listOf("Tendências", "Tendencias", "Os Mais Populares", "Últimos Trailers")
        }
        groupSeriesList(filtered)
    }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val groupedSeries: StateFlow<Map<String, List<PlaylistItem>>> = series
        .map { list -> list.groupBy { it.groupName } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val filteredMovies: StateFlow<List<PlaylistItem>> = combine(movies, searchQuery) { list, query ->
        if (query.isBlank()) list else {
            list.filter { it.title.contains(query, ignoreCase = true) || it.genre?.contains(query, ignoreCase = true) == true }
        }
    }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredSeries: StateFlow<List<PlaylistItem>> = combine(series, searchQuery) { list, query ->
        if (query.isBlank()) list else {
            list.filter { it.title.contains(query, ignoreCase = true) || it.genre?.contains(query, ignoreCase = true) == true }
        }
    }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredChannels: StateFlow<List<PlaylistItem>> = combine(channels, searchQuery) { list, query ->
        if (query.isBlank()) list else {
            list.filter { it.title.contains(query, ignoreCase = true) }
        }
    }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // TMDB Sections for Home Screen (Inicio)
    val trendingItems: StateFlow<List<PlaylistItem>> = repository.trendingItemsFlow
        .map { list -> list.distinctBy { it.title.trim().lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val popularItems: StateFlow<List<PlaylistItem>> = repository.popularItemsFlow
        .map { list -> list.distinctBy { it.title.trim().lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trailerItems: StateFlow<List<PlaylistItem>> = repository.trailerItemsFlow
        .map { list -> list.distinctBy { it.title.trim().lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Dynamic Category headers based on current tab type
    @OptIn(ExperimentalCoroutinesApi::class)
    val categories: StateFlow<List<String>> = _selectedTab
        .flatMapLatest { tab ->
            if (tab == "Series") {
                combine(
                    repository.getCategoriesByType("series"),
                    repository.getCategoriesByType("series_episode")
                ) { cat1, cat2 ->
                    (cat1 + cat2).distinct().filter { category ->
                        category !in listOf("Tendências", "Tendencias", "Os Mais Populares", "Últimos Trailers")
                    }
                }
            } else {
                val type = when (tab) {
                    "Canais" -> "live"
                    "Filmes" -> "movie"
                    else -> ""
                }
                if (type.isEmpty()) {
                    flowOf(listOf("Favoritos", "Recentes", "Destaques"))
                } else {
                    repository.getCategoriesByType(type).map { list ->
                        if (tab == "Filmes") {
                            list.filter { category ->
                                category !in listOf("Tendências", "Tendencias", "Os Mais Populares", "Últimos Trailers")
                            }
                        } else {
                            list
                        }
                    }
                }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // Start background auto banner updates every 5 seconds
        startBannerTimer()
        
        // Guarantee TMDB curated VODs are populated and fetch fresh real-time TMDB content
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.populateFallbackVodsIfNeeded()
                repository.fetchRealtimeTMDBContent()
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Failed to populate and fetch TMDB content", e)
            }
        }

        // Trigger background TMDB validation/sync for curated sections on launch to get fresh logos
        viewModelScope.launch(Dispatchers.IO) {
            try {
                delay(3000)
                repository.syncMainSectionsMetadata()
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Failed to sync main sections metadata", e)
            }
        }
        
        // Auto-login verification on initialization (Splash screen handles navigation)
        viewModelScope.launch {
            try {
                delay(2500) // Beautiful cinematic duration to appreciate splash
                if (repository.hasLoggedIn()) {
                    val creds = repository.getSavedCredentials()
                    if (creds.first != null && creds.second != null) {
                        // Pre-auth success, let's load profiles
                        _currentScreen.value = Screen.ProfileSelection

                        // Safe check: if playlist items are empty, trigger automatic silent background sync
                        launch(Dispatchers.IO) {
                            try {
                                val count = repository.getItemsCount()
                                if (count == 0) {
                                    Log.d("IPTVViewModel", "Database is empty on start, initiating silent background sync")
                                    val serverUrl = repository.getSavedServerUrl()
                                    repository.loginAndDownloadPlaylist(serverUrl, creds.first!!, creds.second!!) { _, _ -> }
                                }
                            } catch (e: Exception) {
                                Log.e("IPTVViewModel", "Failed in silent background sync", e)
                            }
                        }
                    } else {
                        _currentScreen.value = Screen.Login
                    }
                } else {
                    _currentScreen.value = Screen.Login
                }
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Exception during auto-login verification", e)
                _currentScreen.value = Screen.Login
            }
        }
    }

    // Banner Autoplay management
    fun startBannerTimer(customTotal: Int = 0) {
        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            while (isActive) {
                delay(5000)
                val totalBanners = if (customTotal > 0) customTotal else bannerItems.value.size
                if (totalBanners > 0) {
                    _bannerIndex.value = (_bannerIndex.value + 1) % totalBanners
                }
            }
        }
    }

    fun nextBanner(customTotal: Int = 0) {
        val totalBanners = if (customTotal > 0) customTotal else bannerItems.value.size
        if (totalBanners > 0) {
            _bannerIndex.value = (_bannerIndex.value + 1) % totalBanners
            startBannerTimer(totalBanners) // Reset rotation clock on manual click
        }
    }

    fun prevBanner(customTotal: Int = 0) {
        val totalBanners = if (customTotal > 0) customTotal else bannerItems.value.size
        if (totalBanners > 0) {
            _bannerIndex.value = if (_bannerIndex.value - 1 < 0) totalBanners - 1 else _bannerIndex.value - 1
            startBannerTimer(totalBanners) // Reset rotation clock on manual click
        }
    }

    fun getSavedServerUrl(): String {
        return repository.getSavedServerUrl()
    }

    fun getSavedCredentials(): Pair<String?, String?> {
        return repository.getSavedCredentials()
    }

    // Login logic
    fun performLogin(serverUrl: String, username: String, password: String) {
        viewModelScope.launch {
            try {
                _syncState.value = SyncState.Syncing("Conectando ao servidor...", 0.1f)
                val success = withContext(Dispatchers.IO) {
                    repository.loginAndDownloadPlaylist(serverUrl, username, password) { msg, progress ->
                        _syncState.value = SyncState.Syncing(msg, progress)
                    }
                }
                if (success) {
                    _syncState.value = SyncState.Success
                    _currentScreen.value = Screen.ProfileSelection
                } else {
                    _syncState.value = SyncState.Error("Falha na conexão. Verifique se a URL do servidor, o usuário e a senha estão corretos e se o servidor está ativo.")
                }
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Error in performLogin", e)
                _syncState.value = SyncState.Error("Erro inesperado: ${e.localizedMessage}")
            }
        }
    }

    // Profile handling
    fun selectProfile(profile: UserProfile) {
        _selectedProfile.value = profile
        _currentScreen.value = Screen.Main
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.startBackgroundMetadataPrefetch()
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Failed starting background metadata prefetch on profile selection", e)
            }
        }
    }

    fun addNewProfile(name: String, avatarIconName: String = "avatar_default") {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Generate a beautiful, high-contrast random pastel background color for user avatars
                val colors = listOf("#E50914", "#1E3C72", "#1E824C", "#6C3483", "#D35400", "#16A085")
                val selectedColor = colors.random()
                repository.createProfile(name, selectedColor, avatarIconName)
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Error in addNewProfile", e)
            }
        }
    }

    fun removeProfile(profile: UserProfile) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.deleteProfile(profile)
                if (_selectedProfile.value?.id == profile.id) {
                    _selectedProfile.value = null
                }
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Error in removeProfile", e)
            }
        }
    }

    // Favorites Handler
    fun toggleFavorite(itemId: Int) {
        val currentProf = _selectedProfile.value ?: return
        viewModelScope.launch {
            repository.toggleFavorite(currentProf.id, itemId)
        }
    }

    var focusedCategoryIndex: Int = 0

    fun setTab(tab: String) {
        if (_selectedTab.value != tab) {
            _selectedTab.value = tab
            focusedCategoryIndex = 0
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    private var previousScreen: Screen? = null
    var mainScrollPosition: Int = 0
    var lastClickedItemId: Int? = null
    var redirectDetailOnPlayerExit: PlaylistItem? = null

    fun navigateTo(screen: Screen) {
        val current = _currentScreen.value
        if (screen != Screen.Splash && screen != Screen.Login && screen != Screen.ProfileSelection && screen != current) {
            previousScreen = current
        }
        _currentScreen.value = screen
    }

    fun navigateBack() {
        val redirectItem = redirectDetailOnPlayerExit
        if (redirectItem != null) {
            redirectDetailOnPlayerExit = null
            previousScreen = Screen.Main
            _currentScreen.value = Screen.Detail(redirectItem)
        } else {
            val prev = previousScreen
            if (prev != null) {
                _currentScreen.value = prev
                previousScreen = null
            } else {
                _currentScreen.value = Screen.Main
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            _selectedProfile.value = null
            _currentScreen.value = Screen.Login
            _syncState.value = SyncState.Idle
        }
    }

    fun triggerManualSync() {
        viewModelScope.launch {
            val creds = repository.getSavedCredentials()
            val serverUrl = repository.getSavedServerUrl()
            if (creds.first != null && creds.second != null) {
                performLogin(serverUrl, creds.first!!, creds.second!!)
            }
        }
    }

    // Async TMDB details loading when selecting/viewing details of any film/series
    fun enrichItemOnDemand(item: PlaylistItem) {
        if (!attemptedEnrichments.add(item.id)) {
            return
        }
        viewModelScope.launch {
            try {
                repository.enrichItemWithTMDB(item)
            } catch (e: Exception) {
                Log.e("IPTVViewModel", "Failed to enrich item ${item.title}", e)
            }
        }
    }

    fun saveWatchProgress(itemId: Int, position: Long, duration: Long) {
        val currentProf = _selectedProfile.value ?: return
        viewModelScope.launch {
            val item = repository.getItemById(itemId)
            if (item != null) {
                val progressPercent = if (duration > 0) position.toDouble() / duration.toDouble() else 0.0
                
                if (item.type == "movie") {
                    if (progressPercent >= 0.95) {
                        repository.deleteWatchProgress(currentProf.id, itemId)
                        return@launch
                    }
                } else if (item.type == "series" || item.type == "series_episode") {
                    val lastWatchedEp = repository.getLastWatchedEpisode(currentProf.id, itemId)
                    if (lastWatchedEp != null) {
                        val epTitle = lastWatchedEp.first
                        val pattern = Regex("""S(\d+)E(\d+)""")
                        val match = pattern.find(epTitle)
                        if (match != null) {
                            val (sStr, eStr) = match.destructured
                            val currentSeasonNum = sStr.toIntOrNull() ?: 1
                            val currentEpisodeNum = eStr.toIntOrNull() ?: 1
                            
                            var seasons = repository.getRealSeasonsFromTMDB(item)
                            if (seasons.isEmpty()) {
                                seasons = getMockSeasonsForVerification(item)
                            }
                            
                            val totalSeasons = seasons.size
                            val lastSeason = seasons.lastOrNull()
                            val totalEpisodesInLastSeason = lastSeason?.episodes?.size ?: 1
                            
                            if (currentSeasonNum >= totalSeasons && currentEpisodeNum >= totalEpisodesInLastSeason) {
                                if (progressPercent >= 0.95) {
                                    repository.deleteWatchProgress(currentProf.id, itemId)
                                    return@launch
                                }
                            }
                        }
                    }
                }
            }
            repository.saveWatchProgress(currentProf.id, itemId, position, duration)
        }
    }

    private fun getMockSeasonsForVerification(item: PlaylistItem): List<Season> {
        val titleLower = item.title.lowercase()
        return when {
            titleLower.contains("dragão") || titleLower.contains("dragon") -> listOf(
                Season(name = "Temporada 1", episodes = List(5) { Episode("", "", "", "") }),
                Season(name = "Temporada 2", episodes = List(5) { Episode("", "", "", "") })
            )
            titleLower.contains("pradaria") -> listOf(
                Season(name = "Temporada 1", episodes = List(3) { Episode("", "", "", "") })
            )
            else -> {
                val totalSeasons = if (item.id % 2 == 0) 3 else 2
                List(totalSeasons) { sIdx ->
                    val totalEp = 4 + (item.id % 3)
                    Season(
                        name = "Temporada ${sIdx + 1}",
                        episodes = List(totalEp) { Episode("", "", "", "") }
                    )
                }
            }
        }
    }

    suspend fun getWatchProgress(itemId: Int): com.example.data.model.WatchHistory? {
        val currentProf = _selectedProfile.value ?: return null
        return repository.getWatchProgress(currentProf.id, itemId)
    }

    fun deleteWatchProgress(itemId: Int) {
        val currentProf = _selectedProfile.value ?: return
        viewModelScope.launch {
            repository.deleteWatchProgress(currentProf.id, itemId)
        }
    }

    fun saveLastWatchedEpisode(seriesId: Int, episodeTitle: String, playUrl: String) {
        val currentProf = _selectedProfile.value ?: return
        viewModelScope.launch {
            repository.saveLastWatchedEpisode(currentProf.id, seriesId, episodeTitle, playUrl)
        }
    }

    suspend fun getLastWatchedEpisode(seriesId: Int): Pair<String, String>? {
        val currentProf = _selectedProfile.value ?: return null
        return repository.getLastWatchedEpisode(currentProf.id, seriesId)
    }

    // Helper to fetch favorite items of active profile
    fun getFavoritesFlow(type: String): Flow<List<PlaylistItem>> {
        val currentProf = _selectedProfile.value ?: return flowOf(emptyList())
        return repository.getFavorites(currentProf.id, type)
            .flowOn(Dispatchers.IO)
    }

    // Get specific category items dynamically filtered and grouped for Series
    fun getCategoryItems(type: String, categoryName: String): Flow<List<PlaylistItem>> {
        if (type == "series") {
            return combine(
                repository.getItemsByTypeAndCategory("series", categoryName),
                repository.getItemsByTypeAndCategory("series_episode", categoryName)
            ) { seriesList, episodesList ->
                val combined = seriesList + episodesList
                groupSeriesList(combined)
            }
            .flowOn(Dispatchers.IO)
        } else {
            return repository.getItemsByTypeAndCategory(type, categoryName)
                .flowOn(Dispatchers.IO)
        }
    }

    suspend fun getRealCast(item: PlaylistItem): List<CastMember> {
        return repository.getRealCastFromTMDB(item)
    }

    suspend fun getRealSeasons(item: PlaylistItem): List<Season> {
        return repository.getRealSeasonsFromTMDB(item)
    }

    suspend fun findRealEpisodeItem(seriesTitle: String, seasonName: String, episodeIndex: Int, episodeTitle: String): PlaylistItem? {
        return repository.findRealEpisodeItem(seriesTitle, seasonName, episodeIndex, episodeTitle)
    }

    suspend fun verifyAndGetRealPlaylistItem(item: PlaylistItem): PlaylistItem? {
        return repository.verifyAndGetRealPlaylistItem(item)
    }
}
