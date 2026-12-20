package com.cbx.reader.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cbx.reader.R
import com.cbx.reader.domain.model.ReadingMode
import com.cbx.reader.domain.model.ThemeMode
import com.cbx.reader.ui.theme.CbxSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(vertical = CbxSpacing.sm)
        ) {
            SectionHeader(title = stringResource(R.string.settings_section_appearance))

            SettingRadioRow(
                title = stringResource(R.string.settings_theme_dark),
                subtitle = null,
                selected = uiState.themeMode == ThemeMode.DARK,
                onClick = { viewModel.setThemeMode(ThemeMode.DARK) }
            )
            SettingRadioRow(
                title = stringResource(R.string.settings_theme_light),
                subtitle = null,
                selected = uiState.themeMode == ThemeMode.LIGHT,
                onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) }
            )
            SettingRadioRow(
                title = stringResource(R.string.settings_theme_system),
                subtitle = stringResource(R.string.settings_theme_system_subtitle),
                selected = uiState.themeMode == ThemeMode.SYSTEM,
                onClick = { viewModel.setThemeMode(ThemeMode.SYSTEM) }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = CbxSpacing.md),
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            )

            SectionHeader(title = stringResource(R.string.settings_section_reader))

            SettingRadioRow(
                title = stringResource(R.string.settings_mode_horizontal),
                subtitle = stringResource(R.string.settings_mode_horizontal_subtitle),
                selected = uiState.readingMode == ReadingMode.HORIZONTAL,
                onClick = { viewModel.setReadingMode(ReadingMode.HORIZONTAL) }
            )
            SettingRadioRow(
                title = stringResource(R.string.settings_mode_webtoon),
                subtitle = stringResource(R.string.settings_mode_webtoon_subtitle),
                selected = uiState.readingMode == ReadingMode.WEBTOON,
                onClick = { viewModel.setReadingMode(ReadingMode.WEBTOON) }
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CbxSpacing.lg, vertical = CbxSpacing.sm)
    )
}

@Composable
private fun SettingRadioRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = CbxSpacing.lg, vertical = CbxSpacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(CbxSpacing.md))
        RadioButton(
            selected = selected,
            onClick = onClick
        )
    }
}
