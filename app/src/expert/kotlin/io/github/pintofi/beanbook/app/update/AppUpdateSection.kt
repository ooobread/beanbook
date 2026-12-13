package io.github.pintofi.beanbook.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.pintofi.beanbook.app.BuildConfig
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.ui.FolioBody
import io.github.pintofi.beanbook.app.ui.FolioGroup
import io.github.pintofi.beanbook.app.ui.FolioHeading
import io.github.pintofi.beanbook.app.ui.FolioRow
import io.github.pintofi.beanbook.app.ui.FolioTone
import io.github.pintofi.beanbook.app.ui.MessageBox
import io.github.pintofi.beanbook.app.ui.NoticeKind
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.core.data.AppRelease
import io.github.pintofi.beanbook.core.data.AppReleaseUpdate

/** Availability flag checked by shared shell screens so the Play flavor renders nothing. */
internal object AppUpdates {
    const val AVAILABLE = true
}

/** One-tap row shown in More → This app (Expert edition only) to check and install updates. */
@Composable
internal fun AppUpdateMoreRow(onOpenUpdates: () -> Unit) {
    val context = LocalContext.current
    val state by AppUpdateController.state.collectAsState()
    val detail = moreRowDetail(state)
    val tone = if (state is AppUpdateState.Available || state is AppUpdateState.ReadyToInstall) {
        FolioTone.ACCENT
    } else {
        FolioTone.PLAIN
    }
    FolioRow(
        title = stringResource(R.string.app_update_more_title),
        detail = detail,
        icon = Icons.Filled.SystemUpdate,
        tone = tone,
        opens = true,
        onClick = {
            AppUpdateController.checkIfIdle(context)
            onOpenUpdates()
        },
        describe = "${stringResource(R.string.app_update_more_title)}. $detail",
    )
}

/** Full in-app update folio rendered inside About (Expert edition only). */
@Composable
internal fun AppUpdateSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by AppUpdateController.state.collectAsState()

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                AppUpdateController.refreshInstallPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        FolioHeading(stringResource(R.string.app_update_heading))
        FolioGroup {
            item {
                FolioBody {
                    UpdateStateContent(state = state, context = context)
                }
            }
        }
    }
}

@Composable
private fun UpdateStateContent(state: AppUpdateState, context: Context) {
    when (state) {
        AppUpdateState.Idle -> IdleContent(context)
        AppUpdateState.Checking -> ProgressContent(stringResource(R.string.app_update_checking))
        is AppUpdateState.UpToDate -> UpToDateContent(state, context)
        is AppUpdateState.Available -> AvailableContent(state.release, context)
        is AppUpdateState.Downloading -> DownloadingContent(state)
        is AppUpdateState.Verifying -> ProgressContent(stringResource(R.string.app_update_verifying))
        is AppUpdateState.ReadyToInstall -> ReadyToInstallContent(state, context)
        is AppUpdateState.Installing -> ProgressContent(stringResource(R.string.app_update_installing))
        is AppUpdateState.Installed -> MessageBox(
            text = stringResource(R.string.app_update_installed, state.release.version),
            kind = NoticeKind.SUCCESS,
        )
        is AppUpdateState.Error -> ErrorContent(state, context)
    }
}

