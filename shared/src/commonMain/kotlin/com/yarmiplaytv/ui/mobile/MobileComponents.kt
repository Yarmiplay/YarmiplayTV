package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.LocalClassicChrome
import com.yarmiplaytv.ui.theme.LocalClassicDark
import com.yarmiplaytv.ui.theme.SurfaceInk

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = AppColors.TextDim, modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
/**
 * A home screen card: what it is and how it stands, all of it shown (the text wraps rather than being cut off). [dot]
 * is green for connected or signed in; null leaves it out, for a card that isn't set up yet (its text says so).
 */
fun StatusCard(icon: ImageVector, title: String, detail: String, dot: Color?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    HomeCard(icon, title, detail, onClick, modifier) {
        if (dot != null) Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
    }
}

/**
 * Home's card look, for any list of things to open (Home's cards, the Settings categories and their menu rows): a
 * rounded card on the theme's lighter surface, [icon] in the accent colour when there is one, [title] and [detail],
 * and [trailing] at the end (a status dot, an arrow). Put them [HomeCardGap] apart, [HomeCardSidePadding] from the edges.
 */
@Composable
fun HomeCard(
    icon: ImageVector?,
    title: String,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = AppColors.Accent,
    titleColor: Color = Color.Unspecified,
    trailing: @Composable () -> Unit = {},
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = AppColors.Surface, contentColor = AppColors.OnSurface),
        shape = RoundedCornerShape(16.dp),
    ) {
        // Fills the card when a grid row makes it taller than its text, with the text in the middle.
        SurfaceInk {
        Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor)
                if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim)
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
        }
    }
}

/** The space between [HomeCard]s, and between them and the screen's sides. */
val HomeCardGap = 10.dp
val HomeCardSidePadding = 16.dp

/** Search, moved out of the section tabs and into the top bar beside Exit. Opens the same search screen. */
@Composable
fun TopSearchButton(onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = AppColors.TextDim) {
    IconButton(
        onClick = onClick,
        modifier = modifier.pointerHoverIcon(PointerIcon.Hand).testTag("top_search"),
    ) {
        Icon(Icons.Filled.Search, contentDescription = "Search", tint = tint)
    }
}

@Composable
fun PosterTile(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    aspectRatio: Float,
    placeholder: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    /** LIVE uses the warning colour. Other badges sit on the scrim, like Watched. */
    badgeLive: Boolean = false,
    chip: String? = null,
    /** Channel avatars are round. Posters stay a rounded rectangle. */
    circular: Boolean = false,
    /** At most this many lines of the title and of the subtitle; the rest is cut off with an ellipsis. */
    titleLines: Int = 2,
    subtitleLines: Int = 1,
) {
    val shape = if (circular) CircleShape else RoundedCornerShape(12.dp)
    Column(modifier.clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspectRatio)) {
            Box(
                Modifier.fillMaxSize().clip(shape).background(AppColors.SurfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(placeholder, contentDescription = null, tint = AppColors.TextDim, modifier = Modifier.size(36.dp))
                if (imageUrl != null) {
                    AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            // Drawn outside the clip so a round avatar does not cut the badge off.
            if (chip != null) {
                Text(
                    chip,
                    color = AppColors.Accent,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(AppColors.Scrim).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (badge != null) {
                Text(
                    badge,
                    color = if (badgeLive) Color.White else AppColors.Text,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(if (badgeLive) AppColors.Error else AppColors.Scrim).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Text(title, color = AppColors.Text, style = MaterialTheme.typography.bodyMedium, maxLines = titleLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim, maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * An entry in a side list of sections, like the Settings categories on wide windows and the desktop's sections: the
 * chosen one on a lighter background with its icon in the accent colour.
 */
@Composable
fun SideNavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, null) },
        selected = selected,
        onClick = onClick,
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = when {
                LocalClassicDark.current -> Color(0xFF2A82DA)
                LocalClassicChrome.current -> Color(0xFFD0E5FF)
                else -> AppColors.SurfaceHigh
            },
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = when {
                LocalClassicDark.current -> Color(0xFF232323)
                LocalClassicChrome.current -> Color.Black
                else -> AppColors.Accent
            },
            selectedTextColor = when {
                LocalClassicDark.current -> Color(0xFF232323)
                LocalClassicChrome.current -> Color.Black
                else -> AppColors.Text
            },
        ),
        modifier = modifier.padding(vertical = 2.dp),
    )
}

/** Room tab / menus: text Ready chip (player bars use [ReadyIconButton] instead). */
@Composable
fun ReadyChip(ready: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(
        selected = ready,
        onClick = onClick,
        label = { Text(if (ready) "Ready" else "Not ready") },
        leadingIcon = {
            Icon(
                if (ready) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (ready) AppColors.Ready else AppColors.NotReady,
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = AppColors.SurfaceHigh.copy(alpha = 0.6f),
            selectedContainerColor = AppColors.Ready.copy(alpha = 0.18f),
            labelColor = AppColors.Text,
            selectedLabelColor = AppColors.Text,
        ),
        modifier = modifier,
    )
}

/**
 * Player-bar Ready: filled green check when ready, outlined/dimmed when not.
 * 48dp touch target to match Mic and other player icons. [labeled] puts Ready / Not ready under the icon
 * (desktop, while Labels under icons is on).
 */
@Composable
fun ReadyIconButton(
    ready: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.testTag("player_ready"),
    onVideo: Boolean = false,
    labeled: Boolean = false,
) {
    val tint = when {
        ready -> AppColors.Ready
        onVideo -> Color.White.copy(alpha = 0.72f)
        else -> AppColors.NotReady
    }
    val description = com.yarmiplaytv.voice.readyControlDescription(ready)
    if (labeled) {
        LabeledIconButton(
            if (ready) Icons.Filled.CheckCircle else Icons.Filled.CheckCircleOutline,
            description,
            onClick,
            modifier,
            tint = tint,
            onVideo = onVideo,
            shortLabel = if (ready) "Ready" else "Not ready",
        )
        return
    }
    IconButton(onClick, modifier.requiredSize(48.dp)) {
        Icon(
            if (ready) Icons.Filled.CheckCircle else Icons.Filled.CheckCircleOutline,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = AppColors.TextDim, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun FormColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}
