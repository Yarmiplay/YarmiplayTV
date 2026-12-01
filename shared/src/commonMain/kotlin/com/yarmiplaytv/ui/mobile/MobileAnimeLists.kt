package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.shared.ANIME_LISTS_DISCLAIMER
import com.yarmiplaytv.ui.shared.HomeCard as HomeCardModel
import com.yarmiplaytv.ui.shared.animeListCards
import com.yarmiplaytv.ui.theme.AppColors

/** MyAnimeList and AniList, from Home's Anime lists card: each says how it stands and opens its list or sign-in. */
@Composable
fun MobileAnimeListsScreen(container: AppContainer, nav: Navigator) {
    val cards = animeListCards(container, nav, tv = false)
    Column(Modifier.fillMaxSize()) {
        MobileTopBar("Anime lists", nav)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = HomeCardSidePadding, end = HomeCardSidePadding, top = 4.dp, bottom = 24.dp).testTag("anime_lists"),
            verticalArrangement = Arrangement.spacedBy(HomeCardGap),
        ) {
            Text(
                "Sign in to one or both. Each list you're signed in to follows what you watch, on your own or in a room.",
                color = AppColors.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            SideBySide(*cards.map<HomeCardModel, @Composable (Modifier) -> Unit> { card ->
                { m ->
                    HomeCard(card.icon, card.title, card.detail, card.onClick, m.testTag(card.kind.tag)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            card.dot?.let {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(it))
                                Spacer(Modifier.width(8.dp))
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AppColors.TextDim)
                        }
                    }
                }
            }.toTypedArray(), equalHeight = true)
            Text(
                ANIME_LISTS_DISCLAIMER,
                color = AppColors.TextDim,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * [sections] one under the other, or side by side in equal columns once the window is wide enough for them
 * ([MinSideBySideWidth] each). [equalHeight] stretches side-by-side ones to the tallest.
 */
@Composable
internal fun SideBySide(vararg sections: @Composable (Modifier) -> Unit, equalHeight: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (sections.size > 1 && maxWidth >= MinSideBySideWidth * sections.size) {
            Row(
                if (equalHeight) Modifier.fillMaxWidth().height(IntrinsicSize.Min) else Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HomeCardGap),
            ) {
                sections.forEach { it(Modifier.weight(1f).then(if (equalHeight) Modifier.fillMaxHeight() else Modifier)) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(HomeCardGap)) {
                sections.forEach { it(Modifier.fillMaxWidth()) }
            }
        }
    }
}

private val MinSideBySideWidth = 340.dp