@Composable
private fun IdleContent(context: Context) {
    Text(
        text = stringResource(R.string.app_update_idle_desc, BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = { AppUpdateController.checkForUpdates(context) }) {
        Text(stringResource(R.string.app_update_check))
    }
}

@Composable
private fun ProgressContent(label: String) {
    Text(text = label, style = MaterialTheme.typography.bodyMedium)
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
}

@Composable
private fun UpToDateContent(state: AppUpdateState.UpToDate, context: Context) {
    MessageBox(
        text = stringResource(R.string.app_update_up_to_date, state.currentVersion),
        kind = NoticeKind.SUCCESS,
    )
    OutlinedButton(onClick = { AppUpdateController.checkForUpdates(context) }) {
        Text(stringResource(R.string.app_update_recheck))
    }
}

@Composable
private fun AvailableContent(release: AppRelease, context: Context) {
    Text(
        text = stringResource(R.string.app_update_available_title, release.version),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text = stringResource(
            R.string.app_update_package_meta,
            release.apk.abiLabel,
            AppReleaseUpdate.formatBytes(release.apk.sizeBytes),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (release.notes.isNotBlank()) {
        Text(
            text = release.notes,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 8,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Measure.snug)) {
        Button(onClick = { AppUpdateController.startDownload(context, release) }) {
            Text(stringResource(R.string.app_update_download))
        }
        OutlinedButton(onClick = { openBrowser(context, release.releaseUrl) }) {
            Text(stringResource(R.string.app_update_open_github))
        }
    }
}

@Composable
private fun DownloadingContent(state: AppUpdateState.Downloading) {
    val hasTotal = state.totalBytes > 0L
    val fraction = if (hasTotal) {
        (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }
    val progressLabel = if (hasTotal) {
        val percent = ((fraction ?: 0f) * 100f).toInt()
        stringResource(
            R.string.app_update_downloading_progress,
            state.release.version,
            percent,
            AppReleaseUpdate.formatBytes(state.downloadedBytes),
            AppReleaseUpdate.formatBytes(state.totalBytes),
        )
    } else {
        stringResource(
            R.string.app_update_downloading_unknown,
            state.release.version,
            AppReleaseUpdate.formatBytes(state.downloadedBytes),
        )
    }
    Text(text = progressLabel, style = MaterialTheme.typography.bodyMedium)
    if (fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    OutlinedButton(onClick = { AppUpdateController.cancelDownload() }) {
        Text(stringResource(R.string.cancel))
    }
}

@Composable
private fun ReadyToInstallContent(state: AppUpdateState.ReadyToInstall, context: Context) {
    MessageBox(
        text = stringResource(R.string.app_update_ready_verified, state.release.version),
        kind = NoticeKind.SUCCESS,
    )
    if (state.notice == UpdateNotice.INSTALL_CANCELLED) {
        MessageBox(
            text = stringResource(R.string.app_update_install_cancelled),
            kind = NoticeKind.INFO,
        )
    }
    if (!state.canInstall) {
        MessageBox(
            text = stringResource(R.string.app_update_permission_needed),
            kind = NoticeKind.INFO,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Measure.snug)) {
            Button(onClick = { openInstallSettings(context) }) {
                Text(stringResource(R.string.app_update_grant_permission))
            }
            OutlinedButton(onClick = { AppUpdateController.refreshInstallPermission(context) }) {
                Text(stringResource(R.string.app_update_recheck))
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Measure.snug)) {
            Button(onClick = { AppUpdateController.installReadyApk(context) }) {
                Text(stringResource(R.string.app_update_install_now))
            }
            OutlinedButton(onClick = { openBrowser(context, state.release.releaseUrl) }) {
                Text(stringResource(R.string.app_update_open_github))
            }
        }
        Text(
            text = stringResource(R.string.app_update_system_confirm_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorContent(state: AppUpdateState.Error, context: Context) {
    MessageBox(text = errorMessage(state.error), kind = NoticeKind.ERROR)
    val canRetryDownload = state.release != null &&
        state.error !is UpdateError.PackageMismatch &&
        state.error !is UpdateError.SignatureMismatch &&
        state.error !is UpdateError.NotNewerVersion
    Row(horizontalArrangement = Arrangement.spacedBy(Measure.snug)) {
        Button(
            onClick = {
                val release = state.release
                if (canRetryDownload && release != null) {
                    AppUpdateController.startDownload(context, release)
                } else {
                    AppUpdateController.checkForUpdates(context)
                }
            },
        ) {
            Text(stringResource(R.string.try_again))
        }
        val url = state.release?.releaseUrl ?: AppReleaseUpdate.RELEASES_PAGE_URL
        OutlinedButton(onClick = { openBrowser(context, url) }) {
            Text(stringResource(R.string.app_update_open_github))
        }
    }
}

@Composable
private fun moreRowDetail(state: AppUpdateState): String = when (state) {
    is AppUpdateState.Available -> stringResource(R.string.app_update_more_available, state.release.version)
    is AppUpdateState.Downloading -> stringResource(R.string.app_update_more_downloading, state.release.version)
    is AppUpdateState.ReadyToInstall -> stringResource(R.string.app_update_more_ready, state.release.version)
    is AppUpdateState.UpToDate -> stringResource(R.string.app_update_up_to_date, state.currentVersion)
    else -> stringResource(R.string.app_update_more_desc, BuildConfig.VERSION_NAME)
}

@Composable
private fun errorMessage(error: UpdateError): String = when (error) {
    UpdateError.RateLimited -> stringResource(R.string.app_update_error_rate_limited)
    UpdateError.NoRelease -> stringResource(R.string.app_update_error_no_release)
    UpdateError.Network -> stringResource(R.string.app_update_error_network)
    UpdateError.InvalidResponse -> stringResource(R.string.app_update_error_invalid)
    UpdateError.ChecksumMismatch -> stringResource(R.string.app_update_error_checksum)
    UpdateError.PackageMismatch -> stringResource(R.string.app_update_error_package_mismatch)
    UpdateError.NotNewerVersion -> stringResource(R.string.app_update_error_not_newer)
    UpdateError.SignatureMismatch -> stringResource(R.string.app_update_error_signature)
    UpdateError.BadPackage -> stringResource(R.string.app_update_error_bad_package)
    UpdateError.StorageError -> stringResource(R.string.app_update_error_storage)
    is UpdateError.HttpError -> stringResource(R.string.app_update_error_http, error.detail)
    is UpdateError.InstallFailed -> stringResource(
        R.string.app_update_error_install,
        error.detail.orEmpty(),
    )
}

private fun openInstallSettings(context: Context) {
    runCatching { context.startActivity(ApkInstaller.unknownSourcesSettingsIntent(context)) }
}

private fun openBrowser(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
