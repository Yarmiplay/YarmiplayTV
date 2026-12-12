package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.yarmiplaytv.ui.theme.LocalClassicDark
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * Widgets for the desktop Classic (Syncplay-style) theme: Qt Fusion's grey window, white fields, and the
 * FamFamFam Silk icons Syncplay's buttons use. Other themes never call these.
 */

private val QtBorder = Color(0xFFB8B8B8)
private val QtButtonTop = Color(0xFFF8F8F8)
private val QtButtonFace = Color(0xFFEFEFEF)
private val QtChecked = Color(0xFFD0E5FF)
private val QtCheckedBorder = Color(0xFF84ACDD)
private val QtDarkWindow = Color(0xFF353535)
private val QtDarkBase = Color(0xFF232323)
private val QtDarkBorder = Color(0xFF6E6E6E)
private val QtDarkHighlight = Color(0xFF2A82DA)
private val QtDarkLink = Color(0xFF1A78D5)

@Composable
internal fun classicWindow(): Color = if (LocalClassicDark.current) QtDarkWindow else Color(0xFFEFEFEF)

@Composable
internal fun classicBase(): Color = if (LocalClassicDark.current) QtDarkBase else Color.White

@Composable
internal fun classicText(): Color = if (LocalClassicDark.current) Color.White else Color.Black

@Composable
internal fun classicBorder(): Color = if (LocalClassicDark.current) QtDarkBorder else QtBorder

@Composable
internal fun classicButtonTop(): Color = if (LocalClassicDark.current) Color(0xFF3C3C3C) else QtButtonTop

@Composable
internal fun classicButtonFace(): Color = if (LocalClassicDark.current) QtDarkWindow else QtButtonFace

@Composable
internal fun qtNoFile(): Color = if (LocalClassicDark.current) QtDarkLink else Color(0xFF0000FF)

@Composable
internal fun qtUser(): Color = if (LocalClassicDark.current) QtDarkLink else Color(0xFF367AA9)

@Composable
internal fun classicError(): Color = if (LocalClassicDark.current) Color(0xFFE94F64) else Color.Red

@Composable
internal fun classicMissing(): Color = if (LocalClassicDark.current) Color(0xFFE94F64) else Color.Red

@Composable
internal fun classicUntrusted(): Color = if (LocalClassicDark.current) Color(0xFF882FBC) else Color(0xFF800080)

@Composable
internal fun classicHighlight(): Color = if (LocalClassicDark.current) QtDarkHighlight else Color(0xFF308CC6)

@Composable
internal fun classicHighlightText(): Color = if (LocalClassicDark.current) QtDarkBase else Color.White

private object SilkImages {
    private val cache = HashMap<String, ImageBitmap>()

    fun get(name: String): ImageBitmap? = cache.getOrPut(name) {
        val stream = SilkImages::class.java.getResourceAsStream("/silk/$name.png") ?: return null
        stream.use { ImageIO.read(it) }.toComposeImageBitmap()
    }.takeIf { cache.containsKey(name) }
}

@Composable
internal fun SilkIcon(name: String, modifier: Modifier = Modifier, description: String? = null) {
    val bitmap = remember(name) { SilkImages.get(name) } ?: return
    Image(bitmap, description, modifier)
}

@Composable
internal fun QtButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String? = null,
    enabled: Boolean = true,
    bold: Boolean = false,
    checked: Boolean = false,
) {
    val dark = LocalClassicDark.current
    val border = if (checked && !dark) QtCheckedBorder else classicBorder()
    val face = when {
        !enabled && dark -> Color(0xFF2A2A2A)
        !enabled -> Color(0xFFE4E4E4)
        checked && dark -> Color(0xFF4A4A4A)
        checked -> QtChecked
        else -> classicButtonFace()
    }
    val label = when {
        !enabled -> Color(0xFF808080)
        else -> classicText()
    }
    Row(
        modifier
            .heightIn(min = 26.dp)
            .border(1.dp, border, RoundedCornerShape(2.dp))
            .background(if (checked) face else classicButtonTop(), RoundedCornerShape(2.dp))
            .background(face)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) SilkIcon(icon, Modifier.size(16.dp), description = null)
        Text(
            text,
            color = label,
            fontSize = 13.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
internal fun QtIconButton(icon: String, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(26.dp)
            .border(1.dp, classicBorder(), RoundedCornerShape(2.dp))
            .background(classicButtonFace())
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SilkIcon(icon, Modifier.size(16.dp), description)
    }
}

/** A group box: the title sits on the top edge, the way Qt draws QGroupBox. */
@Composable
internal fun QtGroupBox(
    title: String,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    onChecked: ((Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxWidth().padding(top = 6.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .border(1.dp, classicBorder())
                .padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
        Row(
            Modifier.padding(start = 8.dp).background(classicWindow()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (checked != null && onChecked != null) {
                androidx.compose.material3.Checkbox(
                    checked,
                    onChecked,
                    modifier = Modifier.size(18.dp).padding(end = 2.dp),
                )
            }
            Text(title, color = classicText(), fontSize = 13.sp)
        }
    }
}

/**
 * Syncplay's labelled line: the caption on the left, a 26px white field on the right.
 * [fieldModifier] carries the test tag and lands on the text itself.
 */
@Composable
internal fun QtLabeledField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    fieldModifier: Modifier = Modifier,
    placeholder: String? = null,
    readOnly: Boolean = false,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(196.dp).padding(end = 8.dp), color = classicText(), fontSize = 13.sp, maxLines = 2)
        Row(
            Modifier.weight(1f).heightIn(min = 26.dp).border(1.dp, classicBorder()).background(classicBase()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = fieldModifier.weight(1f).padding(horizontal = 4.dp, vertical = 3.dp),
                textStyle = TextStyle(color = classicText(), fontSize = 13.sp),
                singleLine = true,
                readOnly = readOnly,
                enabled = enabled,
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                cursorBrush = SolidColor(classicText()),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(placeholder, color = Color(0xFF808080), fontSize = 13.sp, fontStyle = FontStyle.Italic)
                        }
                        inner()
                    }
                },
            )
            trailing?.invoke(this)
        }
    }
}
