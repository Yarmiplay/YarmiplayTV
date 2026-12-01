package com.yarmiplaytv.ui.mal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.ui.home.StatusTile
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.shared.ANIME_LISTS_DISCLAIMER
import com.yarmiplaytv.ui.shared.animeListCards
import com.yarmiplaytv.ui.theme.AppColors

/** MyAnimeList and AniList side by side, from Home's Anime lists tile: each opens its list, or sign-in. */
@Composable
fun AnimeListsScreen(container: AppContainer, nav: Navigator) {
    val cards = animeListCards(container, nav, tv = true)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 96.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Anime lists", style = MaterialTheme.typography.headlineMedium)
            Text("Sign in to one or both. Each list you're signed in to follows what you watch, on your own or in a room.", color = AppColors.TextDim)
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            cards.forEachIndexed { i, card ->
                StatusTile(
                    card.icon, card.title, card.detail, card.dot,
                    Modifier.weight(1f).fillMaxHeight().testTag(card.kind.tag).then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier),
                    onClick = card.onClick,
                )
            }
        }
        Text(ANIME_LISTS_DISCLAIMER, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
    }
}
