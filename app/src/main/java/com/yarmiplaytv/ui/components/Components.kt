package com.yarmiplaytv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.yarmiplaytv.sync.FeedMessage
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.LocalSurfaceInk
import com.yarmiplaytv.ui.theme.SurfaceInk
import com.yarmiplaytv.ui.theme.onVideoLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

val CardShape = RoundedCornerShape(12.dp)

@Composable
fun focusBorder() = ClickableSurfaceDefaults.border(
    focusedBorder = Border(
        BorderStroke(if (AppColors.lilacChrome) 5.dp else 3.dp, AppColors.Focus),
        shape = CardShape,
        inset = if (AppColors.lilacChrome) 3.dp else 0.dp,
    ),
)

@Composable
fun cardColors(container: Color = AppColors.Surface) = ClickableSurfaceDefaults.colors(
    containerColor = container,
    contentColor = if (container == AppColors.Surface) AppColors.OnSurface else AppColors.Text,
    focusedContainerColor = AppColors.SurfaceHigh,
    focusedContentColor = AppColors.Text,
    pressedContainerColor = AppColors.SurfaceHigh,
)

/** Focusable rounded tile used for most interactive elements. */
@Composable
fun TvTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    container: Color = AppColors.Surface,
    focusedScale: Float = 1.04f,
    content: @Composable BoxScope.() -> Unit,
) {
    // Focus lifts the tile onto SurfaceHigh, whose text is the page colour. Unfocused, a Surface tile uses the card ink.
    var focused by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalSurfaceInk provides (container == AppColors.Surface && !focused)) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            enabled = enabled,
            modifier = modifier.onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(CardShape),
            colors = cardColors(container),
            scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
            border = focusBorder(),
        ) { content() }
    }
}

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    tint: Color? = null,
    /** The background while not focused; focused, it's always the opaque tile with the accent border. */
    container: Color = if (primary) AppColors.Accent.copy(alpha = 0.25f) else AppColors.SurfaceHigh,
    /** Keeps the label on one line. A button that is narrower than its label ends with an ellipsis. */
    singleLine: Boolean = false,
    /** A second line under the label, e.g. the Syncplay server of a saved room. */
    subtitle: String? = null,
) {
    TvTile(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        container = container,
        focusedScale = 1.06f,
    ) {
        // Center in the tile so fillMaxHeight() (e.g. next to a TvTextField) keeps label/icon mid-row.
        Row(
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = tint ?: LocalContentColor.current, modifier = Modifier.size(24.dp))
            Column {
                Text(
                    text,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) AppColors.Text else AppColors.TextDim,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    softWrap = !singleLine,
                    overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = AppColors.TextDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun CompactActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    tint: Color? = null,
) {
    TvTile(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        container = if (primary) AppColors.Accent.copy(alpha = 0.25f) else AppColors.SurfaceHigh,
        focusedScale = 1.05f,
    ) {
        Row(
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = tint ?: LocalContentColor.current, modifier = Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = if (enabled) AppColors.Text else AppColors.TextDim)
        }
    }
}

@Composable
fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = AppColors.Text, enabled: Boolean = true) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(48.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = AppColors.Accent,
            contentColor = tint,
            focusedContentColor = AppColors.OnAccent,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.align(Alignment.Center).size(26.dp))
    }
}

/**
 * [IconAction] with [label] in small type under it while Labels under icons is on (Settings > Appearance), for rows
 * of icon-only buttons like the player bar and the menu tabs. [onVideo] gives the label the clocks' shadow. Off, it's
 * just the [IconAction]. The focus ring and growth stay on the icon, so moving along a row looks the same either way.
 */
@Composable
fun LabeledIconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = AppColors.Text,
    enabled: Boolean = true,
    label: String = description,
    onVideo: Boolean = false,
) {
    if (!com.yarmiplaytv.ui.theme.LocalIconLabels.current) {
        IconAction(icon, description, onClick, modifier, tint, enabled)
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconAction(icon, description, onClick, modifier, tint, enabled)
        IconLabel(label, tint.copy(alpha = if (enabled) 1f else 0.4f), onVideo)
    }
}

/** The small one-line name under a labelled icon on TV. */
@Composable
fun IconLabel(label: String, color: Color, onVideo: Boolean = false) {
    Text(
        label,
        color = color,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(top = 2.dp)
            .widthIn(max = 96.dp)
            .then(if (onVideo) Modifier.onVideoLabel() else Modifier),
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = AppColors.TextDim,
        modifier = modifier.padding(vertical = 8.dp),
    )
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    val lilacAccentChip = AppColors.lilacChrome && color == AppColors.Accent
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (lilacAccentChip) AppColors.Selected else color.copy(alpha = 0.18f))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            color = if (lilacAccentChip) AppColors.Text else color,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@Composable
fun Dot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(10.dp).clip(CircleShape).background(color))
}

