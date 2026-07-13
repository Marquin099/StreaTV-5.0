package com.example.data.util

import com.example.data.model.PlaylistItem

val bracketsAndTagsRegex = listOf(
    Regex("\\[.*?\\]"),
    Regex("\\(.*?\\)")
)

val qualityAndFlagsRegex = listOf(
    Regex("(?i)\\b1080p\\b"), Regex("(?i)\\b720p\\b"), Regex("(?i)\\b2160p\\b"), Regex("(?i)\\b4k\\b"), Regex("(?i)\\bfhd\\b"), Regex("(?i)\\bhd\\b"), Regex("(?i)\\bsd\\b"), Regex("(?i)\\buhd\\b"),
    Regex("(?i)\\bdublado\\b"), Regex("(?i)\\blegendado\\b"), Regex("(?i)\\bdual\\b"), Regex("(?i)\\baudio\\b"), Regex("(?i)\\bh264\\b"), Regex("(?i)\\bh265\\b"), Regex("(?i)\\bhevc\\b"), Regex("(?i)\\bx264\\b")
)

val seasonEpPatternsRegex = listOf(
    Regex("(?i)s\\d{1,2}\\s?e\\d{1,2}"),        // s01e01, s01 e01
    Regex("(?i)\\d{1,2}x\\d{1,2}"),             // 1x01
    Regex("(?i)\\be\\d{1,2}\\b"),               // e01, e1 (as isolated word)
    Regex("(?i)temporada\\s?\\d{1,2}"),         // temporada 1, temporada01
    Regex("(?i)\\bep\\s?\\d{1,2}\\b"),          // ep 01, ep 1
    Regex("(?i)\\bepisódio\\s?\\d{1,2}\\b"),    // episódio 1
    Regex("(?i)\\bepisodio\\s?\\d{1,2}\\b"),    // episodio 1
    Regex("(?i)\\bep\\d{1,2}\\b"),              // ep01, ep1
    Regex("(?i)\\bcapítulo\\s?\\d+"),           // capítulo 1
    Regex("(?i)\\bcapitulo\\s?\\d+"),           // capitulo 1
    Regex("(?i)\\bcap\\.?\\s?\\d+"),            // cap. 1, cap 1
    Regex("(?i)\\bpart\\s?\\d+"),               // part 1
    Regex("(?i)\\bparte\\s?\\d+"),              // parte 1
    Regex("(?i)\\b\\d+\\s?ª\\s?temporada"),     // 1ª temporada
    Regex("(?i)\\b\\d+\\s?ª\\s?temp"),          // 1ª temp
    Regex("(?i)\\btemp\\.?\\s?\\d+"),           // temp. 1, temp 1
    Regex("(?i)\\bep\\.?\\s?\\d+"),             // ep. 1, ep 1
    Regex("(?i)\\bepisódio\\s?\\d+"),           // episódio 1
    Regex("(?i)\\bepisodio\\s?\\d+"),           // episodio 1
    Regex("(?i)\\s*-\\s*\\d+$"),                // - 01 at the end
    Regex("\\s+\\d+$")                          // trailing space and digit(s) (episode number)
)

val multipleSpacesRegex = Regex("\\s+")
val trailingHyphenSpaceRegex = Regex(" - $")
val trailingHyphenRegex = Regex("-$")
val trailingColonSpaceRegex = Regex(" :$")
val trailingColonRegex = Regex(":$")
val trailingDotRegex = Regex("\\.$")

