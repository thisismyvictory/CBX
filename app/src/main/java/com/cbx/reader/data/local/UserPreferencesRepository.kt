package com.cbx.reader.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cbx.reader.domain.model.ReadingMode
import com.cbx.reader.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cbx_preferences")

class UserPreferencesRepository(
    private val context: Context
) {
    private object Keys {
        val FOLDER_URI = stringPreferencesKey("comics_folder_uri")
        val ROOT_FOLDER_NAME = stringPreferencesKey("root_folder_name")
        val READING_MODE = stringPreferencesKey("reading_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val READER_BRIGHTNESS = floatPreferencesKey("reader_brightness")
    }

    val folderUri: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.FOLDER_URI]
    }

    val rootFolderName: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.ROOT_FOLDER_NAME] ?: "Biblioteca"
    }

    val readingMode: Flow<ReadingMode> = context.dataStore.data.map { prefs ->
        val raw = prefs[Keys.READING_MODE]
        ReadingMode.entries.firstOrNull { it.name == raw } ?: ReadingMode.HORIZONTAL
    }

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        val raw = prefs[Keys.THEME_MODE]
        ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.DARK
    }

    val readerBrightness: Flow<Float> = context.dataStore.data.map { prefs ->
        prefs[Keys.READER_BRIGHTNESS] ?: -1f
    }

    suspend fun getFolderUriOnce(): String? = folderUri.first()

    suspend fun saveFolderUri(uri: String, rootName: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.FOLDER_URI] = uri
            prefs[Keys.ROOT_FOLDER_NAME] = rootName
        }
    }

    suspend fun saveReadingMode(mode: ReadingMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.READING_MODE] = mode.name
        }
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun saveReaderBrightness(brightness: Float) {
        val sanitized = if (brightness < 0f) -1f else brightness.coerceIn(0.05f, 1.0f)
        context.dataStore.edit { prefs ->
            prefs[Keys.READER_BRIGHTNESS] = sanitized
        }
    }
}
