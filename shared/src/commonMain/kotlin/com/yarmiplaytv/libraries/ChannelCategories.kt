package com.yarmiplaytv.libraries

/**
 * One vertical section of a categorized live-channel library: a header, then that category's channels.
 * [title] is the spelling the server sent first. Channels inside keep the server's order.
 */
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
 * Sections for [items], or null when none of them named a category. A null result is the flat list
 * an older server still sends. Sections follow the order the categories first appear in [items]
 * (the order the server already sorted), and channels with no category are the last section, titled Other.
 * The same name with different capitalization stays one section, under the first spelling.
 */
fun channelCategoryRows(items: List<ServerLibraryItem>): List<ChannelCategoryRow>? {
    if (items.none { !it.category.isNullOrBlank() }) return null
    val groups = linkedMapOf<String, MutableList<ServerLibraryItem>>()
    val titles = linkedMapOf<String, String>()
    val other = mutableListOf<ServerLibraryItem>()
    for (item in items) {
        val raw = item.category?.trim()?.takeIf { it.isNotEmpty() }
        when {
            raw == null || raw.equals("Other", ignoreCase = true) -> other += item
            else -> {
                val key = raw.lowercase()
                titles.putIfAbsent(key, raw)
                groups.getOrPut(key) { mutableListOf() }.add(item)
            }
        }
    }
    return buildList {
        for ((key, list) in groups) add(ChannelCategoryRow(titles.getValue(key), list))
        if (other.isNotEmpty()) add(ChannelCategoryRow("Other", other))
    }
}

/** Test tag for a category section. Stable for the titles the server sends. */
fun categoryRowTag(title: String): String {
    val slug = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    return "library_category_$slug"
}
