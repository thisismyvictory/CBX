package com.cbx.reader.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DefaultDarkColorScheme = darkColorScheme(
    primary = CbxPrimary,
    onPrimary = CbxOnPrimary,
    secondary = CbxSecondary,
    background = CbxBackground,
    surface = CbxSurface,
    surfaceVariant = CbxSurfaceVariant,
    onBackground = CbxOnSurface,
    onSurface = CbxOnSurface,
    onSurfaceVariant = CbxOnSurfaceVariant,
    outline = CbxOutline
)

private val DefaultLightColorScheme = lightColorScheme(
    primary = CbxLightPrimary,
    onPrimary = CbxLightOnPrimary,
    secondary = CbxLightSecondary,
    onSecondary = CbxLightOnSecondary,
    background = CbxLightBackground,
    surface = CbxLightSurface,
    surfaceVariant = CbxLightSurfaceVariant,
    onBackground = CbxLightOnSurface,
    onSurface = CbxLightOnSurface,
    onSurfaceVariant = CbxLightOnSurfaceVariant,
    outline = CbxLightOutline
)

val CbxShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun CbxTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DefaultDarkColorScheme
        else -> DefaultLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = CbxTypography,
        shapes = CbxShapes,
        content = content
    )
}
