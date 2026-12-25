package io.github.pintofi.beanbook.app.ui

import io.github.pintofi.beanbook.app.R

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.MotionPhotosOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.ui.theme.AccentPalette
import io.github.pintofi.beanbook.app.ui.theme.BeancountTheme
import io.github.pintofi.beanbook.app.ui.theme.ChangeMarks
import io.github.pintofi.beanbook.app.ui.theme.DarkColours
import io.github.pintofi.beanbook.app.ui.theme.LightColours
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.MotionRole
import io.github.pintofi.beanbook.app.ui.theme.ProjectColour
import io.github.pintofi.beanbook.app.ui.theme.ThemeChoice
import io.github.pintofi.beanbook.app.ui.theme.motionSpec
import io.github.pintofi.beanbook.app.ui.theme.readableMeasureCentred

/**
 * How the app looks.
 *
 * Small on purpose. Every option here is one someone might genuinely need — dark mode for
 * reading at night, dynamic colour off when a wallpaper produces a palette that fights a
 * table of numbers — and none of it touches a ledger.
 *
 * The four themes are chosen from swatches -- a small page of each, paper, ink and rule -- so a
 * person sees what they are choosing rather than reading four words.
 */
@Composable
fun AppearanceScreen(
    choice: ThemeChoice,
    dynamicColour: Boolean,
    dynamicColourSupported: Boolean,
    onChoice: (ThemeChoice) -> Unit,
    onDynamicColour: (Boolean) -> Unit,
    hideWidgetAmounts: Boolean,
    onHideWidgetAmounts: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.verticalScroll(rememberScrollState())) {
    FolioPage(modifier = Modifier.readableMeasureCentred()) {
        // A preview, because a colour choice you cannot see the effect of is a colour choice
        // people make once and never revisit.
        FolioHeading(stringResource(R.string.appearance_preview_heading))
        FolioGroup {
            item {
                FolioBody {
                    // Both sides of one entry in ink: the minus sign says which way the money
                    // went. Colour is kept for a difference -- this month
                    // against the last -- which is the one place the app paints a figure.
                    AmountRow("Expenses:Food:Groceries", "262.00", Color.Unspecified)
                    AmountRow("Assets:Bank:Checking", "-262.00", Color.Unspecified)
                    LedgerHairline()
                    AmountRow(
                        stringResource(R.string.appearance_preview_more),
                        "+40.00",
                        BeancountTheme.ledger.positive,
                    )
                    AmountRow(
                        stringResource(R.string.appearance_preview_less),
                        "-15.00",
                        BeancountTheme.ledger.negative,
                    )
                }
            }
        }
        FolioNote(
            stringResource(R.string.appearance_figures_note),
        )

        FolioHeading(stringResource(R.string.appearance_theme_heading))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Measure.snug),
        ) {
            ThemeChoice.entries.forEach { option ->
                ThemeSwatch(
                    option = option,
                    selected = choice == option,
                    onClick = { onChoice(option) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // One place for colour, for the open project: dynamic colour, or a palette when it is off.
        val projectName = LocalAppearanceControls.current?.projectTitle
        FolioHeading(
            if (projectName != null) {
                stringResource(R.string.appearance_colour_for, projectName)
            } else {
                stringResource(R.string.appearance_colour_heading)
            },
        )
        FolioGroup {
            item {
                if (dynamicColourSupported) {
                    FolioSwitchRow(
                        title = stringResource(R.string.dynamic_colour),
                        detail = stringResource(R.string.appearance_dynamic_detail),
                        checked = dynamicColour,
                        onCheckedChange = onDynamicColour,
                        icon = Icons.Outlined.Palette,
                        describe = stringResource(R.string.appearance_dynamic_cd),
                    )
                } else {
                    FolioRow(
                        title = stringResource(R.string.dynamic_colour),
                        detail = stringResource(R.string.appearance_dynamic_unsupported),
                        icon = Icons.Outlined.Palette,
                    )
                }
            }
            if (!dynamicColour || !dynamicColourSupported) {
                item { PaletteChoices() }
            }
        }
        FolioNote(
            stringResource(R.string.appearance_ledger_colour),
        )

        ReadingSection()

        FolioHeading(stringResource(R.string.appearance_widgets_heading))
        FolioGroup {
            item {
                FolioSwitchRow(
                    title = stringResource(R.string.hide_amounts_in_widgets),
                    detail = stringResource(R.string.widgets_hide_detail),
                    checked = hideWidgetAmounts,
                    onCheckedChange = onHideWidgetAmounts,
                    icon = Icons.Outlined.VisibilityOff,
                    describe = stringResource(R.string.hide_amounts_in_widgets),
                )
            }
        }

    }
    }
}

/** What the accent pickers read and change, handed down once rather than through every screen. */
class AppearanceControls(
    val settings: io.github.pintofi.beanbook.app.ui.theme.ThemeSettings,
    val projectId: String?,
    val projectTitle: String?,
    val onChanged: () -> Unit,
)

val LocalAppearanceControls = androidx.compose.runtime.staticCompositionLocalOf<AppearanceControls?> { null }

/**
 * The palette choices for the open project, shown under the dynamic colour switch only while dynamic colour is off:
 * with it on the wallpaper sets the accent and a palette would have no effect.
 */
@Composable
private fun PaletteChoices() {
    val controls = LocalAppearanceControls.current ?: return
    val projectId = controls.projectId ?: return
    val colours by controls.settings.projectColours.collectAsStateWithLifecycle()
    val selected = (colours[projectId] ?: controls.settings.colourOf(projectId)) as? ProjectColour.Palette
    FolioBody {
        Text(
            stringResource(
                R.string.appearance_accent_for,
                controls.projectTitle ?: stringResource(R.string.appearance_this_ledger),
            ),
            style = MaterialTheme.typography.titleSmall,
        )
        AccentChoices(selected = selected?.palette) {
            controls.settings.setProjectColour(projectId, ProjectColour.Palette(it))
            controls.onChanged()
        }
    }
}

/** Contrast, figure size, row density, motion, and how a change from the last period is marked. */
@Composable
private fun ReadingSection() {
    val controls = LocalAppearanceControls.current ?: return
    val comfort by controls.settings.comfort.collectAsStateWithLifecycle()
    fun change(next: io.github.pintofi.beanbook.app.ui.theme.Comfort) {
        controls.settings.setComfort(next)
        controls.onChanged()
    }
    FolioHeading(stringResource(R.string.appearance_reading_heading))
    FolioGroup {
        item {
            FolioSwitchRow(
                title = stringResource(R.string.higher_contrast),
                detail = stringResource(R.string.appearance_contrast_detail),
                checked = comfort.highContrast,
                onCheckedChange = { change(comfort.copy(highContrast = it)) },
                icon = Icons.Outlined.Contrast,
                describe = stringResource(R.string.higher_contrast),
            )
        }
        item {
            FolioSwitchRow(
                title = stringResource(R.string.larger_figures),
                detail = stringResource(R.string.appearance_large_figures_detail),
                checked = comfort.largeFigures,
                onCheckedChange = { change(comfort.copy(largeFigures = it)) },
                icon = Icons.Outlined.FormatSize,
                describe = stringResource(R.string.larger_figures),
            )
        }
        item {
            FolioSwitchRow(
                title = stringResource(R.string.compact_rows),
                detail = stringResource(R.string.compact_rows_detail),
                checked = comfort.compactRows,
                onCheckedChange = { change(comfort.copy(compactRows = it)) },
                icon = Icons.AutoMirrored.Outlined.ViewList,
                describe = stringResource(R.string.compact_rows),
            )
        }
        item {
            FolioSwitchRow(
                title = stringResource(R.string.reduce_motion),
                detail = stringResource(R.string.appearance_reduce_motion_detail),
                checked = comfort.reduceMotion,
                onCheckedChange = { change(comfort.copy(reduceMotion = it)) },
                icon = Icons.Outlined.MotionPhotosOff,
                describe = stringResource(R.string.reduce_motion),
            )
        }
        item {
            FolioBody {
                Text(stringResource(R.string.marking_changes), style = MaterialTheme.typography.titleSmall)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Measure.snug),
                    modifier = Modifier.selectableGroup(),
                ) {
                    ChangeMarks.entries.forEach { marks ->
                        val markLabel = stringResource(marks.labelRes())
                        val markCd = stringResource(R.string.appearance_change_marks_cd, markLabel)
                        FilterChip(
                            selected = comfort.changeMarks == marks,
                            onClick = { change(comfort.copy(changeMarks = marks)) },
                            label = { Text(markLabel) },
                            modifier = Modifier.semantics { contentDescription = markCd },
                        )
                    }
                }
                Text(
                    stringResource(comfort.changeMarks.detailRes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A row of accent swatches. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccentChoices(selected: AccentPalette?, onSelect: (AccentPalette) -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Measure.snug),
        verticalArrangement = Arrangement.spacedBy(Measure.snug),
        modifier = Modifier.selectableGroup(),
    ) {
        AccentPalette.entries.forEach { palette ->
            val picked = selected == palette
            val paletteLabel = stringResource(palette.labelRes())
            val paletteCd = stringResource(R.string.appearance_accent_cd, paletteLabel)
            Column(
                modifier = Modifier
                    .selectable(selected = picked, onClick = { onSelect(palette) }, role = Role.RadioButton)
                    .semantics { contentDescription = paletteCd }
                    .heightIn(min = 48.dp)
                    .widthIn(min = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    shape = if (picked) MaterialShapes.Cookie9Sided.toShape() else CircleShape,
                    color = palette.swatch(dark),
                    border = BorderStroke(
                        if (picked) 3.dp else 1.dp,
                        if (picked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.size(48.dp),
                ) {
                    if (picked) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = if (dark) Color.Black else Color.White,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                Text(paletteLabel, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/**
 * One theme as a small page: its paper, a rule down the margin, two lines of ink and a figure.
 * Drawn from the app's own fixed palettes, so the swatch is the theme even while another is on.
 */
@Composable
private fun ThemeSwatch(
    option: ThemeChoice,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val light = LightColours
    val dark = DarkColours
    val themeCd = stringResource(R.string.appearance_theme_cd, stringResource(option.fullLabelRes()))
    // The chosen tile changes shape as well as border: rounder, with its mark below.
    val corner by animateDpAsState(
        if (selected) 24.dp else 8.dp,
        motionSpec { MotionRole.press() },
        label = "theme tile",
    )
    Column(
        modifier = modifier
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics { contentDescription = themeCd }
            .heightIn(min = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Measure.tight),
    ) {
        Surface(
            shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)),
            border = BorderStroke(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(SWATCH_ASPECT),
        ) {
            Canvas(Modifier.fillMaxWidth()) {
                when (option) {
                    ThemeChoice.LIGHT -> page(light.background, light.onSurface, light.primary)
                    ThemeChoice.DARK -> page(dark.background, dark.onSurface, dark.primary)
                    ThemeChoice.BLACK -> page(Color.Black, dark.onSurface, dark.primary)
                    ThemeChoice.SYSTEM -> {
                        page(light.background, light.onSurface, light.primary)
                        val half = Path().apply {
                            moveTo(size.width, 0f)
                            lineTo(size.width, size.height)
                            lineTo(0f, size.height)
                            close()
                        }
                        clipPath(half) { page(dark.background, dark.onSurface, dark.primary) }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 4.dp).size(16.dp),
                )
            }
            Text(
                stringResource(option.shortLabelRes()),
                style = if (selected) {
                    MaterialTheme.typography.labelLargeEmphasized
                } else {
                    MaterialTheme.typography.labelLarge
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}

@StringRes
private fun ThemeChoice.shortLabelRes(): Int = when (this) {
    ThemeChoice.SYSTEM -> R.string.appearance_theme_system
    ThemeChoice.LIGHT -> R.string.appearance_theme_light
    ThemeChoice.DARK -> R.string.appearance_theme_dark
    ThemeChoice.BLACK -> R.string.appearance_theme_black
}

@StringRes
private fun ThemeChoice.fullLabelRes(): Int = when (this) {
    ThemeChoice.SYSTEM -> R.string.appearance_theme_follow_system
    ThemeChoice.LIGHT -> R.string.appearance_theme_light
    ThemeChoice.DARK -> R.string.appearance_theme_dark
    ThemeChoice.BLACK -> R.string.appearance_theme_black
}

@StringRes
private fun AccentPalette.labelRes(): Int = when (this) {
    AccentPalette.TEAL -> R.string.accent_teal
    AccentPalette.INDIGO -> R.string.accent_indigo
    AccentPalette.PLUM -> R.string.accent_plum
    AccentPalette.OCHRE -> R.string.accent_ochre
    AccentPalette.SLATE -> R.string.accent_slate
}

@StringRes
private fun ChangeMarks.labelRes(): Int = when (this) {
    ChangeMarks.OFF -> R.string.change_marks_off
    ChangeMarks.SUBTLE -> R.string.change_marks_subtle
    ChangeMarks.CLEAR -> R.string.change_marks_clear
}

@StringRes
private fun ChangeMarks.detailRes(): Int = when (this) {
    ChangeMarks.OFF -> R.string.change_marks_off_detail
    ChangeMarks.SUBTLE -> R.string.change_marks_subtle_detail
    ChangeMarks.CLEAR -> R.string.change_marks_clear_detail
}

/** A page in miniature: paper, the margin rule, two lines of words and a figure at the end. */
private fun DrawScope.page(paper: Color, ink: Color, rule: Color) {
    drawRect(paper)
    val margin = size.width * 0.18f
    drawRect(rule, Offset(margin, size.height * 0.14f), Size(size.width * 0.03f, size.height * 0.72f))
    val left = margin + size.width * 0.1f
    val bar = size.height * 0.07f
    listOf(0.24f to 0.5f, 0.46f to 0.32f, 0.68f to 0.42f).forEachIndexed { index, (top, width) ->
        drawRect(
            ink.copy(alpha = if (index == 0) 0.9f else 0.45f),
            Offset(left, size.height * top),
            Size(size.width * width, bar),
        )
    }
    drawRect(ink, Offset(size.width * 0.66f, size.height * 0.68f), Size(size.width * 0.22f, bar))
}

/** The swatch's shape: a little taller than wide, like a page. */
private const val SWATCH_ASPECT = 0.82f

@Composable
private fun AmountRow(account: String, amount: String, colour: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            breakableAccount(account),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        // The same composable the journal draws with, so this preview cannot drift from what
        // it claims to preview.
        MoneyText(amount, color = colour)
    }
}
