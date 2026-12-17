package com.cbx.reader.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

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

private val DefaultLightColorScheme = lightColorScheme()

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
        content = content
    )
}
