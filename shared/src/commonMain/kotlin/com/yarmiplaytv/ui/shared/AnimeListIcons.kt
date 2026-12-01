package com.yarmiplaytv.ui.shared

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Monochrome brand marks for MyAnimeList and AniList (unaltered 24x24 geometry, used strictly to identify and
 * attribute each service's controls and data; never used as YarmiplayTV's own logo).
 *
 * MyAnimeList and AniList are trademarks of their respective owners.
 */
object AnimeListIcons {
    /** MyAnimeList ("MAL") mark on a 24x24 viewport. */
    val MyAnimeList: ImageVector by lazy {
        ImageVector.Builder(
            name = "AnimeListIcons.MyAnimeList",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
            moveTo(14.921f, 6.479f)
            curveToRelative(-0.82f, 0f, -3.683f, 0f, -4.947f, 3.156f)
            curveToRelative(-0.662f, 1.652f, -0.986f, 4.812f, 0.876f, 7.886f)
            lineToRelative(1.934f, -1.41f)
            reflectiveCurveToRelative(-0.767f, -1.095f, -1.083f, -3.191f)
            horizontalLineToRelative(2.897f)
            lineToRelative(0.022f, 3.19f)
            horizontalLineToRelative(2.604f)
            verticalLineTo(8.835f)
            horizontalLineToRelative(-2.581f)
            verticalLineToRelative(2.043f)
            lineToRelative(-2.46f, -0.023f)
            reflectiveCurveToRelative(0.413f, -2.408f, 2.877f, -2.336f)
            horizontalLineToRelative(2.454f)
            lineToRelative(-0.572f, -2.04f)
            close()
            moveTo(0f, 6.528f)
            verticalLineToRelative(9.624f)
            horizontalLineToRelative(2.348f)
            verticalLineToRelative(-5.84f)
            lineToRelative(2.031f, 2.664f)
            lineToRelative(2.047f, -2.652f)
            verticalLineToRelative(5.828f)
            horizontalLineToRelative(2.336f)
            verticalLineTo(6.528f)
            horizontalLineTo(6.437f)
            lineTo(4.368f, 9.474f)
            lineTo(2.31f, 6.528f)
            close()
            moveTo(18.447f, 6.55f)
            verticalLineToRelative(9.583f)
            horizontalLineToRelative(5.022f)
            lineTo(24f, 14.09f)
            horizontalLineToRelative(-3.232f)
            verticalLineTo(6.55f)
            close()
        }.build()
    }

    /** AniList ("AL") mark on a 24x24 viewport. */
    val AniList: ImageVector by lazy {
        ImageVector.Builder(
            name = "AnimeListIcons.AniList",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
            moveTo(24f, 17.53f)
            verticalLineToRelative(2.421f)
            curveToRelative(0f, 0.71f, -0.391f, 1.101f, -1.1f, 1.101f)
            horizontalLineToRelative(-5f)
            lineToRelative(-0.057f, -0.165f)
            lineTo(11.84f, 3.736f)
            curveToRelative(0.106f, -0.502f, 0.46f, -0.788f, 1.053f, -0.788f)
            horizontalLineToRelative(2.422f)
            curveToRelative(0.71f, 0f, 1.1f, 0.391f, 1.1f, 1.1f)
            verticalLineToRelative(12.38f)
            horizontalLineTo(22.9f)
            curveToRelative(0.71f, 0f, 1.1f, 0.392f, 1.1f, 1.101f)
            close()
            moveTo(11.034f, 2.947f)
            lineToRelative(6.337f, 18.104f)
            horizontalLineToRelative(-4.918f)
            lineToRelative(-1.052f, -3.131f)
            horizontalLineTo(6.019f)
            lineToRelative(-1.077f, 3.131f)
            horizontalLineTo(0f)
            lineTo(6.361f, 2.948f)
            horizontalLineToRelative(4.673f)
            close()
            moveTo(10.374f, 13.907f)
            lineToRelative(-1.69f, -5.014f)
            lineToRelative(-1.541f, 5.015f)
            horizontalLineToRelative(3.23f)
            close()
        }.build()
    }
}
