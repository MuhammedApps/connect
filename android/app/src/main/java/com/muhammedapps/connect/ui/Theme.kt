package com.muhammedapps.connect.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.muhammedapps.connect.Connect

private val Dark = darkColorScheme(
    primary = Color(0xFF0A84FF), onPrimary = Color.White,
    background = Color(0xFF081120), onBackground = Color.White,
    surface = Color(0xFF0D1B2A), onSurface = Color.White,
    surfaceVariant = Color(0xFF121F38), onSurfaceVariant = Color(0xFF8FA6C8),
    secondaryContainer = Color(0xFF152C55), onSecondaryContainer = Color.White,
    surfaceContainer = Color(0xFF0D1B2A), surfaceContainerHigh = Color(0xFF121F38),
    surfaceContainerHighest = Color(0xFF121F38), outline = Color(0xFF1F3154),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0066FF), onPrimary = Color.White,
    background = Color(0xFFEEF5FF), onBackground = Color(0xFF0D1B2A),
    surface = Color.White, onSurface = Color(0xFF0D1B2A),
    surfaceVariant = Color.White, onSurfaceVariant = Color(0xFF55698A),
    secondaryContainer = Color(0xFFE0EDFF), onSecondaryContainer = Color(0xFF0D1B2A),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color.White, outline = Color(0xFFCFE0F7),
)

/** "system", "light" veya "dark". */
@Composable
fun ConnectTheme(mode: String? = null, content: @Composable () -> Unit) {
    val chosen = mode ?: Connect.prefs(LocalContext.current).getString("theme", "system")
    val dark = if (chosen == "system") isSystemInDarkTheme() else chosen == "dark"
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

/** Linux arayüzüyle aynı özgün çizgi simgeleri. */
object Icons {
    private fun icon(path: String): ImageVector =
        ImageVector.Builder(defaultWidth = 26.dp, defaultHeight = 26.dp,
            viewportWidth = 24f, viewportHeight = 24f)
            .addPath(PathParser().parsePathString(path).toNodes(),
                stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            .build()

    val home = icon("M4 11 L12 4 L20 11 M6 10 V20 H18 V10")
    val file = icon("M7 3 H14 L19 8 V21 H7 Z M14 3 V8 H19")
    val clip = icon("M7 5 H17 V21 H7 Z M10 3 H14 V7 H10 Z M10 12 H14 M10 16 H14")
    val bell = icon("M6 17 V11 A6 6 0 0 1 18 11 V17 M4 17 H20 M10 20 H14")
    val devices = icon("M3 5 H15 V15 H3 Z M6 19 H12 M17 9 H21 V20 H17 Z")
    val settings = icon("M4 7 H20 M4 17 H20 M9 4 V10 M15 14 V20")
    val touch = icon("M7 3 H17 A2 2 0 0 1 19 5 V19 A2 2 0 0 1 17 21 H7 A2 2 0 0 1 5 19 V5 A2 2 0 0 1 7 3 M5 15 H19 M12 15 V21")
    val media = icon("M9 18 V5 L19 3 V16 M9 18 A3 3 0 1 1 8.9 17 M19 16 A3 3 0 1 1 18.9 15")
    val slides = icon("M3 4 H21 V16 H3 Z M12 16 V21 M8 21 H16 M10 7 L15 10 L10 13 Z")
    val link = icon("M10 14 L14 10 M8 11 L5 14 A3.5 3.5 0 0 0 10 19 L13 16 M11 8 L14 5 A3.5 3.5 0 0 1 19 10 L16 13")
}
