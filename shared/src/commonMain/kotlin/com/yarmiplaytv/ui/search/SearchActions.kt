package com.yarmiplaytv.ui.search

import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.LibraryActionResult
import com.yarmiplaytv.libraries.ServerLibraryActions
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.libraries.ServerLibraryOrigin
import com.yarmiplaytv.search.SearchHit
import com.yarmiplaytv.search.opensFolder
import com.yarmiplaytv.ui.browse.openItem
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Opens or plays [hit] the way that source usually does. A room-file pick uses the same resolve path as a media server. */
fun openSearchHit(
    scope: CoroutineScope,
    container: AppContainer,
    nav: Navigator,
    hit: SearchHit,
    pickFor: String?,
) {
    when (hit) {
        is SearchHit.Media -> {
            if (pickFor != null && hit.item.isPlayable) {
                container.playlist.resolveManually(hit.item)
                nav.back()
            } else {
                openItem(container, nav, hit.item)
            }
        }
        is SearchHit.Device -> openLocal(container, nav, hit.file.uri, pickFor)
        is SearchHit.Network -> openLocal(container, nav, hit.uri, pickFor)
        is SearchHit.Library -> {
            if (hit.opensFolder()) {
                nav.push(
                    Screen.ServerLibraries(
                        libraryId = hit.libraryId,
                        libraryName = hit.item.title.ifBlank { hit.libraryName },
                        parentId = hit.item.id,
                        searchable = hit.searchable,
                        style = hit.style,
                        audioOnly = hit.audioOnly || hit.item.audioOnly,
                        searchPlaceholder = hit.searchPlaceholder,
                    ),
                )
            } else {
                if (pickFor != null) nav.back()
                scope.launch { playLibraryHit(container, hit) }
            }
        }
    }
}

private fun openLocal(container: AppContainer, nav: Navigator, uri: String, pickFor: String?) {
    if (pickFor != null) {
        container.playlist.resolveManuallyLocal(uri)
        nav.back()
    } else {
        container.playlist.playLocal(uri, inRoom = false)
    }
}

private suspend fun playLibraryHit(container: AppContainer, hit: SearchHit.Library) {
    val actions = ServerLibraryActions(ServerLibraryClient({ container.sync.session.value }))
    when (val result = actions.play(hit.libraryId, hit.item.id)) {
        is LibraryActionResult.Ready -> {
            container.serverLibraryEpisodes.remember(
                result.name,
                ServerLibraryOrigin(hit.libraryId, null, hit.item.id),
            )
            container.playlist.playServerLibraryFile(
                hit.item.title,
                result.name,
                result.relayId,
                result.sizeBytes,
                hit.item.imageUrl ?: hit.item.liveImageUrl,
                hit.audioOnly || hit.item.audioOnly,
            )
        }
        is LibraryActionResult.Failed -> container.sync.postLocal(result.message, isError = true)
        LibraryActionResult.Added -> Unit
    }
}
