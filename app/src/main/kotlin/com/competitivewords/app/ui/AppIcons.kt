package com.competitivewords.app.ui

import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector

/*
 * Vector icon paths derived from Google Material Design Icons (material-icons-extended).
 * Copyright (C) The Android Open Source Project / Google LLC.
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

/**
 * Local subset of Material Filled vector icons previously pulled from material-icons-extended (Issue #48).
 * Using material-icons-core + these exact vector definitions cuts ~10-12 MB from Debug APKs and speeds up builds.
 */
object AppIcons {

    val AllInclusive: ImageVector by lazy {
        materialIcon(name = "Filled.AllInclusive") {
            materialPath {
            moveTo(18.6f, 6.62f)
            curveToRelative(-1.44f, 0f, -2.8f, 0.56f, -3.77f, 1.53f)
            lineTo(12f, 10.66f)
            lineTo(10.48f, 12f)
            horizontalLineToRelative(0.01f)
            lineTo(7.8f, 14.39f)
            curveToRelative(-0.64f, 0.64f, -1.49f, 0.99f, -2.4f, 0.99f)
            curveToRelative(-1.87f, 0f, -3.39f, -1.51f, -3.39f, -3.38f)
            reflectiveCurveTo(3.53f, 8.62f, 5.4f, 8.62f)
            curveToRelative(0.91f, 0f, 1.76f, 0.35f, 2.44f, 1.03f)
            lineToRelative(1.13f, 1f)
            lineToRelative(1.51f, -1.34f)
            lineTo(9.22f, 8.2f)
            curveTo(8.2f, 7.18f, 6.84f, 6.62f, 5.4f, 6.62f)
            curveTo(2.42f, 6.62f, 0f, 9.04f, 0f, 12f)
            reflectiveCurveToRelative(2.42f, 5.38f, 5.4f, 5.38f)
            curveToRelative(1.44f, 0f, 2.8f, -0.56f, 3.77f, -1.53f)
            lineToRelative(2.83f, -2.5f)
            lineToRelative(0.01f, 0.01f)
            lineTo(13.52f, 12f)
            horizontalLineToRelative(-0.01f)
            lineToRelative(2.69f, -2.39f)
            curveToRelative(0.64f, -0.64f, 1.49f, -0.99f, 2.4f, -0.99f)
            curveToRelative(1.87f, 0f, 3.39f, 1.51f, 3.39f, 3.38f)
            reflectiveCurveToRelative(-1.52f, 3.38f, -3.39f, 3.38f)
            curveToRelative(-0.9f, 0f, -1.76f, -0.35f, -2.44f, -1.03f)
            lineToRelative(-1.14f, -1.01f)
            lineToRelative(-1.51f, 1.34f)
            lineToRelative(1.27f, 1.12f)
            curveToRelative(1.02f, 1.01f, 2.37f, 1.57f, 3.82f, 1.57f)
            curveToRelative(2.98f, 0f, 5.4f, -2.41f, 5.4f, -5.38f)
            reflectiveCurveToRelative(-2.42f, -5.37f, -5.4f, -5.37f)
            close()
            }
        }
    }

