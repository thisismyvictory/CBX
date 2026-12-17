package com.cbx.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cbx.reader.domain.model.ThemeMode
import com.cbx.reader.ui.navigation.CbxNavGraph
import com.cbx.reader.ui.theme.CbxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = applicationContext as CbxApplication

        setContent {
            val themeMode by app.preferencesRepository.themeMode
                .collectAsStateWithLifecycle(initialValue = ThemeMode.DARK)

            val useDarkTheme = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            CbxTheme(darkTheme = useDarkTheme, dynamicColor = true) {
                CbxNavGraph()
            }
        }
    }
}
