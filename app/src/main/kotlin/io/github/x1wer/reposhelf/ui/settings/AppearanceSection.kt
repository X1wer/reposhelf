// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.settings

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.x1wer.reposhelf.AppContainer
import io.github.x1wer.reposhelf.R
import io.github.x1wer.reposhelf.ui.common.AppLanguage
import io.github.x1wer.reposhelf.ui.common.AppLocales
import io.github.x1wer.reposhelf.ui.common.TextSize
import io.github.x1wer.reposhelf.ui.common.TextWeight
import io.github.x1wer.reposhelf.ui.common.ThemeMode

/**
 * Szövegméret és -vastagság (D-153), téma, dinamikus színek és nyelv (C. 22.2., D-132). A szövegméret a rendszer
 * betűméretét szorozza (a szövegek `sp` egységűek), így a kettő együtt érvényes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearanceSection(container: AppContainer) {
    val context = LocalContext.current
    val theme by container.appearance.theme.collectAsStateWithLifecycle()
    val dynamicColor by container.appearance.dynamicColor.collectAsStateWithLifecycle()
    val textSize by container.appearance.textSize.collectAsStateWithLifecycle()
    val textWeight by container.appearance.textWeight.collectAsStateWithLifecycle()
    val developerView by container.appearance.developerView.collectAsStateWithLifecycle()
    val language = remember { AppLocales.current(context) }

    Text(stringResource(R.string.appearance_text_size), style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextSize.entries.forEach { size ->
            FilterChip(
                selected = textSize == size,
                onClick = { container.appearance.setTextSize(size) },
                label = { Text(stringResource(R.string.text_size_percent, (size.factor * 100).toInt())) },
            )
        }
    }
    Text(stringResource(R.string.appearance_text_weight), style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextWeight.entries.forEach { weight ->
            FilterChip(
                selected = textWeight == weight,
                onClick = { container.appearance.setTextWeight(weight) },
                label = {
                    Text(
                        stringResource(
                            when (weight) {
                                TextWeight.NORMAL -> R.string.text_weight_normal
                                TextWeight.SEMIBOLD -> R.string.text_weight_semibold
                                TextWeight.BOLD -> R.string.text_weight_bold
                            },
                        ),
                    )
                },
            )
        }
    }
    // Minta: a választás azonnal látszik, a szöveg a választott méretben és vastagságban jelenik meg.
    Card(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.appearance_text_sample), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(12.dp))
    }
    Text(stringResource(R.string.appearance_text_size_note), style = MaterialTheme.typography.bodySmall)

    Text(stringResource(R.string.appearance_theme), style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeMode.entries.forEach { mode ->
            FilterChip(
                selected = theme == mode,
                onClick = { container.appearance.setTheme(mode) },
                label = {
                    Text(
                        stringResource(
                            when (mode) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            },
                        ),
                    )
                },
            )
        }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        SwitchRow(stringResource(R.string.appearance_dynamic_color), dynamicColor) { container.appearance.setDynamicColor(it) }
    }

    Text(stringResource(R.string.appearance_language), style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppLanguage.entries.forEach { choice ->
            FilterChip(
                selected = language == choice,
                onClick = { if (choice != language) (context as? Activity)?.let { AppLocales.apply(it, choice) } },
                label = {
                    Text(
                        stringResource(
                            when (choice) {
                                AppLanguage.SYSTEM -> R.string.language_system
                                AppLanguage.ENGLISH -> R.string.language_english
                                AppLanguage.HUNGARIAN -> R.string.language_hungarian
                            },
                        ),
                    )
                },
            )
        }
    }
    SwitchRow(stringResource(R.string.appearance_developer_view), developerView) { container.appearance.setDeveloperView(it) }
}
