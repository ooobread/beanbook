package io.github.pintofi.beanbook.app.update

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Play edition receives updates through Google Play, so in-app update UI is disabled here. */
internal object AppUpdates {
    const val AVAILABLE = false
}

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun AppUpdateMoreRow(onOpenUpdates: () -> Unit) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun AppUpdateSection(modifier: Modifier = Modifier) = Unit