/**
 * D-pad friendly text field: navigating onto it does not pop up the keyboard; pressing OK does.
 *
 * [trailing] sits beside the input tile (not the label), matching its height — use for a Search
 * button so [Alignment.CenterVertically] against the whole labeled column does not lift the control.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    onSubmit: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    var editing by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val tileFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(editing) {
        if (editing) {
            fieldFocus.requestFocus()
            keyboard?.show()
        }
    }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = AppColors.TextDim, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (trailing != null) Modifier.height(IntrinsicSize.Min) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvTile(
                onClick = { editing = true },
                modifier = Modifier
                    .then(if (trailing != null) Modifier.weight(1f).fillMaxHeight() else Modifier.fillMaxWidth())
                    .focusRequester(tileFocus),
                container = AppColors.SurfaceHigh,
                focusedScale = 1.02f,
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    if (value.isEmpty() && !editing) {
                        Text(placeholder, color = AppColors.TextDim, fontSize = 20.sp)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(color = AppColors.Text, fontSize = 20.sp),
                        cursorBrush = SolidColor(AppColors.Accent),
                        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (password) KeyboardType.Password else keyboardType,
                            imeAction = if (onSubmit != null) ImeAction.Go else ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { editing = false; keyboard?.hide(); tileFocus.requestFocus() },
                            onGo = { editing = false; keyboard?.hide(); tileFocus.requestFocus(); onSubmit?.invoke() },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(fieldFocus)
                            .focusProperties { canFocus = editing }
                            .onFocusChanged { if (!it.isFocused && editing) editing = false },
                    )
                }
            }
            trailing?.invoke(this)
        }
    }
}

/** Two-state row used in settings. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = null) {
    TvTile(onClick = onToggle, modifier = modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim)
            }
            Spacer(Modifier.width(16.dp))
            SwitchPill(checked)
        }
    }
}

/**
 * On or Off, drawn as a switch (a knob at the end it's set to) so it reads as something OK flips, not a button of its
 * own; the word stays inside for anyone who'd rather read it.
 */
@Composable
fun SwitchPill(checked: Boolean, modifier: Modifier = Modifier) {
    val color = if (checked) AppColors.Ready else AppColors.TextDim
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = if (checked) 0.25f else 0.16f))
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val knob = @Composable { Box(Modifier.size(18.dp).clip(CircleShape).background(color)) }
        val word = @Composable {
            Text(if (checked) "On" else "Off", color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
        }
        if (checked) { word(); knob() } else { knob(); word() }
    }
}

@Composable
fun ValueRow(title: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, valueColor: Color = AppColors.Accent) {
    TvTile(onClick = onClick, modifier = modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim)
            }
            // No value, no pill (e.g. the themes not chosen).
            if (value.isNotEmpty()) {
                Spacer(Modifier.width(16.dp))
                Pill(value, valueColor)
            }
        }
    }
}

/** Poster/thumbnail card with a title underneath. */
@Composable
fun PosterCard(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    aspectRatio: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholderIcon: ImageVector? = null,
    badge: String? = null,
    /** Colour of [badge]. Watched stays the accent; LIVE uses the warning colour. */
    badgeColor: Color = AppColors.Accent,
    chip: String? = null,
    /** Channel avatars are round. Posters stay a rounded rectangle. */
    circular: Boolean = false,
    /** At most this many lines of the title and of the subtitle; the rest is cut off with an ellipsis. */
    titleLines: Int = 1,
    subtitleLines: Int = 1,
) {
    val shape = if (circular) CircleShape else CardShape
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspectRatio)) {
            Surface(
                onClick = onClick,
                modifier = Modifier.fillMaxSize(),
                shape = ClickableSurfaceDefaults.shape(shape),
                colors = cardColors(AppColors.SurfaceHigh),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = Border(BorderStroke(3.dp, AppColors.Accent), shape = shape),
                ),
            ) {
                if (placeholderIcon != null) {
                    Icon(placeholderIcon, contentDescription = null, tint = AppColors.TextDim, modifier = Modifier.align(Alignment.Center).size(48.dp))
                }
                if (imageUrl != null) {
                    AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            // Outside the shaped surface, so a round avatar does not cut the badge off.
            if (chip != null) {
                Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) { Pill(chip, AppColors.Accent) }
            }
            if (badge != null) {
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { Pill(badge, badgeColor) }
            }
        }
        Text(title, color = AppColors.Text, style = MaterialTheme.typography.titleSmall, maxLines = titleLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp))
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim, maxLines = subtitleLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp))
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = SurfaceDefaults.colors(containerColor = AppColors.Surface.copy(alpha = 0.96f), contentColor = AppColors.OnSurface),
    ) { SurfaceInk { content() } }
}

/** Transient notifications (chat, joins, pauses) stacked in a corner. */
@Composable
fun ToastHost(toasts: Flow<FeedMessage>, modifier: Modifier = Modifier) {
    val visible = remember { mutableStateListOf<FeedMessage>() }
    LaunchedEffect(toasts) {
        toasts.collect { msg ->
            visible.add(msg)
            while (visible.size > 4) visible.removeAt(0)
        }
    }
    LaunchedEffect(visible.size) {
        val first = visible.firstOrNull()
        if (first != null) {
            val duration = if (first.text.contains("jumped")) 2000L else 5000L
            delay(duration)
            if (visible.isNotEmpty()) visible.removeAt(0)
        }
    }
    Column(modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        visible.forEach { msg ->
            AnimatedVisibility(visible = true, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppColors.Surface.copy(alpha = 0.92f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (msg.from != null) {
                        Text("${msg.from}: ", color = AppColors.Accent, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                    }
                    Text(msg.text, color = if (msg.isError) AppColors.Error else AppColors.OnSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = AppColors.TextDim)
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
