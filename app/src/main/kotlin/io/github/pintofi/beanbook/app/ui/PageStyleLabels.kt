package io.github.pintofi.beanbook.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.core.domain.PageStyle

@StringRes
internal fun PageStyle.labelRes(): Int = when (this) {
    PageStyle.COLOUR -> R.string.scan_style_colour
    PageStyle.DOCUMENT -> R.string.scan_style_document
    PageStyle.GREYSCALE -> R.string.scan_style_greyscale
    PageStyle.BLACK_AND_WHITE -> R.string.scan_style_bw
}

/** What a page style is called on screen. The review's style control lists every entry of [PageStyle]. */
@Composable
internal fun PageStyle.label(): String = stringResource(labelRes())