fun PlaylistItem.cleanSeriesName(): String {
    var clean = title
    // Remove tags like [DUBLADO], (720p), etc.
    for (regex in bracketsAndTagsRegex) {
        clean = clean.replace(regex, "")
    }
    
    // Remove quality and flags
    for (regex in qualityAndFlagsRegex) {
        clean = clean.replace(regex, "")
    }
    
    clean = clean.trim()

    // Robust Regex to match and remove episode/season patterns and anything after them
    // This is extremely aggressive and cleans up "S01E01", "S1E1", "S01 E01", "S01 - E01", "Temporada XX", "Temp XX", "Episódio XX", "Ep XX", "Capítulo XX", etc.
    val patternsToTruncate = listOf(
        Regex("(?i)\\s*[-–—:|•·/]*\\s*\\b(s\\d{1,2}\\s?e\\d{1,2}|s\\d{1,2}\\s?-\\s?e\\d{1,2}|s\\d{1,2}\\b|e\\d{1,2}\\b|\\d{1,2}x\\d{1,2})\\b.*"),
        Regex("(?i)\\s*[-–—:|•·/]*\\s*\\b(temporada|temp|season|capítulo|capitulo|cap|episódio|episodio|ep)\\s*\\.?\\s*\\d+.*"),
        Regex("(?i)\\s*[-–—:|•·/]*\\s*\\bpart\\s*\\d+.*"),
        Regex("(?i)\\s*[-–—:|•·/]*\\s*\\bparte\\s*\\d+.*"),
        Regex("(?i)\\s*[-–—:|•·/]*\\s*\\d+\\s*ª\\s*(temporada|temp).*"),
        Regex("(?i)\\s*-\\s*\\d+\\s*$"),
        Regex("\\s+\\d+\\s*$")
    )

    // Find the earliest match of any truncate pattern and truncate everything after it
    var earliestMatchIndex = -1
    for (regex in patternsToTruncate) {
        val matchResult = regex.find(clean)
        if (matchResult != null) {
            val index = matchResult.range.first
            if (earliestMatchIndex == -1 || index < earliestMatchIndex) {
                earliestMatchIndex = index
            }
        }
    }

    if (earliestMatchIndex != -1) {
        clean = clean.substring(0, earliestMatchIndex).trim()
    } else {
        // Fallback: remove matches using replacement
        for (regex in seasonEpPatternsRegex) {
            clean = clean.replace(regex, "")
            clean = clean.trim()
        }
    }

    // Clean remaining trailing junk like trailing hyphens, colons, dots, brackets, or special characters
    val trailingJunk = Regex("(?i)\\s*[-–—:|•·/.,_+\\s]*$")
    clean = clean.replace(trailingJunk, "").trim()
    clean = clean.replace(multipleSpacesRegex, " ").trim()
    
    return if (clean.isBlank() || clean.length < 2) title else clean
}

fun groupSeriesList(list: List<PlaylistItem>): List<PlaylistItem> {
    if (list.isEmpty()) return emptyList()
    
    // Efficiently clean and group series in a single pass using a LinkedHashMap to preserve order of first appearance.
    // This is O(N) instead of O(N^2) or sorting multiple times.
    val groupedMap = java.util.LinkedHashMap<String, PlaylistItem>()
    for (item in list) {
        val cleanedTitle = item.cleanTitle ?: item.cleanSeriesName()
        val key = item.groupName + ":::" + cleanedTitle.trim().lowercase()
        if (!groupedMap.containsKey(key)) {
            groupedMap[key] = item.copy(title = cleanedTitle, cleanTitle = cleanedTitle)
        }
    }
    
    val result = ArrayList(groupedMap.values)
    
    // Only perform advanced prefix-based deduplication if the list is reasonably small (< 800 items).
    // For giant playlists, prefix comparison would cause O(N^2) lag and UI freeze.
    if (result.size < 800) {
        class SearchItem(
            val item: PlaylistItem,
            val lowerTitleTrimmed: String
        )
        val finalResult = ArrayList<SearchItem>()
        val sortedByLength = result.sortedBy { it.title.length }
        for (item in sortedByLength) {
            val itemLower = item.title.lowercase().trim()
            val hasPrefix = finalResult.any { existing ->
                existing.item.groupName == item.groupName && (
                    itemLower.startsWith(existing.lowerTitleTrimmed + " -") ||
                    itemLower.startsWith(existing.lowerTitleTrimmed + " :") ||
                    itemLower.startsWith(existing.lowerTitleTrimmed + " ")
                )
            }
            if (!hasPrefix) {
                finalResult.add(SearchItem(item, itemLower))
            }
        }
        
        // Restore original order
        val orderMap = result.mapIndexed { idx, item -> item to idx }.toMap()
        return finalResult.map { it.item }.sortedBy { orderMap[it] ?: 999999 }
    }
    
    return result
}