    val ArrowDownward: ImageVector by lazy {
        materialIcon(name = "Filled.ArrowDownward") {
            materialPath {
            moveTo(20f, 12f)
            lineToRelative(-1.41f, -1.41f)
            lineTo(13f, 16.17f)
            verticalLineTo(4f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(12.17f)
            lineToRelative(-5.58f, -5.59f)
            lineTo(4f, 12f)
            lineToRelative(8f, 8f)
            lineToRelative(8f, -8f)
            close()
            }
        }
    }

    val ArrowUpward: ImageVector by lazy {
        materialIcon(name = "Filled.ArrowUpward") {
            materialPath {
                moveTo(4f, 12f)
                lineToRelative(1.41f, 1.41f)
                lineTo(11f, 7.83f)
                verticalLineTo(20f)
                horizontalLineToRelative(2f)
                verticalLineTo(7.83f)
                lineToRelative(5.58f, 5.59f)
                lineTo(20f, 12f)
                lineToRelative(-8f, -8f)
                lineToRelative(-8f, 8f)
                close()
            }
        }
    }

    val AutoAwesome: ImageVector by lazy {
        materialIcon(name = "Filled.AutoAwesome") {
            materialPath {
            moveTo(19f, 9f)
            lineToRelative(1.25f, -2.75f)
            lineTo(23f, 5f)
            lineToRelative(-2.75f, -1.25f)
            lineTo(19f, 1f)
            lineToRelative(-1.25f, 2.75f)
            lineTo(15f, 5f)
            lineToRelative(2.75f, 1.25f)
            lineTo(19f, 9f)
            close()
            moveTo(11.5f, 9.5f)
            lineTo(9f, 4f)
            lineTo(6.5f, 9.5f)
            lineTo(1f, 12f)
            lineToRelative(5.5f, 2.5f)
            lineTo(9f, 20f)
            lineToRelative(2.5f, -5.5f)
            lineTo(17f, 12f)
            lineToRelative(-5.5f, -2.5f)
            close()
            moveTo(19f, 15f)
            lineToRelative(-1.25f, 2.75f)
            lineTo(15f, 19f)
            lineToRelative(2.75f, 1.25f)
            lineTo(19f, 23f)
            lineToRelative(1.25f, -2.75f)
            lineTo(23f, 19f)
            lineToRelative(-2.75f, -1.25f)
            lineTo(19f, 15f)
            close()
            }
        }
    }

    val Block: ImageVector by lazy {
        materialIcon(name = "Filled.Block") {
            materialPath {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(4f, 12f)
            curveToRelative(0f, -4.42f, 3.58f, -8f, 8f, -8f)
            curveToRelative(1.85f, 0f, 3.55f, 0.63f, 4.9f, 1.69f)
            lineTo(5.69f, 16.9f)
            curveTo(4.63f, 15.55f, 4f, 13.85f, 4f, 12f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-1.85f, 0f, -3.55f, -0.63f, -4.9f, -1.69f)
            lineTo(18.31f, 7.1f)
            curveTo(19.37f, 8.45f, 20f, 10.15f, 20f, 12f)
            curveToRelative(0f, 4.42f, -3.58f, 8f, -8f, 8f)
            close()
            }
        }
    }

    val Bolt: ImageVector by lazy {
        materialIcon(name = "Filled.Bolt") {
            materialPath {
            moveTo(11f, 21f)
            horizontalLineToRelative(-1f)
            lineToRelative(1f, -7f)
            horizontalLineTo(7.5f)
            curveToRelative(-0.58f, 0f, -0.57f, -0.32f, -0.38f, -0.66f)
            curveToRelative(0.19f, -0.34f, 0.05f, -0.08f, 0.07f, -0.12f)
            curveTo(8.48f, 10.94f, 10.42f, 7.54f, 13f, 3f)
            horizontalLineToRelative(1f)
            lineToRelative(-1f, 7f)
            horizontalLineToRelative(3.5f)
            curveToRelative(0.49f, 0f, 0.56f, 0.33f, 0.47f, 0.51f)
            lineToRelative(-0.07f, 0.15f)
            curveTo(12.96f, 17.55f, 11f, 21f, 11f, 21f)
            close()
            }
        }
    }

    val Bookmark: ImageVector by lazy {
        materialIcon(name = "Filled.Bookmark") {
            materialPath {
            moveTo(17f, 3f)
            horizontalLineTo(7f)
            curveToRelative(-1.1f, 0f, -1.99f, 0.9f, -1.99f, 2f)
            lineTo(5f, 21f)
            lineToRelative(7f, -3f)
            lineToRelative(7f, 3f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            }
        }
    }

    val BookmarkBorder: ImageVector by lazy {
        materialIcon(name = "Filled.BookmarkBorder") {
            materialPath {
            moveTo(17f, 3f)
            lineTo(7f, 3f)
            curveToRelative(-1.1f, 0f, -1.99f, 0.9f, -1.99f, 2f)
            lineTo(5f, 21f)
            lineToRelative(7f, -3f)
            lineToRelative(7f, 3f)
            lineTo(19f, 5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(17f, 18f)
            lineToRelative(-5f, -2.18f)
            lineTo(7f, 18f)
            lineTo(7f, 5f)
            horizontalLineToRelative(10f)
            verticalLineToRelative(13f)
            close()
            }
        }
    }

    val CalendarToday: ImageVector by lazy {
        materialIcon(name = "Filled.CalendarToday") {
            materialPath {
            moveTo(20f, 3f)
            horizontalLineToRelative(-1f)
            lineTo(19f, 1f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            lineTo(7f, 3f)
            lineTo(7f, 1f)
            lineTo(5f, 1f)
            verticalLineToRelative(2f)
            lineTo(4f, 3f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(16f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(16f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            lineTo(22f, 5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(20f, 21f)
            lineTo(4f, 21f)
            lineTo(4f, 8f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(13f)
            close()
            }
        }
    }

    val Casino: ImageVector by lazy {
        materialIcon(name = "Filled.Casino") {
            materialPath {
            moveTo(19f, 3f)
            lineTo(5f, 3f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(14f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            lineTo(21f, 5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(7.5f, 18f)
            curveToRelative(-0.83f, 0f, -1.5f, -0.67f, -1.5f, -1.5f)
            reflectiveCurveTo(6.67f, 15f, 7.5f, 15f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            reflectiveCurveTo(8.33f, 18f, 7.5f, 18f)
            close()
            moveTo(7.5f, 9f)
            curveTo(6.67f, 9f, 6f, 8.33f, 6f, 7.5f)
            reflectiveCurveTo(6.67f, 6f, 7.5f, 6f)
            reflectiveCurveTo(9f, 6.67f, 9f, 7.5f)
            reflectiveCurveTo(8.33f, 9f, 7.5f, 9f)
            close()
            moveTo(12f, 13.5f)
            curveToRelative(-0.83f, 0f, -1.5f, -0.67f, -1.5f, -1.5f)
            reflectiveCurveToRelative(0.67f, -1.5f, 1.5f, -1.5f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            reflectiveCurveToRelative(-0.67f, 1.5f, -1.5f, 1.5f)
            close()
            moveTo(16.5f, 18f)
            curveToRelative(-0.83f, 0f, -1.5f, -0.67f, -1.5f, -1.5f)
            reflectiveCurveToRelative(0.67f, -1.5f, 1.5f, -1.5f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            reflectiveCurveToRelative(-0.67f, 1.5f, -1.5f, 1.5f)
            close()
            moveTo(16.5f, 9f)
            curveToRelative(-0.83f, 0f, -1.5f, -0.67f, -1.5f, -1.5f)
            reflectiveCurveTo(15.67f, 6f, 16.5f, 6f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            reflectiveCurveTo(17.33f, 9f, 16.5f, 9f)
            close()
            }
        }
    }

    val CenterFocusStrong: ImageVector by lazy {
        materialIcon(name = "Filled.CenterFocusStrong") {
            materialPath {
            moveTo(12f, 8f)
            curveToRelative(-2.21f, 0f, -4f, 1.79f, -4f, 4f)
            reflectiveCurveToRelative(1.79f, 4f, 4f, 4f)
            reflectiveCurveToRelative(4f, -1.79f, 4f, -4f)
            reflectiveCurveToRelative(-1.79f, -4f, -4f, -4f)
            close()
            moveTo(5f, 15f)
            lineTo(3f, 15f)
            verticalLineToRelative(4f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(-2f)
            lineTo(5f, 19f)
            verticalLineToRelative(-4f)
            close()
            moveTo(5f, 5f)
            horizontalLineToRelative(4f)
            lineTo(9f, 3f)
            lineTo(5f, 3f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(4f)
            horizontalLineToRelative(2f)
            lineTo(5f, 5f)
            close()
            moveTo(19f, 3f)
            horizontalLineToRelative(-4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(4f)
            horizontalLineToRelative(2f)
            lineTo(21f, 5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(19f, 19f)
            horizontalLineToRelative(-4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(4f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineToRelative(-4f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(4f)
            close()
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        materialIcon(name = "Filled.ChevronRight") {
            materialPath {
            moveTo(10f, 6f)
            lineTo(8.59f, 7.41f)
            lineTo(13.17f, 12f)
            lineToRelative(-4.58f, 4.59f)
            lineTo(10f, 18f)
            lineToRelative(6f, -6f)
            close()
            }
        }
    }

    val CloudDownload: ImageVector by lazy {
        materialIcon(name = "Filled.CloudDownload") {
            materialPath {
            moveTo(19.35f, 10.04f)
            curveTo(18.67f, 6.59f, 15.64f, 4f, 12f, 4f)
            curveTo(9.11f, 4f, 6.6f, 5.64f, 5.35f, 8.04f)
            curveTo(2.34f, 8.36f, 0f, 10.91f, 0f, 14f)
            curveToRelative(0f, 3.31f, 2.69f, 6f, 6f, 6f)
            horizontalLineToRelative(13f)
            curveToRelative(2.76f, 0f, 5f, -2.24f, 5f, -5f)
            curveToRelative(0f, -2.64f, -2.05f, -4.78f, -4.65f, -4.96f)
            close()
            moveTo(17f, 13f)
            lineToRelative(-5f, 5f)
            lineToRelative(-5f, -5f)
            horizontalLineToRelative(3f)
            verticalLineTo(9f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(4f)
            horizontalLineToRelative(3f)
            close()
            }
        }
    }

    val CloudUpload: ImageVector by lazy {
        materialIcon(name = "Filled.CloudUpload") {
            materialPath {
            moveTo(19.35f, 10.04f)
            curveTo(18.67f, 6.59f, 15.64f, 4f, 12f, 4f)
            curveTo(9.11f, 4f, 6.6f, 5.64f, 5.35f, 8.04f)
            curveTo(2.34f, 8.36f, 0f, 10.91f, 0f, 14f)
            curveToRelative(0f, 3.31f, 2.69f, 6f, 6f, 6f)
            horizontalLineToRelative(13f)
            curveToRelative(2.76f, 0f, 5f, -2.24f, 5f, -5f)
            curveToRelative(0f, -2.64f, -2.05f, -4.78f, -4.65f, -4.96f)
            close()
            moveTo(14f, 13f)
            verticalLineToRelative(4f)
            horizontalLineToRelative(-4f)
            verticalLineToRelative(-4f)
            horizontalLineTo(7f)
            lineToRelative(5f, -5f)
            lineToRelative(5f, 5f)
            horizontalLineToRelative(-3f)
            close()
            }
        }
    }

    val ContentCopy: ImageVector by lazy {
        materialIcon(name = "Filled.ContentCopy") {
            materialPath {
            moveTo(16f, 1f)
            lineTo(4f, 1f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            horizontalLineToRelative(2f)
            lineTo(4f, 3f)
            horizontalLineToRelative(12f)
            lineTo(16f, 1f)
            close()
            moveTo(19f, 5f)
            lineTo(8f, 5f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(11f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            lineTo(21f, 7f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(19f, 21f)
            lineTo(8f, 21f)
            lineTo(8f, 7f)
            horizontalLineToRelative(11f)
            verticalLineToRelative(14f)
            close()
            }
        }
    }

    val DeleteOutline: ImageVector by lazy {
        materialIcon(name = "Filled.DeleteOutline") {
            materialPath {
            moveTo(6f, 19f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(8f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            lineTo(18f, 7f)
            lineTo(6f, 7f)
            verticalLineToRelative(12f)
            close()
            moveTo(8f, 9f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(10f)
            lineTo(8f, 19f)
            lineTo(8f, 9f)
            close()
            moveTo(15.5f, 4f)
            lineToRelative(-1f, -1f)
            horizontalLineToRelative(-5f)
            lineToRelative(-1f, 1f)
            lineTo(5f, 4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(14f)
            lineTo(19f, 4f)
            close()
            }
        }
    }

    val Download: ImageVector by lazy {
        materialIcon(name = "Filled.Download") {
            materialPath {
            moveTo(5f, 20f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(-2f)
            horizontalLineTo(5f)
            verticalLineTo(20f)
            close()
            moveTo(19f, 9f)
            horizontalLineToRelative(-4f)
            verticalLineTo(3f)
            horizontalLineTo(9f)
            verticalLineToRelative(6f)
            horizontalLineTo(5f)
            lineToRelative(7f, 7f)
            lineTo(19f, 9f)
            close()
            }
        }
    }

    val EmojiEvents: ImageVector by lazy {
        materialIcon(name = "Filled.EmojiEvents") {
            materialPath {
            moveTo(19f, 5f)
            horizontalLineToRelative(-2f)
            verticalLineTo(3f)
            horizontalLineTo(7f)
            verticalLineToRelative(2f)
            horizontalLineTo(5f)
            curveTo(3.9f, 5f, 3f, 5.9f, 3f, 7f)
            verticalLineToRelative(1f)
            curveToRelative(0f, 2.55f, 1.92f, 4.63f, 4.39f, 4.94f)
            curveToRelative(0.63f, 1.5f, 1.98f, 2.63f, 3.61f, 2.96f)
            verticalLineTo(19f)
            horizontalLineTo(7f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-4f)
            verticalLineToRelative(-3.1f)
            curveToRelative(1.63f, -0.33f, 2.98f, -1.46f, 3.61f, -2.96f)
            curveTo(19.08f, 12.63f, 21f, 10.55f, 21f, 8f)
            verticalLineTo(7f)
            curveTo(21f, 5.9f, 20.1f, 5f, 19f, 5f)
            close()
            moveTo(5f, 8f)
            verticalLineTo(7f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(3.82f)
            curveTo(5.84f, 10.4f, 5f, 9.3f, 5f, 8f)
            close()
            moveTo(19f, 8f)
            curveToRelative(0f, 1.3f, -0.84f, 2.4f, -2f, 2.82f)
            verticalLineTo(7f)
            horizontalLineToRelative(2f)
            verticalLineTo(8f)
            close()
            }
        }
    }

    val ErrorOutline: ImageVector by lazy {
        materialIcon(name = "Filled.ErrorOutline") {
            materialPath {
            moveTo(11f, 15f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(11f, 7f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(11.99f, 2f)
            curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.47f, 10f, 9.99f, 10f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-4.42f, 0f, -8f, -3.58f, -8f, -8f)
            reflectiveCurveToRelative(3.58f, -8f, 8f, -8f)
            reflectiveCurveToRelative(8f, 3.58f, 8f, 8f)
            reflectiveCurveToRelative(-3.58f, 8f, -8f, 8f)
            close()
            }
        }
    }

    val ExpandLess: ImageVector by lazy {
        materialIcon(name = "Filled.ExpandLess") {
            materialPath {
            moveTo(12f, 8f)
            lineToRelative(-6f, 6f)
            lineToRelative(1.41f, 1.41f)
            lineTo(12f, 10.83f)
            lineToRelative(4.59f, 4.58f)
            lineTo(18f, 14f)
            close()
            }
        }
    }

    val ExpandMore: ImageVector by lazy {
        materialIcon(name = "Filled.ExpandMore") {
            materialPath {
            moveTo(16.59f, 8.59f)
            lineTo(12f, 13.17f)
            lineTo(7.41f, 8.59f)
            lineTo(6f, 10f)
            lineToRelative(6f, 6f)
            lineToRelative(6f, -6f)
            close()
            }
        }
    }

    val Gavel: ImageVector by lazy {
        materialIcon(name = "Filled.Gavel") {
            materialPath {
            moveTo(5.25f, 8.069f)
            lineToRelative(2.83f, -2.827f)
            lineToRelative(14.134f, 14.15f)
            lineToRelative(-2.83f, 2.827f)
            close()
            }
            materialPath {
            moveTo(9.486f, 3.827f)
            lineToRelative(2.828f, -2.829f)
            lineToRelative(5.658f, 5.656f)
            lineToRelative(-2.828f, 2.829f)
            close()
            }
            materialPath {
            moveTo(0.999f, 12.315f)
            lineToRelative(2.828f, -2.828f)
            lineToRelative(5.657f, 5.657f)
            lineToRelative(-2.828f, 2.828f)
            close()
            }
            materialPath {
            moveTo(1f, 21f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-12f)
            close()
            }
        }
    }

    val Groups: ImageVector by lazy {
        materialIcon(name = "Filled.Groups") {
            materialPath {
            moveTo(12f, 12.75f)
            curveToRelative(1.63f, 0f, 3.07f, 0.39f, 4.24f, 0.9f)
            curveToRelative(1.08f, 0.48f, 1.76f, 1.56f, 1.76f, 2.73f)
            lineTo(18f, 18f)
            horizontalLineTo(6f)
            lineToRelative(0f, -1.61f)
            curveToRelative(0f, -1.18f, 0.68f, -2.26f, 1.76f, -2.73f)
            curveTo(8.93f, 13.14f, 10.37f, 12.75f, 12f, 12.75f)
            close()
            moveTo(4f, 13f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            reflectiveCurveToRelative(-2f, 0.9f, -2f, 2f)
            curveTo(2f, 12.1f, 2.9f, 13f, 4f, 13f)
            close()
            moveTo(5.13f, 14.1f)
            curveTo(4.76f, 14.04f, 4.39f, 14f, 4f, 14f)
            curveToRelative(-0.99f, 0f, -1.93f, 0.21f, -2.78f, 0.58f)
            curveTo(0.48f, 14.9f, 0f, 15.62f, 0f, 16.43f)
            verticalLineTo(18f)
            lineToRelative(4.5f, 0f)
            verticalLineToRelative(-1.61f)
            curveTo(4.5f, 15.56f, 4.73f, 14.78f, 5.13f, 14.1f)
            close()
            moveTo(20f, 13f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            reflectiveCurveToRelative(-2f, 0.9f, -2f, 2f)
            curveTo(18f, 12.1f, 18.9f, 13f, 20f, 13f)
            close()
            moveTo(24f, 16.43f)
            curveToRelative(0f, -0.81f, -0.48f, -1.53f, -1.22f, -1.85f)
            curveTo(21.93f, 14.21f, 20.99f, 14f, 20f, 14f)
            curveToRelative(-0.39f, 0f, -0.76f, 0.04f, -1.13f, 0.1f)
            curveToRelative(0.4f, 0.68f, 0.63f, 1.46f, 0.63f, 2.29f)
            verticalLineTo(18f)
            lineToRelative(4.5f, 0f)
            verticalLineTo(16.43f)
            close()
            moveTo(12f, 6f)
            curveToRelative(1.66f, 0f, 3f, 1.34f, 3f, 3f)
            curveToRelative(0f, 1.66f, -1.34f, 3f, -3f, 3f)
            reflectiveCurveToRelative(-3f, -1.34f, -3f, -3f)
            curveTo(9f, 7.34f, 10.34f, 6f, 12f, 6f)
            close()
            }
        }
    }

    val HelpOutline: ImageVector by lazy {
        materialIcon(name = "Filled.HelpOutline") {
            materialPath {
            moveTo(11f, 18f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            close()
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-4.41f, 0f, -8f, -3.59f, -8f, -8f)
            reflectiveCurveToRelative(3.59f, -8f, 8f, -8f)
            reflectiveCurveToRelative(8f, 3.59f, 8f, 8f)
            reflectiveCurveToRelative(-3.59f, 8f, -8f, 8f)
            close()
            moveTo(12f, 6f)
            curveToRelative(-2.21f, 0f, -4f, 1.79f, -4f, 4f)
            horizontalLineToRelative(2f)
            curveToRelative(0f, -1.1f, 0.9f, -2f, 2f, -2f)
            reflectiveCurveToRelative(2f, 0.9f, 2f, 2f)
            curveToRelative(0f, 2f, -3f, 1.75f, -3f, 5f)
            horizontalLineToRelative(2f)
            curveToRelative(0f, -2.25f, 3f, -2.5f, 3f, -5f)
            curveToRelative(0f, -2.21f, -1.79f, -4f, -4f, -4f)
            close()
            }
        }
    }

    val History: ImageVector by lazy {
        materialIcon(name = "Filled.History") {
            materialPath {
            moveTo(13f, 3f)
            curveToRelative(-4.97f, 0f, -9f, 4.03f, -9f, 9f)
            lineTo(1f, 12f)
            lineToRelative(3.89f, 3.89f)
            lineToRelative(0.07f, 0.14f)
            lineTo(9f, 12f)
            lineTo(6f, 12f)
            curveToRelative(0f, -3.87f, 3.13f, -7f, 7f, -7f)
            reflectiveCurveToRelative(7f, 3.13f, 7f, 7f)
            reflectiveCurveToRelative(-3.13f, 7f, -7f, 7f)
            curveToRelative(-1.93f, 0f, -3.68f, -0.79f, -4.94f, -2.06f)
            lineToRelative(-1.42f, 1.42f)
            curveTo(8.27f, 19.99f, 10.51f, 21f, 13f, 21f)
            curveToRelative(4.97f, 0f, 9f, -4.03f, 9f, -9f)
            reflectiveCurveToRelative(-4.03f, -9f, -9f, -9f)
            close()
            moveTo(12f, 8f)
            verticalLineToRelative(5f)
            lineToRelative(4.28f, 2.54f)
            lineToRelative(0.72f, -1.21f)
            lineToRelative(-3.5f, -2.08f)
            lineTo(13.5f, 8f)
            lineTo(12f, 8f)
            close()
            }
        }
    }

    val Language: ImageVector by lazy {
        materialIcon(name = "Filled.Language") {
            materialPath {
            moveTo(11.99f, 2f)
            curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.47f, 10f, 9.99f, 10f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
            close()
            moveTo(18.92f, 8f)
            horizontalLineToRelative(-2.95f)
            curveToRelative(-0.32f, -1.25f, -0.78f, -2.45f, -1.38f, -3.56f)
            curveToRelative(1.84f, 0.63f, 3.37f, 1.91f, 4.33f, 3.56f)
            close()
            moveTo(12f, 4.04f)
            curveToRelative(0.83f, 1.2f, 1.48f, 2.53f, 1.91f, 3.96f)
            horizontalLineToRelative(-3.82f)
            curveToRelative(0.43f, -1.43f, 1.08f, -2.76f, 1.91f, -3.96f)
            close()
            moveTo(4.26f, 14f)
            curveTo(4.1f, 13.36f, 4f, 12.69f, 4f, 12f)
            reflectiveCurveToRelative(0.1f, -1.36f, 0.26f, -2f)
            horizontalLineToRelative(3.38f)
            curveToRelative(-0.08f, 0.66f, -0.14f, 1.32f, -0.14f, 2f)
            curveToRelative(0f, 0.68f, 0.06f, 1.34f, 0.14f, 2f)
            lineTo(4.26f, 14f)
            close()
            moveTo(5.08f, 16f)
            horizontalLineToRelative(2.95f)
            curveToRelative(0.32f, 1.25f, 0.78f, 2.45f, 1.38f, 3.56f)
            curveToRelative(-1.84f, -0.63f, -3.37f, -1.9f, -4.33f, -3.56f)
            close()
            moveTo(8.03f, 8f)
            lineTo(5.08f, 8f)
            curveToRelative(0.96f, -1.66f, 2.49f, -2.93f, 4.33f, -3.56f)
            curveTo(8.81f, 5.55f, 8.35f, 6.75f, 8.03f, 8f)
            close()
            moveTo(12f, 19.96f)
            curveToRelative(-0.83f, -1.2f, -1.48f, -2.53f, -1.91f, -3.96f)
            horizontalLineToRelative(3.82f)
            curveToRelative(-0.43f, 1.43f, -1.08f, 2.76f, -1.91f, 3.96f)
            close()
            moveTo(14.34f, 14f)
            lineTo(9.66f, 14f)
            curveToRelative(-0.09f, -0.66f, -0.16f, -1.32f, -0.16f, -2f)
            curveToRelative(0f, -0.68f, 0.07f, -1.35f, 0.16f, -2f)
            horizontalLineToRelative(4.68f)
            curveToRelative(0.09f, 0.65f, 0.16f, 1.32f, 0.16f, 2f)
            curveToRelative(0f, 0.68f, -0.07f, 1.34f, -0.16f, 2f)
            close()
            moveTo(14.59f, 19.56f)
            curveToRelative(0.6f, -1.11f, 1.06f, -2.31f, 1.38f, -3.56f)
            horizontalLineToRelative(2.95f)
            curveToRelative(-0.96f, 1.65f, -2.49f, 2.93f, -4.33f, 3.56f)
            close()
            moveTo(16.36f, 14f)
            curveToRelative(0.08f, -0.66f, 0.14f, -1.32f, 0.14f, -2f)
            curveToRelative(0f, -0.68f, -0.06f, -1.34f, -0.14f, -2f)
            horizontalLineToRelative(3.38f)
            curveToRelative(0.16f, 0.64f, 0.26f, 1.31f, 0.26f, 2f)
            reflectiveCurveToRelative(-0.1f, 1.36f, -0.26f, 2f)
            horizontalLineToRelative(-3.38f)
            close()
            }
        }
    }

    val Leaderboard: ImageVector by lazy {
        materialIcon(name = "Filled.Leaderboard") {
            materialPath {
            moveTo(7.5f, 21f)
            horizontalLineTo(2f)
            verticalLineTo(9f)
            horizontalLineToRelative(5.5f)
            verticalLineTo(21f)
            close()
            moveTo(14.75f, 3f)
            horizontalLineToRelative(-5.5f)
            verticalLineToRelative(18f)
            horizontalLineToRelative(5.5f)
            verticalLineTo(3f)
            close()
            moveTo(22f, 11f)
            horizontalLineToRelative(-5.5f)
            verticalLineToRelative(10f)
            horizontalLineTo(22f)
            verticalLineTo(11f)
            close()
            }
        }
    }

    val Lightbulb: ImageVector by lazy {
        materialIcon(name = "Filled.Lightbulb") {
            materialPath {
            moveTo(9f, 21f)
            curveToRelative(0f, 0.5f, 0.4f, 1f, 1f, 1f)
            horizontalLineToRelative(4f)
            curveToRelative(0.6f, 0f, 1f, -0.5f, 1f, -1f)
            verticalLineToRelative(-1f)
            lineTo(9f, 20f)
            verticalLineToRelative(1f)
            close()
            moveTo(12f, 2f)
            curveTo(8.1f, 2f, 5f, 5.1f, 5f, 9f)
            curveToRelative(0f, 2.4f, 1.2f, 4.5f, 3f, 5.7f)
            lineTo(8f, 17f)
            curveToRelative(0f, 0.5f, 0.4f, 1f, 1f, 1f)
            horizontalLineToRelative(6f)
            curveToRelative(0.6f, 0f, 1f, -0.5f, 1f, -1f)
            verticalLineToRelative(-2.3f)
            curveToRelative(1.8f, -1.3f, 3f, -3.4f, 3f, -5.7f)
            curveToRelative(0f, -3.9f, -3.1f, -7f, -7f, -7f)
            close()
            }
        }
    }

    val Map: ImageVector by lazy {
        materialIcon(name = "Filled.Map") {
            materialPath {
            moveTo(20.5f, 3f)
            lineToRelative(-0.16f, 0.03f)
            lineTo(15f, 5.1f)
            lineTo(9f, 3f)
            lineTo(3.36f, 4.9f)
            curveToRelative(-0.21f, 0.07f, -0.36f, 0.25f, -0.36f, 0.48f)
            verticalLineTo(20.5f)
            curveToRelative(0f, 0.28f, 0.22f, 0.5f, 0.5f, 0.5f)
            lineToRelative(0.16f, -0.03f)
            lineTo(9f, 18.9f)
            lineToRelative(6f, 2.1f)
            lineToRelative(5.64f, -1.9f)
            curveToRelative(0.21f, -0.07f, 0.36f, -0.25f, 0.36f, -0.48f)
            verticalLineTo(3.5f)
            curveToRelative(0f, -0.28f, -0.22f, -0.5f, -0.5f, -0.5f)
            close()
            moveTo(15f, 19f)
            lineToRelative(-6f, -2.11f)
            verticalLineTo(5f)
            lineToRelative(6f, 2.11f)
            verticalLineTo(19f)
            close()
            }
        }
    }

    val MenuBook: ImageVector by lazy {
        materialIcon(name = "Filled.MenuBook") {
            materialPath {
            moveTo(21f, 5f)
            curveToRelative(-1.11f, -0.35f, -2.33f, -0.5f, -3.5f, -0.5f)
            curveToRelative(-1.95f, 0f, -4.05f, 0.4f, -5.5f, 1.5f)
            curveToRelative(-1.45f, -1.1f, -3.55f, -1.5f, -5.5f, -1.5f)
            reflectiveCurveTo(2.45f, 4.9f, 1f, 6f)
            verticalLineToRelative(14.65f)
            curveToRelative(0f, 0.25f, 0.25f, 0.5f, 0.5f, 0.5f)
            curveToRelative(0.1f, 0f, 0.15f, -0.05f, 0.25f, -0.05f)
            curveTo(3.1f, 20.45f, 5.05f, 20f, 6.5f, 20f)
            curveToRelative(1.95f, 0f, 4.05f, 0.4f, 5.5f, 1.5f)
            curveToRelative(1.35f, -0.85f, 3.8f, -1.5f, 5.5f, -1.5f)
            curveToRelative(1.65f, 0f, 3.35f, 0.3f, 4.75f, 1.05f)
            curveToRelative(0.1f, 0.05f, 0.15f, 0.05f, 0.25f, 0.05f)
            curveToRelative(0.25f, 0f, 0.5f, -0.25f, 0.5f, -0.5f)
            verticalLineTo(6f)
            curveTo(22.4f, 5.55f, 21.75f, 5.25f, 21f, 5f)
            close()
            moveTo(21f, 18.5f)
            curveToRelative(-1.1f, -0.35f, -2.3f, -0.5f, -3.5f, -0.5f)
            curveToRelative(-1.7f, 0f, -4.15f, 0.65f, -5.5f, 1.5f)
            verticalLineTo(8f)
            curveToRelative(1.35f, -0.85f, 3.8f, -1.5f, 5.5f, -1.5f)
            curveToRelative(1.2f, 0f, 2.4f, 0.15f, 3.5f, 0.5f)
            verticalLineTo(18.5f)
            close()
            }
            materialPath {
            moveTo(17.5f, 10.5f)
            curveToRelative(0.88f, 0f, 1.73f, 0.09f, 2.5f, 0.26f)
            verticalLineTo(9.24f)
            curveTo(19.21f, 9.09f, 18.36f, 9f, 17.5f, 9f)
            curveToRelative(-1.7f, 0f, -3.24f, 0.29f, -4.5f, 0.83f)
            verticalLineToRelative(1.66f)
            curveTo(14.13f, 10.85f, 15.7f, 10.5f, 17.5f, 10.5f)
            close()
            }
            materialPath {
            moveTo(13f, 12.49f)
            verticalLineToRelative(1.66f)
            curveToRelative(1.13f, -0.64f, 2.7f, -0.99f, 4.5f, -0.99f)
            curveToRelative(0.88f, 0f, 1.73f, 0.09f, 2.5f, 0.26f)
            verticalLineTo(11.9f)
            curveToRelative(-0.79f, -0.15f, -1.64f, -0.24f, -2.5f, -0.24f)
            curveTo(15.8f, 11.66f, 14.26f, 11.96f, 13f, 12.49f)
            close()
            }
            materialPath {
            moveTo(17.5f, 14.33f)
            curveToRelative(-1.7f, 0f, -3.24f, 0.29f, -4.5f, 0.83f)
            verticalLineToRelative(1.66f)
            curveToRelative(1.13f, -0.64f, 2.7f, -0.99f, 4.5f, -0.99f)
            curveToRelative(0.88f, 0f, 1.73f, 0.09f, 2.5f, 0.26f)
            verticalLineToRelative(-1.52f)
            curveTo(19.21f, 14.41f, 18.36f, 14.33f, 17.5f, 14.33f)
            close()
            }
        }
    }

    val MilitaryTech: ImageVector by lazy {
        materialIcon(name = "Filled.MilitaryTech") {
            materialPath {
            moveTo(17f, 10.43f)
            verticalLineTo(2f)
            horizontalLineTo(7f)
            verticalLineToRelative(8.43f)
            curveToRelative(0f, 0.35f, 0.18f, 0.68f, 0.49f, 0.86f)
            lineToRelative(4.18f, 2.51f)
            lineToRelative(-0.99f, 2.34f)
            lineToRelative(-3.41f, 0.29f)
            lineToRelative(2.59f, 2.24f)
            lineTo(9.07f, 22f)
            lineTo(12f, 20.23f)
            lineTo(14.93f, 22f)
            lineToRelative(-0.78f, -3.33f)
            lineToRelative(2.59f, -2.24f)
            lineToRelative(-3.41f, -0.29f)
            lineToRelative(-0.99f, -2.34f)
            lineToRelative(4.18f, -2.51f)
            curveTo(16.82f, 11.11f, 17f, 10.79f, 17f, 10.43f)
            close()
            moveTo(13f, 12.23f)
            lineToRelative(-1f, 0.6f)
            lineToRelative(-1f, -0.6f)
            verticalLineTo(3f)
            horizontalLineToRelative(2f)
            verticalLineTo(12.23f)
            close()
            }
        }
    }

    val MyLocation: ImageVector by lazy {
        materialIcon(name = "Filled.MyLocation") {
            materialPath {
            moveTo(12f, 8f)
            curveToRelative(-2.21f, 0f, -4f, 1.79f, -4f, 4f)
            reflectiveCurveToRelative(1.79f, 4f, 4f, 4f)
            reflectiveCurveToRelative(4f, -1.79f, 4f, -4f)
            reflectiveCurveToRelative(-1.79f, -4f, -4f, -4f)
            close()
            moveTo(20.94f, 11f)
            curveToRelative(-0.46f, -4.17f, -3.77f, -7.48f, -7.94f, -7.94f)
            lineTo(13f, 1f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2.06f)
            curveTo(6.83f, 3.52f, 3.52f, 6.83f, 3.06f, 11f)
            lineTo(1f, 11f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2.06f)
            curveToRelative(0.46f, 4.17f, 3.77f, 7.48f, 7.94f, 7.94f)
            lineTo(11f, 23f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-2.06f)
            curveToRelative(4.17f, -0.46f, 7.48f, -3.77f, 7.94f, -7.94f)
            lineTo(23f, 13f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2.06f)
            close()
            moveTo(12f, 19f)
            curveToRelative(-3.87f, 0f, -7f, -3.13f, -7f, -7f)
            reflectiveCurveToRelative(3.13f, -7f, 7f, -7f)
            reflectiveCurveToRelative(7f, 3.13f, 7f, 7f)
            reflectiveCurveToRelative(-3.13f, 7f, -7f, 7f)
            close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        materialIcon(name = "Filled.Pause") {
            materialPath {
            moveTo(6f, 19f)
            horizontalLineToRelative(4f)
            lineTo(10f, 5f)
            lineTo(6f, 5f)
            verticalLineToRelative(14f)
            close()
            moveTo(14f, 5f)
            verticalLineToRelative(14f)
            horizontalLineToRelative(4f)
            lineTo(18f, 5f)
            horizontalLineToRelative(-4f)
            close()
            }
        }
    }

    val PersonAdd: ImageVector by lazy {
        materialIcon(name = "Filled.PersonAdd") {
            materialPath {
            moveTo(15f, 12f)
            curveToRelative(2.21f, 0f, 4f, -1.79f, 4f, -4f)
            reflectiveCurveToRelative(-1.79f, -4f, -4f, -4f)
            reflectiveCurveToRelative(-4f, 1.79f, -4f, 4f)
            reflectiveCurveToRelative(1.79f, 4f, 4f, 4f)
            close()
            moveTo(6f, 10f)
            lineTo(6f, 7f)
            lineTo(4f, 7f)
            verticalLineToRelative(3f)
            lineTo(1f, 10f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-3f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-2f)
            lineTo(6f, 10f)
            close()
            moveTo(15f, 14f)
            curveToRelative(-2.67f, 0f, -8f, 1.34f, -8f, 4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(-2f)
            curveToRelative(0f, -2.66f, -5.33f, -4f, -8f, -4f)
            close()
            }
        }
    }

    val PlayCircle: ImageVector by lazy {
        materialIcon(name = "Filled.PlayCircle") {
            materialPath {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(9.5f, 16.5f)
            verticalLineToRelative(-9f)
            lineToRelative(7f, 4.5f)
            lineTo(9.5f, 16.5f)
            close()
            }
        }
    }

    val Psychology: ImageVector by lazy {
        materialIcon(name = "Filled.Psychology") {
            materialPath {
            moveTo(13f, 8.57f)
            curveToRelative(-0.79f, 0f, -1.43f, 0.64f, -1.43f, 1.43f)
            reflectiveCurveToRelative(0.64f, 1.43f, 1.43f, 1.43f)
            reflectiveCurveToRelative(1.43f, -0.64f, 1.43f, -1.43f)
            reflectiveCurveTo(13.79f, 8.57f, 13f, 8.57f)
            close()
            }
            materialPath {
            moveTo(13f, 3f)
            curveTo(9.25f, 3f, 6.2f, 5.94f, 6.02f, 9.64f)
            lineTo(4.1f, 12.2f)
            curveTo(3.85f, 12.53f, 4.09f, 13f, 4.5f, 13f)
            horizontalLineTo(6f)
            verticalLineToRelative(3f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(1f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(7f)
            verticalLineToRelative(-4.68f)
            curveToRelative(2.36f, -1.12f, 4f, -3.53f, 4f, -6.32f)
            curveTo(20f, 6.13f, 16.87f, 3f, 13f, 3f)
            close()
            moveTo(16f, 10f)
            curveToRelative(0f, 0.13f, -0.01f, 0.26f, -0.02f, 0.39f)
            lineToRelative(0.83f, 0.66f)
            curveToRelative(0.08f, 0.06f, 0.1f, 0.16f, 0.05f, 0.25f)
            lineToRelative(-0.8f, 1.39f)
            curveToRelative(-0.05f, 0.09f, -0.16f, 0.12f, -0.24f, 0.09f)
            lineToRelative(-0.99f, -0.4f)
            curveToRelative(-0.21f, 0.16f, -0.43f, 0.29f, -0.67f, 0.39f)
            lineTo(14f, 13.83f)
            curveToRelative(-0.01f, 0.1f, -0.1f, 0.17f, -0.2f, 0.17f)
            horizontalLineToRelative(-1.6f)
            curveToRelative(-0.1f, 0f, -0.18f, -0.07f, -0.2f, -0.17f)
            lineToRelative(-0.15f, -1.06f)
            curveToRelative(-0.25f, -0.1f, -0.47f, -0.23f, -0.68f, -0.39f)
            lineToRelative(-0.99f, 0.4f)
            curveToRelative(-0.09f, 0.03f, -0.2f, 0f, -0.25f, -0.09f)
            lineToRelative(-0.8f, -1.39f)
            curveToRelative(-0.05f, -0.08f, -0.03f, -0.19f, 0.05f, -0.25f)
            lineToRelative(0.84f, -0.66f)
            curveTo(10.01f, 10.26f, 10f, 10.13f, 10f, 10f)
            curveToRelative(0f, -0.13f, 0.02f, -0.27f, 0.04f, -0.39f)
            lineTo(9.19f, 8.95f)
            curveToRelative(-0.08f, -0.06f, -0.1f, -0.16f, -0.05f, -0.26f)
            lineToRelative(0.8f, -1.38f)
            curveToRelative(0.05f, -0.09f, 0.15f, -0.12f, 0.24f, -0.09f)
            lineToRelative(1f, 0.4f)
            curveToRelative(0.2f, -0.15f, 0.43f, -0.29f, 0.67f, -0.39f)
            lineToRelative(0.15f, -1.06f)
            curveTo(12.02f, 6.07f, 12.1f, 6f, 12.2f, 6f)
            horizontalLineToRelative(1.6f)
            curveToRelative(0.1f, 0f, 0.18f, 0.07f, 0.2f, 0.17f)
            lineToRelative(0.15f, 1.06f)
            curveToRelative(0.24f, 0.1f, 0.46f, 0.23f, 0.67f, 0.39f)
            lineToRelative(1f, -0.4f)
            curveToRelative(0.09f, -0.03f, 0.2f, 0f, 0.24f, 0.09f)
            lineToRelative(0.8f, 1.38f)
            curveToRelative(0.05f, 0.09f, 0.03f, 0.2f, -0.05f, 0.26f)
            lineToRelative(-0.85f, 0.66f)
            curveTo(15.99f, 9.73f, 16f, 9.86f, 16f, 10f)
            close()
            }
        }
    }

    val Remove: ImageVector by lazy {
        materialIcon(name = "Filled.Remove") {
            materialPath {
            moveTo(19f, 13f)
            horizontalLineTo(5f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(2f)
            close()
            }
        }
    }

    val Replay: ImageVector by lazy {
        materialIcon(name = "Filled.Replay") {
            materialPath {
            moveTo(12f, 5f)
            verticalLineTo(1f)
            lineTo(7f, 6f)
            lineToRelative(5f, 5f)
            verticalLineTo(7f)
            curveToRelative(3.31f, 0f, 6f, 2.69f, 6f, 6f)
            reflectiveCurveToRelative(-2.69f, 6f, -6f, 6f)
            reflectiveCurveToRelative(-6f, -2.69f, -6f, -6f)
            horizontalLineTo(4f)
            curveToRelative(0f, 4.42f, 3.58f, 8f, 8f, 8f)
            reflectiveCurveToRelative(8f, -3.58f, 8f, -8f)
            reflectiveCurveToRelative(-3.58f, -8f, -8f, -8f)
            close()
            }
        }
    }

    val Rule: ImageVector by lazy {
        materialIcon(name = "Filled.Rule") {
            materialPath {
            moveTo(16.54f, 11f)
            lineTo(13f, 7.46f)
            lineToRelative(1.41f, -1.41f)
            lineToRelative(2.12f, 2.12f)
            lineToRelative(4.24f, -4.24f)
            lineToRelative(1.41f, 1.41f)
            lineTo(16.54f, 11f)
            close()
            moveTo(11f, 7f)
            horizontalLineTo(2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(9f)
            verticalLineTo(7f)
            close()
            moveTo(21f, 13.41f)
            lineTo(19.59f, 12f)
            lineTo(17f, 14.59f)
            lineTo(14.41f, 12f)
            lineTo(13f, 13.41f)
            lineTo(15.59f, 16f)
            lineTo(13f, 18.59f)
            lineTo(14.41f, 20f)
            lineTo(17f, 17.41f)
            lineTo(19.59f, 20f)
            lineTo(21f, 18.59f)
            lineTo(18.41f, 16f)
            lineTo(21f, 13.41f)
            close()
            moveTo(11f, 15f)
            horizontalLineTo(2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(9f)
            verticalLineTo(15f)
            close()
            }
        }
    }

    val School: ImageVector by lazy {
        materialIcon(name = "Filled.School") {
            materialPath {
            moveTo(5f, 13.18f)
            verticalLineToRelative(4f)
            lineTo(12f, 21f)
            lineToRelative(7f, -3.82f)
            verticalLineToRelative(-4f)
            lineTo(12f, 17f)
            lineToRelative(-7f, -3.82f)
            close()
            moveTo(12f, 3f)
            lineTo(1f, 9f)
            lineToRelative(11f, 6f)
            lineToRelative(9f, -4.91f)
            verticalLineTo(17f)
            horizontalLineToRelative(2f)
            verticalLineTo(9f)
            lineTo(12f, 3f)
            close()
            }
        }
    }

    val Shuffle: ImageVector by lazy {
        materialIcon(name = "Filled.Shuffle") {
            materialPath {
            moveTo(10.59f, 9.17f)
            lineTo(5.41f, 4f)
            lineTo(4f, 5.41f)
            lineToRelative(5.17f, 5.17f)
            lineToRelative(1.42f, -1.41f)
            close()
            moveTo(14.5f, 4f)
            lineToRelative(2.04f, 2.04f)
            lineTo(4f, 18.59f)
            lineTo(5.41f, 20f)
            lineTo(17.96f, 7.46f)
            lineTo(20f, 9.5f)
            lineTo(20f, 4f)
            horizontalLineToRelative(-5.5f)
            close()
            moveTo(14.83f, 13.41f)
            lineToRelative(-1.41f, 1.41f)
            lineToRelative(3.13f, 3.13f)
            lineTo(14.5f, 20f)
            lineTo(20f, 20f)
            verticalLineToRelative(-5.5f)
            lineToRelative(-2.04f, 2.04f)
            lineToRelative(-3.13f, -3.13f)
            close()
            }
        }
    }

    val SkipNext: ImageVector by lazy {
        materialIcon(name = "Filled.SkipNext") {
            materialPath {
            moveTo(6f, 18f)
            lineToRelative(8.5f, -6f)
            lineTo(6f, 6f)
            verticalLineToRelative(12f)
            close()
            moveTo(16f, 6f)
            verticalLineToRelative(12f)
            horizontalLineToRelative(2f)
            verticalLineTo(6f)
            horizontalLineToRelative(-2f)
            close()
            }
        }
    }

    val SkipPrevious: ImageVector by lazy {
        materialIcon(name = "Filled.SkipPrevious") {
            materialPath {
            moveTo(6f, 6f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(12f)
            lineTo(6f, 18f)
            close()
            moveTo(9.5f, 12f)
            lineToRelative(8.5f, 6f)
            lineTo(18f, 6f)
            close()
            }
        }
    }

    val SmartToy: ImageVector by lazy {
        materialIcon(name = "Filled.SmartToy") {
            materialPath {
            moveTo(20f, 9f)
            verticalLineTo(7f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            horizontalLineToRelative(-3f)
            curveToRelative(0f, -1.66f, -1.34f, -3f, -3f, -3f)
            reflectiveCurveTo(9f, 3.34f, 9f, 5f)
            horizontalLineTo(6f)
            curveTo(4.9f, 5f, 4f, 5.9f, 4f, 7f)
            verticalLineToRelative(2f)
            curveToRelative(-1.66f, 0f, -3f, 1.34f, -3f, 3f)
            curveToRelative(0f, 1.66f, 1.34f, 3f, 3f, 3f)
            verticalLineToRelative(4f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(12f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineToRelative(-4f)
            curveToRelative(1.66f, 0f, 3f, -1.34f, 3f, -3f)
            curveTo(23f, 10.34f, 21.66f, 9f, 20f, 9f)
            close()
            moveTo(7.5f, 11.5f)
            curveTo(7.5f, 10.67f, 8.17f, 10f, 9f, 10f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            reflectiveCurveTo(9.83f, 13f, 9f, 13f)
            reflectiveCurveTo(7.5f, 12.33f, 7.5f, 11.5f)
            close()
            moveTo(16f, 17f)
            horizontalLineTo(8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(8f)
            verticalLineTo(17f)
            close()
            moveTo(15f, 13f)
            curveToRelative(-0.83f, 0f, -1.5f, -0.67f, -1.5f, -1.5f)
            reflectiveCurveTo(14.17f, 10f, 15f, 10f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            reflectiveCurveTo(15.83f, 13f, 15f, 13f)
            close()
            }
        }
    }

    val Sort: ImageVector by lazy {
        materialIcon(name = "Filled.Sort") {
            materialPath {
            moveTo(3f, 18f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(-2f)
            lineTo(3f, 16f)
            verticalLineToRelative(2f)
            close()
            moveTo(3f, 6f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(18f)
            lineTo(21f, 6f)
            lineTo(3f, 6f)
            close()
            moveTo(3f, 13f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(-2f)
            lineTo(3f, 11f)
            verticalLineToRelative(2f)
            close()
            }
        }
    }

    val Spellcheck: ImageVector by lazy {
        materialIcon(name = "Filled.Spellcheck") {
            materialPath {
            moveTo(12.45f, 16f)
            horizontalLineToRelative(2.09f)
            lineTo(9.43f, 3f)
            lineTo(7.57f, 3f)
            lineTo(2.46f, 16f)
            horizontalLineToRelative(2.09f)
            lineToRelative(1.12f, -3f)
            horizontalLineToRelative(5.64f)
            lineToRelative(1.14f, 3f)
            close()
            moveTo(6.43f, 11f)
            lineTo(8.5f, 5.48f)
            lineTo(10.57f, 11f)
            lineTo(6.43f, 11f)
            close()
            moveTo(21.59f, 11.59f)
            lineToRelative(-8.09f, 8.09f)
            lineTo(9.83f, 16f)
            lineToRelative(-1.41f, 1.41f)
            lineToRelative(5.09f, 5.09f)
            lineTo(23f, 13f)
            lineToRelative(-1.41f, -1.41f)
            close()
            }
        }
    }

    val SportsEsports: ImageVector by lazy {
        materialIcon(name = "Filled.SportsEsports") {
            materialPath {
            moveTo(21.58f, 16.09f)
            lineToRelative(-1.09f, -7.66f)
            curveTo(20.21f, 6.46f, 18.52f, 5f, 16.53f, 5f)
            horizontalLineTo(7.47f)
            curveTo(5.48f, 5f, 3.79f, 6.46f, 3.51f, 8.43f)
            lineToRelative(-1.09f, 7.66f)
            curveTo(2.2f, 17.63f, 3.39f, 19f, 4.94f, 19f)
            horizontalLineToRelative(0f)
            curveToRelative(0.68f, 0f, 1.32f, -0.27f, 1.8f, -0.75f)
            lineTo(9f, 16f)
            horizontalLineToRelative(6f)
            lineToRelative(2.25f, 2.25f)
            curveToRelative(0.48f, 0.48f, 1.13f, 0.75f, 1.8f, 0.75f)
            horizontalLineToRelative(0f)
            curveTo(20.61f, 19f, 21.8f, 17.63f, 21.58f, 16.09f)
            close()
            moveTo(11f, 11f)
            horizontalLineTo(9f)
            verticalLineToRelative(2f)
            horizontalLineTo(8f)
            verticalLineToRelative(-2f)
            horizontalLineTo(6f)
            verticalLineToRelative(-1f)
            horizontalLineToRelative(2f)
            verticalLineTo(8f)
            horizontalLineToRelative(1f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2f)
            verticalLineTo(11f)
            close()
            moveTo(15f, 10f)
            curveToRelative(-0.55f, 0f, -1f, -0.45f, -1f, -1f)
            curveToRelative(0f, -0.55f, 0.45f, -1f, 1f, -1f)
            reflectiveCurveToRelative(1f, 0.45f, 1f, 1f)
            curveTo(16f, 9.55f, 15.55f, 10f, 15f, 10f)
            close()
            moveTo(17f, 13f)
            curveToRelative(-0.55f, 0f, -1f, -0.45f, -1f, -1f)
            curveToRelative(0f, -0.55f, 0.45f, -1f, 1f, -1f)
            reflectiveCurveToRelative(1f, 0.45f, 1f, 1f)
            curveTo(18f, 12.55f, 17.55f, 13f, 17f, 13f)
            close()
            }
        }
    }

    val Stars: ImageVector by lazy {
        materialIcon(name = "Filled.Stars") {
            materialPath {
            moveTo(11.99f, 2f)
            curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.47f, 10f, 9.99f, 10f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
            close()
            moveTo(16.23f, 18f)
            lineTo(12f, 15.45f)
            lineTo(7.77f, 18f)
            lineToRelative(1.12f, -4.81f)
            lineToRelative(-3.73f, -3.23f)
            lineToRelative(4.92f, -0.42f)
            lineTo(12f, 5f)
            lineToRelative(1.92f, 4.53f)
            lineToRelative(4.92f, 0.42f)
            lineToRelative(-3.73f, 3.23f)
            lineTo(16.23f, 18f)
            close()
            }
        }
    }

    val Stop: ImageVector by lazy {
        materialIcon(name = "Filled.Stop") {
            materialPath {
            moveTo(6f, 6f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(12f)
            horizontalLineTo(6f)
            close()
            }
        }
    }

    val SwapHoriz: ImageVector by lazy {
        materialIcon(name = "Filled.SwapHoriz") {
            materialPath {
            moveTo(6.99f, 11f)
            lineTo(3f, 15f)
            lineToRelative(3.99f, 4f)
            verticalLineToRelative(-3f)
            horizontalLineTo(14f)
            verticalLineToRelative(-2f)
            horizontalLineTo(6.99f)
            verticalLineToRelative(-3f)
            close()
            moveTo(21f, 9f)
            lineToRelative(-3.99f, -4f)
            verticalLineToRelative(3f)
            horizontalLineTo(10f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(7.01f)
            verticalLineToRelative(3f)
            lineTo(21f, 9f)
            close()
            }
        }
    }

    val TextFields: ImageVector by lazy {
        materialIcon(name = "Filled.TextFields") {
            materialPath {
            moveTo(2.5f, 4f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(5f)
            verticalLineToRelative(12f)
            horizontalLineToRelative(3f)
            verticalLineTo(7f)
            horizontalLineToRelative(5f)
            verticalLineTo(4f)
            horizontalLineTo(2.5f)
            close()
            moveTo(21.5f, 9f)
            horizontalLineToRelative(-9f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(7f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-7f)
            horizontalLineToRelative(3f)
            verticalLineTo(9f)
            close()
            }
        }
    }

    val Timer: ImageVector by lazy {
        materialIcon(name = "Filled.Timer") {
            materialPath {
            moveTo(9f, 1f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-6f)
            close()
            }
            materialPath {
            moveTo(19.03f, 7.39f)
            lineToRelative(1.42f, -1.42f)
            curveToRelative(-0.43f, -0.51f, -0.9f, -0.99f, -1.41f, -1.41f)
            lineToRelative(-1.42f, 1.42f)
            curveTo(16.07f, 4.74f, 14.12f, 4f, 12f, 4f)
            curveToRelative(-4.97f, 0f, -9f, 4.03f, -9f, 9f)
            curveToRelative(0f, 4.97f, 4.02f, 9f, 9f, 9f)
            reflectiveCurveToRelative(9f, -4.03f, 9f, -9f)
            curveTo(21f, 10.88f, 20.26f, 8.93f, 19.03f, 7.39f)
            close()
            moveTo(13f, 14f)
            horizontalLineToRelative(-2f)
            verticalLineTo(8f)
            horizontalLineToRelative(2f)
            verticalLineTo(14f)
            close()
            }
        }
    }

    val TouchApp: ImageVector by lazy {
        materialIcon(name = "Filled.TouchApp") {
            materialPath {
            moveTo(9f, 11.24f)
            verticalLineTo(7.5f)
            curveTo(9f, 6.12f, 10.12f, 5f, 11.5f, 5f)
            reflectiveCurveTo(14f, 6.12f, 14f, 7.5f)
            verticalLineToRelative(3.74f)
            curveToRelative(1.21f, -0.81f, 2f, -2.18f, 2f, -3.74f)
            curveTo(16f, 5.01f, 13.99f, 3f, 11.5f, 3f)
            reflectiveCurveTo(7f, 5.01f, 7f, 7.5f)
            curveTo(7f, 9.06f, 7.79f, 10.43f, 9f, 11.24f)
            close()
            moveTo(18.84f, 15.87f)
            lineToRelative(-4.54f, -2.26f)
            curveToRelative(-0.17f, -0.07f, -0.35f, -0.11f, -0.54f, -0.11f)
            horizontalLineTo(13f)
            verticalLineToRelative(-6f)
            curveTo(13f, 6.67f, 12.33f, 6f, 11.5f, 6f)
            reflectiveCurveTo(10f, 6.67f, 10f, 7.5f)
            verticalLineToRelative(10.74f)
            curveToRelative(-3.6f, -0.76f, -3.54f, -0.75f, -3.67f, -0.75f)
            curveToRelative(-0.31f, 0f, -0.59f, 0.13f, -0.79f, 0.33f)
            lineToRelative(-0.79f, 0.8f)
            lineToRelative(4.94f, 4.94f)
            curveTo(9.96f, 23.83f, 10.34f, 24f, 10.75f, 24f)
            horizontalLineToRelative(6.79f)
            curveToRelative(0.75f, 0f, 1.33f, -0.55f, 1.44f, -1.28f)
            lineToRelative(0.75f, -5.27f)
            curveToRelative(0.01f, -0.07f, 0.02f, -0.14f, 0.02f, -0.2f)
            curveTo(19.75f, 16.63f, 19.37f, 16.09f, 18.84f, 15.87f)
            close()
            }
        }
    }

    val TrendingUp: ImageVector by lazy {
        materialIcon(name = "Filled.TrendingUp") {
            materialPath {
            moveTo(16f, 6f)
            lineToRelative(2.29f, 2.29f)
            lineToRelative(-4.88f, 4.88f)
            lineToRelative(-4f, -4f)
            lineTo(2f, 16.59f)
            lineTo(3.41f, 18f)
            lineToRelative(6f, -6f)
            lineToRelative(4f, 4f)
            lineToRelative(6.3f, -6.29f)
            lineTo(22f, 12f)
            verticalLineTo(6f)
            close()
            }
        }
    }

    val Tune: ImageVector by lazy {
        materialIcon(name = "Filled.Tune") {
            materialPath {
            moveTo(3f, 17f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(-2f)
            lineTo(3f, 17f)
            close()
            moveTo(3f, 5f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            lineTo(13f, 5f)
            lineTo(3f, 5f)
            close()
            moveTo(13f, 21f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(2f)
            close()
            moveTo(7f, 9f)
            verticalLineToRelative(2f)
            lineTo(3f, 11f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2f)
            lineTo(9f, 9f)
            lineTo(7f, 9f)
            close()
            moveTo(21f, 13f)
            verticalLineToRelative(-2f)
            lineTo(11f, 11f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            close()
            moveTo(15f, 9f)
            horizontalLineToRelative(2f)
            lineTo(17f, 7f)
            horizontalLineToRelative(4f)
            lineTo(21f, 5f)
            horizontalLineToRelative(-4f)
            lineTo(17f, 3f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            close()
            }
        }
    }

    val Undo: ImageVector by lazy {
        materialIcon(name = "Filled.Undo") {
            materialPath {
            moveTo(12.5f, 8f)
            curveToRelative(-2.65f, 0f, -5.05f, 0.99f, -6.9f, 2.6f)
            lineTo(2f, 7f)
            verticalLineToRelative(9f)
            horizontalLineToRelative(9f)
            lineToRelative(-3.62f, -3.62f)
            curveToRelative(1.39f, -1.16f, 3.16f, -1.88f, 5.12f, -1.88f)
            curveToRelative(3.54f, 0f, 6.55f, 2.31f, 7.6f, 5.5f)
            lineToRelative(2.37f, -0.78f)
            curveTo(21.08f, 11.03f, 17.15f, 8f, 12.5f, 8f)
            close()
            }
        }
    }

    val Visibility: ImageVector by lazy {
        materialIcon(name = "Filled.Visibility") {
            materialPath {
            moveTo(12f, 4.5f)
            curveTo(7f, 4.5f, 2.73f, 7.61f, 1f, 12f)
            curveToRelative(1.73f, 4.39f, 6f, 7.5f, 11f, 7.5f)
            reflectiveCurveToRelative(9.27f, -3.11f, 11f, -7.5f)
            curveToRelative(-1.73f, -4.39f, -6f, -7.5f, -11f, -7.5f)
            close()
            moveTo(12f, 17f)
            curveToRelative(-2.76f, 0f, -5f, -2.24f, -5f, -5f)
            reflectiveCurveToRelative(2.24f, -5f, 5f, -5f)
            reflectiveCurveToRelative(5f, 2.24f, 5f, 5f)
            reflectiveCurveToRelative(-2.24f, 5f, -5f, 5f)
            close()
            moveTo(12f, 9f)
            curveToRelative(-1.66f, 0f, -3f, 1.34f, -3f, 3f)
            reflectiveCurveToRelative(1.34f, 3f, 3f, 3f)
            reflectiveCurveToRelative(3f, -1.34f, 3f, -3f)
            reflectiveCurveToRelative(-1.34f, -3f, -3f, -3f)
            close()
            }
        }
    }

    val Whatshot: ImageVector by lazy {
        materialIcon(name = "Filled.Whatshot") {
            materialPath {
            moveTo(13.5f, 0.67f)
            reflectiveCurveToRelative(0.74f, 2.65f, 0.74f, 4.8f)
            curveToRelative(0f, 2.06f, -1.35f, 3.73f, -3.41f, 3.73f)
            curveToRelative(-2.07f, 0f, -3.63f, -1.67f, -3.63f, -3.73f)
            lineToRelative(0.03f, -0.36f)
            curveTo(5.21f, 7.51f, 4f, 10.62f, 4f, 14f)
            curveToRelative(0f, 4.42f, 3.58f, 8f, 8f, 8f)
            reflectiveCurveToRelative(8f, -3.58f, 8f, -8f)
            curveTo(20f, 8.61f, 17.41f, 3.8f, 13.5f, 0.67f)
            close()
            moveTo(11.71f, 19f)
            curveToRelative(-1.78f, 0f, -3.22f, -1.4f, -3.22f, -3.14f)
            curveToRelative(0f, -1.62f, 1.05f, -2.76f, 2.81f, -3.12f)
            curveToRelative(1.77f, -0.36f, 3.6f, -1.21f, 4.62f, -2.58f)
            curveToRelative(0.39f, 1.29f, 0.59f, 2.65f, 0.59f, 4.04f)
            curveToRelative(0f, 2.65f, -2.15f, 4.8f, -4.8f, 4.8f)
            close()
            }
        }
    }

    val WorkspacePremium: ImageVector by lazy {
        materialIcon(name = "Filled.WorkspacePremium") {
            materialPath {
            moveTo(9.68f, 13.69f)
            lineTo(12f, 11.93f)
            lineToRelative(2.31f, 1.76f)
            lineToRelative(-0.88f, -2.85f)
            lineTo(15.75f, 9f)
            horizontalLineToRelative(-2.84f)
            lineTo(12f, 6.19f)
            lineTo(11.09f, 9f)
            horizontalLineTo(8.25f)
            lineToRelative(2.31f, 1.84f)
            lineTo(9.68f, 13.69f)
            close()
            moveTo(20f, 10f)
            curveToRelative(0f, -4.42f, -3.58f, -8f, -8f, -8f)
            reflectiveCurveToRelative(-8f, 3.58f, -8f, 8f)
            curveToRelative(0f, 2.03f, 0.76f, 3.87f, 2f, 5.28f)
            verticalLineTo(23f)
            lineToRelative(6f, -2f)
            lineToRelative(6f, 2f)
            verticalLineToRelative(-7.72f)
            curveTo(19.24f, 13.87f, 20f, 12.03f, 20f, 10f)
            close()
            moveTo(12f, 4f)
            curveToRelative(3.31f, 0f, 6f, 2.69f, 6f, 6f)
            reflectiveCurveToRelative(-2.69f, 6f, -6f, 6f)
            reflectiveCurveToRelative(-6f, -2.69f, -6f, -6f)
            reflectiveCurveTo(8.69f, 4f, 12f, 4f)
            close()
            }
        }
    }

    val Palette: ImageVector by lazy {
        materialIcon(name = "Filled.Palette") {
            materialPath {
            moveTo(12f, 2f)
            curveTo(6.49f, 2f, 2f, 6.49f, 2f, 12f)
            reflectiveCurveToRelative(4.49f, 10f, 10f, 10f)
            curveToRelative(1.38f, 0f, 2.5f, -1.12f, 2.5f, -2.5f)
            curveToRelative(0f, -0.61f, -0.23f, -1.2f, -0.64f, -1.67f)
            curveToRelative(-0.08f, -0.1f, -0.13f, -0.21f, -0.13f, -0.33f)
            curveToRelative(0f, -0.28f, 0.22f, -0.5f, 0.5f, -0.5f)
            horizontalLineTo(16f)
            curveToRelative(3.31f, 0f, 6f, -2.69f, 6f, -6f)
            curveTo(22f, 6.04f, 17.51f, 2f, 12f, 2f)
            close()
            moveTo(17.5f, 13f)
            curveToRelative(-0.83f, 0f, -1.5f, -0.67f, -1.5f, -1.5f)
            curveToRelative(0f, -0.83f, 0.67f, -1.5f, 1.5f, -1.5f)
            reflectiveCurveToRelative(1.5f, 0.67f, 1.5f, 1.5f)
            curveTo(19f, 12.33f, 18.33f, 13f, 17.5f, 13f)
            close()
            moveTo(14.5f, 9f)
            curveTo(13.67f, 9f, 13f, 8.33f, 13f, 7.5f)
            curveTo(13f, 6.67f, 13.67f, 6f, 14.5f, 6f)
            reflectiveCurveTo(16f, 6.67f, 16f, 7.5f)
            curveTo(16f, 8.33f, 15.33f, 9f, 14.5f, 9f)
            close()
            moveTo(5f, 11.5f)
            curveTo(5f, 10.67f, 5.67f, 10f, 6.5f, 10f)
            reflectiveCurveTo(8f, 10.67f, 8f, 11.5f)
            curveTo(8f, 12.33f, 7.33f, 13f, 6.5f, 13f)
            reflectiveCurveTo(5f, 12.33f, 5f, 11.5f)
            close()
            moveTo(11f, 7.5f)
            curveTo(11f, 8.33f, 10.33f, 9f, 9.5f, 9f)
            reflectiveCurveTo(8f, 8.33f, 8f, 7.5f)
            curveTo(8f, 6.67f, 8.67f, 6f, 9.5f, 6f)
            reflectiveCurveTo(11f, 6.67f, 11f, 7.5f)
            close()
            }
        }
    }

    val Style: ImageVector by lazy {
        materialIcon(name = "Filled.Style") {
            materialPath {
            moveTo(2.53f, 19.65f)
            lineToRelative(1.34f, 0.56f)
            verticalLineToRelative(-9.03f)
            lineToRelative(-2.43f, 5.86f)
            curveToRelative(-0.41f, 1.02f, 0.08f, 2.19f, 1.09f, 2.61f)
            close()
            moveTo(22.03f, 15.95f)
            lineTo(17.07f, 3.98f)
            curveToRelative(-0.31f, -0.75f, -1.04f, -1.21f, -1.81f, -1.23f)
            curveToRelative(-0.26f, 0f, -0.53f, 0.04f, -0.79f, 0.15f)
            lineTo(7.1f, 5.95f)
            curveToRelative(-0.75f, 0.31f, -1.21f, 1.03f, -1.23f, 1.8f)
            curveToRelative(-0.01f, 0.27f, 0.04f, 0.54f, 0.15f, 0.8f)
            lineToRelative(4.96f, 11.97f)
            curveToRelative(0.31f, 0.76f, 1.05f, 1.22f, 1.83f, 1.23f)
            curveToRelative(0.26f, 0f, 0.52f, -0.05f, 0.77f, -0.15f)
            lineToRelative(7.36f, -3.05f)
            curveToRelative(1.02f, -0.42f, 1.51f, -1.59f, 1.09f, -2.6f)
            close()
            moveTo(7.88f, 8.75f)
            curveToRelative(-0.55f, 0f, -1f, -0.45f, -1f, -1f)
            reflectiveCurveToRelative(0.45f, -1f, 1f, -1f)
            reflectiveCurveToRelative(1f, 0.45f, 1f, 1f)
            reflectiveCurveToRelative(-0.45f, 1f, -1f, 1f)
            close()
            moveTo(5.88f, 19.75f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(1.45f)
            lineToRelative(-3.45f, -8.34f)
            verticalLineToRelative(6.34f)
            close()
            }
        }
    }

    val Restore: ImageVector by lazy {
        materialIcon(name = "Filled.Restore") {
            materialPath {
            moveTo(13f, 3f)
            curveToRelative(-4.97f, 0f, -9f, 4.03f, -9f, 9f)
            lineTo(1f, 12f)
            lineToRelative(3.89f, 3.89f)
            lineToRelative(0.07f, 0.14f)
            lineTo(9f, 12f)
            lineTo(6f, 12f)
            curveToRelative(0f, -3.87f, 3.13f, -7f, 7f, -7f)
            reflectiveCurveToRelative(7f, 3.13f, 7f, 7f)
            reflectiveCurveToRelative(-3.13f, 7f, -7f, 7f)
            curveToRelative(-1.93f, 0f, -3.68f, -0.79f, -4.94f, -2.06f)
            lineToRelative(-1.42f, 1.42f)
            curveTo(8.27f, 19.99f, 10.51f, 21f, 13f, 21f)
            curveToRelative(4.97f, 0f, 9f, -4.03f, 9f, -9f)
            reflectiveCurveToRelative(-4.03f, -9f, -9f, -9f)
            close()
            moveTo(12f, 8f)
            verticalLineToRelative(5f)
            lineToRelative(4.28f, 2.54f)
            lineToRelative(0.72f, -1.21f)
            lineToRelative(-3.5f, -2.08f)
            lineTo(13.5f, 8f)
            lineTo(12f, 8f)
            close()
            }
        }
    }

    val EventAvailable: ImageVector by lazy {
        materialIcon(name = "Filled.EventAvailable") {
            materialPath {
            moveTo(16.53f, 11.06f)
            lineTo(15.47f, 10f)
            lineToRelative(-4.88f, 4.88f)
            lineToRelative(-2.12f, -2.12f)
            lineToRelative(-1.06f, 1.06f)
            lineTo(10.59f, 17f)
            lineToRelative(5.94f, -5.94f)
            close()
            moveTo(19f, 3f)
            horizontalLineToRelative(-1f)
            lineTo(18f, 1f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            lineTo(8f, 3f)
            lineTo(8f, 1f)
            lineTo(6f, 1f)
            verticalLineToRelative(2f)
            lineTo(5f, 3f)
            curveToRelative(-1.11f, 0f, -1.99f, 0.9f, -1.99f, 2f)
            lineTo(3f, 19f)
            curveToRelative(0f, 1.1f, 0.89f, 2f, 2f, 2f)
            horizontalLineToRelative(14f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            lineTo(21f, 5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(19f, 19f)
            lineTo(5f, 19f)
            lineTo(5f, 8f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(11f)
            close()
            }
        }
    }

    val Image: ImageVector by lazy {
        materialIcon(name = "Filled.Image") {
            materialPath {
                moveTo(21f, 19f)
                verticalLineTo(5f)
                curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
                horizontalLineTo(5f)
                curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
                verticalLineToRelative(14f)
                curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                horizontalLineToRelative(14f)
                curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
                close()
                moveTo(8.5f, 13.5f)
                lineToRelative(2.5f, 3.01f)
                lineTo(14.5f, 12f)
                lineToRelative(4.5f, 6f)
                horizontalLineTo(5f)
                lineToRelative(3.5f, -4.5f)
                close()
            }
        }
    }

    val Nfc: ImageVector by lazy {
        materialIcon(name = "Filled.Nfc") {
            materialPath {
                moveTo(20f, 2f)
                horizontalLineTo(4f)
                curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
                verticalLineToRelative(16f)
                curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                horizontalLineToRelative(16f)
                curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
                verticalLineTo(4f)
                curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
                close()
                moveTo(20f, 20f)
                horizontalLineTo(4f)
                verticalLineTo(4f)
                horizontalLineToRelative(16f)
                verticalLineToRelative(16f)
                close()
                moveTo(18f, 6f)
                horizontalLineToRelative(-5f)
                curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
                verticalLineToRelative(2.28f)
                curveToRelative(-0.6f, 0.35f, -1f, 0.98f, -1f, 1.72f)
                curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                reflectiveCurveToRelative(2f, -0.9f, 2f, -2f)
                curveToRelative(0f, -0.74f, -0.4f, -1.38f, -1f, -1.72f)
                verticalLineTo(8f)
                horizontalLineToRelative(3f)
                verticalLineToRelative(8f)
                horizontalLineTo(8f)
                verticalLineTo(8f)
                horizontalLineToRelative(2f)
                verticalLineTo(6f)
                horizontalLineTo(6f)
                verticalLineToRelative(12f)
                horizontalLineToRelative(12f)
                verticalLineTo(6f)
                close()
            }
        }
    }

    val Sensors: ImageVector by lazy {
        materialIcon(name = "Filled.Sensors") {
            materialPath {
                moveTo(7.76f, 16.24f)
                lineToRelative(-1.41f, 1.41f)
                curveTo(4.78f, 16.1f, 4f, 14.05f, 4f, 12f)
                reflectiveCurveToRelative(0.78f, -4.1f, 2.34f, -5.66f)
                lineToRelative(1.41f, 1.41f)
                curveTo(6.59f, 8.93f, 6f, 10.46f, 6f, 12f)
                reflectiveCurveToRelative(0.59f, 3.07f, 1.76f, 4.24f)
                close()
                moveTo(16.24f, 7.76f)
                lineToRelative(1.41f, -1.41f)
                curveTo(19.22f, 7.9f, 20f, 9.95f, 20f, 12f)
                reflectiveCurveToRelative(-0.78f, 4.1f, -2.34f, 5.66f)
                lineToRelative(-1.41f, -1.41f)
                curveTo(17.41f, 15.07f, 18f, 13.54f, 18f, 12f)
                reflectiveCurveToRelative(-0.59f, -3.07f, -1.76f, -4.24f)
                close()
                moveTo(12f, 10f)
                curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
                reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
                reflectiveCurveToRelative(2f, -0.9f, 2f, -2f)
                reflectiveCurveToRelative(-0.9f, -2f, -2f, -2f)
                close()
                moveTo(4.93f, 4.93f)
                lineTo(3.51f, 3.51f)
                curveTo(1.17f, 5.86f, 0f, 8.93f, 0f, 12f)
                reflectiveCurveToRelative(1.17f, 6.14f, 3.51f, 8.49f)
                lineToRelative(1.41f, -1.41f)
                curveTo(2.98f, 17.13f, 2f, 14.57f, 2f, 12f)
                reflectiveCurveToRelative(0.98f, -5.13f, 2.93f, -7.07f)
                close()
                moveTo(20.49f, 3.51f)
                lineToRelative(-1.41f, 1.41f)
                curveTo(21.02f, 6.87f, 22f, 9.43f, 22f, 12f)
                reflectiveCurveToRelative(-0.98f, 5.13f, -2.93f, 7.07f)
                lineToRelative(1.41f, 1.41f)
                curveTo(22.83f, 18.14f, 24f, 15.07f, 24f, 12f)
                reflectiveCurveToRelative(-1.17f, -6.14f, -3.51f, -8.49f)
                close()
            }
        }
    }

    val QrCode: ImageVector by lazy {
        materialIcon(name = "Filled.QrCode2") {
            materialPath {
                moveTo(3f, 3f)
                horizontalLineToRelative(8f)
                verticalLineToRelative(8f)
                horizontalLineTo(3f)
                verticalLineTo(3f)
                close()
                moveTo(5f, 5f)
                verticalLineToRelative(4f)
                horizontalLineToRelative(4f)
                verticalLineTo(5f)
                horizontalLineTo(5f)
                close()
                moveTo(13f, 3f)
                horizontalLineToRelative(8f)
                verticalLineToRelative(8f)
                horizontalLineToRelative(-8f)
                verticalLineTo(3f)
                close()
                moveTo(15f, 5f)
                verticalLineToRelative(4f)
                horizontalLineToRelative(4f)
                verticalLineTo(5f)
                horizontalLineTo(15f)
                close()
                moveTo(3f, 13f)
                horizontalLineToRelative(8f)
                verticalLineToRelative(8f)
                horizontalLineTo(3f)
                verticalLineTo(13f)
                close()
                moveTo(5f, 15f)
                verticalLineToRelative(4f)
                horizontalLineToRelative(4f)
                verticalLineTo(15f)
                horizontalLineTo(5f)
                close()
                moveTo(13f, 13f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(13f)
                close()
                moveTo(15f, 15f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(15f)
                close()
                moveTo(17f, 13f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(13f)
                close()
                moveTo(19f, 15f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(15f)
                close()
                moveTo(13f, 17f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(17f)
                close()
                moveTo(17f, 17f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(17f)
                close()
                moveTo(15f, 19f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(19f)
                close()
                moveTo(19f, 19f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(-2f)
                verticalLineTo(19f)
                close()
            }
        }
    }
}

