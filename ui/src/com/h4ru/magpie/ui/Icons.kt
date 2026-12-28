package com.h4ru.magpie.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

object Icons {
    val Down = icon("M12 5v14M19 12l-7 7l-7 -7", 2.5f)
    val Check = icon("M20 6L9 17L4 12", 2.5f)
    val Close = icon("M6 6L18 18M18 6L6 18", 2.5f)
    val Retry = icon("M23 4v6h-6M20.49 15a9 9 0 1 1 -2.12 -9.36L23 10")
    val Back = icon("M19 12H5M12 19l-7 -7l7 -7")
    val Paste = icon("M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2H6a2 2 0 0 1 -2 -2V6a2 2 0 0 1 2 -2h2M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1 -1 1H9a1 1 0 0 1 -1 -1V3a1 1 0 0 1 1 -1z")
    val Settings = icon("M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6")

    val Search = icon("M11 19a8 8 0 1 0 0 -16a8 8 0 0 0 0 16zM21 21l-4.35 -4.35")
    val Grid = icon("M3 3h7v7H3zM14 3h7v7h-7zM14 14h7v7h-7zM3 14h7v7H3z")
    val Rows = icon("M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01")
    val Play = icon("M6 4l14 8l-14 8z")
    val Pause = icon("M8 4v16M16 4v16", 3f)

    val Folder: ImageVector = ImageVector.Builder(defaultWidth = 32.dp, defaultHeight = 32.dp, viewportWidth = 48f, viewportHeight = 48f)
        .addPath(addPathNodes("M4 16V12Q4 8 8 8H18L22 12H40Q44 12 44 16V36Q44 40 40 40H8Q4 40 4 36Z"), fill = SolidColor(Color.Black)).build()

    private fun icon(path: String, width: Float = 2f) = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}
