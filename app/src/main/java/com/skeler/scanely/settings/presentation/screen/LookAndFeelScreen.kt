@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.settings.presentation.screen

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.skeler.scanely.R
import com.skeler.scanely.core.common.LocalDarkMode
import com.skeler.scanely.core.common.LocalSettings
import com.skeler.scanely.navigation.EaseOutExpo
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.settings.data.SettingsKeys
import com.skeler.scanely.settings.domain.model.HomeBackdropStyle
import com.skeler.scanely.settings.presentation.viewmodel.SettingsViewModel
import com.skeler.scanely.ui.components.ConnectedGroup
import com.skeler.scanely.ui.components.FloatingBackButton
import com.skeler.scanely.ui.components.GroupPosition
import com.skeler.scanely.ui.components.HomeBackdrop
import com.skeler.scanely.ui.components.PaletteChip
import com.skeler.scanely.ui.components.SettingSwitchTile
import com.skeler.scanely.ui.components.SettingsSectionHeader
import com.skeler.scanely.ui.components.illustrations.PaletteShowcase
import com.skeler.scanely.ui.components.pressScale
import com.skeler.scanely.ui.theme.SeedColor
import com.skeler.scanely.ui.theme.SeedPalettes

@Composable
fun LookAndFeelScreen(
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val navigator = LocalNavigator.current

    val settings = LocalSettings.current
    val useDynamicColors = settings.useDynamicColors
    val seedColorIndex = settings.seedColorIndex
    val isOledMode = settings.isOledModeEnabled
    val isDark = LocalDarkMode.current

    val selectedName = when {
        useDynamicColors -> stringResource(R.string.set_palette_wallpaper)
        else -> SeedPalettes.ALL.getOrElse(seedColorIndex) { SeedPalettes.DEFAULT }.localizedName()
    }

    // The selected chip shows on open, with the chip before it, wherever the palette is in the row.
    val selectedChip = if (useDynamicColors) 0 else seedColorIndex + 1
    val paletteRowState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedChip - 1).coerceAtLeast(0))

    // Same frame as PDF tools and Results: the title scrolls away with the content while the back
    // button stays pinned over it.
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 48.dp
            )
        ) {
            item(key = TITLE_KEY) {
                Text(
                    text = stringResource(R.string.set_look_and_feel_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = TITLE_PADDING_H, vertical = TITLE_PADDING_V)
                        .semantics { heading() }
                )
            }

            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    PaletteShowcase(
                        modifier = Modifier.padding(top = 8.dp, start = 24.dp, end = 24.dp)
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    AnimatedContent(
                        targetState = selectedName,
                        transitionSpec = {
                            // Eased out: the new name lands fast instead of easing in and out.
                            val enter = tween<Float>(250, easing = EaseOutExpo)
                            val enterSlide = tween<IntOffset>(250, easing = EaseOutExpo)
                            val exit = tween<Float>(160, easing = EaseOutExpo)
                            val exitSlide = tween<IntOffset>(160, easing = EaseOutExpo)
                            (fadeIn(enter) + slideInVertically(enterSlide) { it / 4 }) togetherWith
                                (fadeOut(exit) + slideOutVertically(exitSlide) { -it / 4 })
                        },
                        label = "PaletteName"
                    ) { name ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = stringResource(R.string.set_palette_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 40.dp)
                    )

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }

            item {
                SettingsSectionHeader(
                    text = stringResource(R.string.set_section_color_palette),
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(
                    state = paletteRowState,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp)
                ) {
                    item(key = "dynamic") {
                        PaletteChip(
                            label = stringResource(R.string.set_palette_dynamic),
                            isSelected = useDynamicColors,
                            onClick = {
                                settingsViewModel.setBoolean(SettingsKeys.USE_DYNAMIC_COLORS, true)
                            }
                        )
                    }
                    itemsIndexed(
                        items = SeedPalettes.ALL,
                        key = { _, seedColor -> seedColor.name }
                    ) { index, seedColor ->
                        PaletteChip(
                            label = seedColor.localizedName(),
                            dotColor = Color(seedColor.primary),
                            dotBrush = if (seedColor.monochrome) BlackWhiteDot else null,
                            isSelected = !useDynamicColors && seedColorIndex == index,
                            onClick = {
                                settingsViewModel.setInt(SettingsKeys.SEED_COLOR_INDEX, index)
                                settingsViewModel.setBoolean(SettingsKeys.USE_DYNAMIC_COLORS, false)
                            }
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(36.dp)) }

            item {
                SettingsSectionHeader(
                    text = stringResource(R.string.set_section_home_background),
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HomeBackdropStyle.entries.forEach { style ->
                        BackdropTile(
                            style = style,
                            isSelected = settings.homeBackdrop == style,
                            onClick = { settingsViewModel.setString(SettingsKeys.HOME_BACKDROP, style.key) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(36.dp)) }

            item {
                SettingsSectionHeader(
                    text = stringResource(R.string.set_section_personalize),
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                ConnectedGroup(modifier = Modifier.padding(horizontal = 16.dp)) {
                    SettingSwitchTile(
                        title = stringResource(R.string.set_dark_theme),
                        subtitle = if (isDark) stringResource(R.string.set_on) else stringResource(R.string.set_off),
                        icon = Icons.Rounded.DarkMode,
                        checked = isDark,
                        position = GroupPosition.Top,
                        onCheckedChange = { checked ->
                            val newMode = if (checked) {
                                AppCompatDelegate.MODE_NIGHT_YES
                            } else {
                                AppCompatDelegate.MODE_NIGHT_NO
                            }
                            settingsViewModel.setInt(SettingsKeys.THEME_MODE, newMode)
                        }
                    )

                    SettingSwitchTile(
                        title = stringResource(R.string.set_pure_black_title),
                        subtitle = stringResource(R.string.set_pure_black_subtitle),
                        icon = Icons.Rounded.Contrast,
                        checked = isOledMode,
                        position = GroupPosition.Bottom,
                        onCheckedChange = { checked ->
                            settingsViewModel.setBoolean(SettingsKeys.IS_OLED_MODE_ENABLED, checked)
                        }
                    )
                }
            }
        }

        FloatingBackButton(navigator::back, start = 12.dp)
    }
}

private const val TITLE_KEY = "title"
private val TITLE_PADDING_V = 14.dp

// Keeps a long translated title clear of the back button on both sides, so it stays centred.
private val TITLE_PADDING_H = 72.dp

/** A live, scaled-down home background with its name; the whole tile and label pick it. */
@Composable
private fun BackdropTile(
    style: HomeBackdropStyle,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val borderWidth by animateDpAsState(
        targetValue = if (isSelected) 2.dp else 1.dp,
        animationSpec = tween(220),
        label = "backdropTileBorder"
    )
    val borderColor = if (isSelected) scheme.primary else scheme.onSurface.copy(alpha = 0.12f)
    val shape = RoundedCornerShape(20.dp)
    val interactionSource = remember { MutableInteractionSource() }
    // The label picks too, but the press shows on the tile alone: its ripple inside the rounded tile and
    // the same press shrink as the home cards, never a rectangle across tile and label.
    Column(
        modifier = modifier.selectable(
            selected = isSelected,
            interactionSource = interactionSource,
            indication = null,
            role = Role.RadioButton,
            onClick = onClick
        ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(BACKDROP_TILE_ASPECT)
                .pressScale(interactionSource)
                .clip(shape)
                .indication(interactionSource, ripple())
                .background(scheme.background)
                .border(borderWidth, borderColor, shape)
        ) {
            HomeBackdrop(style = style, preview = true)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = style.localizedName(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** About a phone screen's shape, so the previews show the backdrop as the home screen lays it out. */
private const val BACKDROP_TILE_ASPECT = 0.5f

@Composable
private fun HomeBackdropStyle.localizedName(): String = when (this) {
    HomeBackdropStyle.Off -> stringResource(R.string.set_backdrop_off)
    HomeBackdropStyle.Shapes -> stringResource(R.string.set_backdrop_shapes)
    HomeBackdropStyle.Aurora -> stringResource(R.string.set_backdrop_aurora)
    HomeBackdropStyle.Waves -> stringResource(R.string.set_backdrop_waves)
}

@Composable
private fun SeedColor.localizedName(): String = when (this) {
    SeedPalettes.CeruleanWave -> stringResource(R.string.set_palette_cerulean_wave)
    SeedPalettes.LavenderVolt -> stringResource(R.string.set_palette_lavender_volt)
    SeedPalettes.AmethystHaze -> stringResource(R.string.set_palette_amethyst_haze)
    SeedPalettes.EmeraldGrove -> stringResource(R.string.set_palette_emerald_grove)
    SeedPalettes.SunsetCoral -> stringResource(R.string.set_palette_sunset_coral)
    SeedPalettes.RoseBlush -> stringResource(R.string.set_palette_rose_blush)
    SeedPalettes.Monochrome -> stringResource(R.string.set_palette_monochrome)
    else -> name
}

private val BlackWhiteDot = Brush.linearGradient(
    0f to Color.Black,
    0.5f to Color.Black,
    0.5f to Color.White,
    1f to Color.White
)
