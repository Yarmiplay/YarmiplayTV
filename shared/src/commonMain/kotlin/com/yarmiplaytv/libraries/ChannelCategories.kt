package com.yarmiplaytv.libraries

/**
 * A 24/7 catalog is one row per category. The order is the one servers use for these names,
 * then any other name A–Z, then channels that arrived without a category.
 */
val CHANNEL_CATEGORY_ORDER: List<String> = listOf(
    "News",
    "Sports",
    "Movies",
    "Series",
    "Kids",
    "Music",
    "Reality",
    "Food",
    "Documentary",
    "Comedy",
    "Spanish",
    "Lifestyle",
    "International",
    "Live",
)

private val CHANNEL_CATEGORY_BY_KEY = CHANNEL_CATEGORY_ORDER.associateBy { it.lowercase() }

/** One horizontal row of a categorized live-channel library. */
data class ChannelCategoryRow(val title: String, val items: List<ServerLibraryItem>)

/**
 * True for the 24/7 library. News and the other live libraries stay a single list.
 * A library the server names "24/7" is the same catalog even when its id is not `always`.
 */
fun groupsLiveChannelsByCategory(libraryId: String?, libraryName: String): Boolean {
    val key = libraryId?.trim()?.lowercase().orEmpty()
    val label = libraryName.trim().lowercase()
    return key == "always" || label == "24/7"
}

/**
 * Rows for [items], or null when none of them named a category. A null result is the flat list
 * an older server still sends. Channels with no category are the last row, titled Other.
 * Order inside a row is the order the server sent.
 */
fun channelCategoryRows(items: List<ServerLibraryItem>): List<ChannelCategoryRow>? {
    if (items.none { !it.category.isNullOrBlank() }) return null
    val known = linkedMapOf<String, MutableList<ServerLibraryItem>>()
    val unknown = linkedMapOf<String, MutableList<ServerLibraryItem>>()
    val other = mutableListOf<ServerLibraryItem>()
    for (item in items) {
        val raw = item.category?.trim()?.takeIf { it.isNotEmpty() }
        when {
            raw == null || raw.equals("Other", ignoreCase = true) -> other += item
            else -> {
                val canonical = CHANNEL_CATEGORY_BY_KEY[raw.lowercase()]
                if (canonical != null) known.getOrPut(canonical) { mutableListOf() }.add(item)
                else unknown.getOrPut(raw) { mutableListOf() }.add(item)
            }
        }
    }
    return buildList {
        for (name in CHANNEL_CATEGORY_ORDER) known[name]?.let { add(ChannelCategoryRow(name, it)) }
        unknown.keys.sortedWith(String.CASE_INSENSITIVE_ORDER).forEach { name ->
            add(ChannelCategoryRow(name, unknown.getValue(name)))
        }
        if (other.isNotEmpty()) add(ChannelCategoryRow("Other", other))
    }
}

/** Test tag for a category row. Stable for the titles the server sends. */
fun categoryRowTag(title: String): String {
    val slug = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    return "library_category_$slug"
}
