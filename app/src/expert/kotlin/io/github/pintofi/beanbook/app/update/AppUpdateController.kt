package io.github.pintofi.beanbook.app.update

import android.content.Context
import android.os.Build
import io.github.pintofi.beanbook.app.BuildConfig
import io.github.pintofi.beanbook.core.data.AppRelease
import io.github.pintofi.beanbook.core.data.AppReleaseUpdate
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Non-error informational notice shown on [AppUpdateState.ReadyToInstall]. */
internal enum class UpdateNotice {
    INSTALL_CANCELLED,
}

/** Typed failure shown on [AppUpdateState.Error] so every message is localized in resources. */
internal sealed interface UpdateError {
    data object RateLimited : UpdateError
    data object NoRelease : UpdateError
    data object Network : UpdateError
    data object InvalidResponse : UpdateError
    data object ChecksumMismatch : UpdateError
    data object PackageMismatch : UpdateError
    data object NotNewerVersion : UpdateError
    data object SignatureMismatch : UpdateError
    data object BadPackage : UpdateError
    data object StorageError : UpdateError
    data class HttpError(val detail: String) : UpdateError
    data class InstallFailed(val detail: String?) : UpdateError
}

/** UI state for the Expert edition's in-app updater. */
internal sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val currentVersion: String, val latestTag: String) : AppUpdateState
    data class Available(val release: AppRelease) : AppUpdateState
    data class Downloading(
        val release: AppRelease,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AppUpdateState
    data class Verifying(val release: AppRelease) : AppUpdateState
    data class ReadyToInstall(
        val release: AppRelease,
        val apkFile: File,
        val canInstall: Boolean,
        val notice: UpdateNotice? = null,
    ) : AppUpdateState
    data class Installing(val release: AppRelease, val apkFile: File) : AppUpdateState
    data class Installed(val release: AppRelease) : AppUpdateState
    data class Error(val error: UpdateError, val release: AppRelease? = null) : AppUpdateState
}

/**
 * Process-scoped state holder for in-app updates so an ongoing download or verified APK survives
 * navigating between More/About and visiting Android's "Install unknown apps" settings screen.
 */
internal object AppUpdateController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = AppUpdateClient()
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var lastVerifiedRelease: AppRelease? = null
    private var lastVerifiedApk: File? = null

    fun checkIfIdle(context: Context) {
        if (_state.value is AppUpdateState.Idle) {
            checkForUpdates(context)
        }
    }

    fun checkForUpdates(context: Context) {
        val appContext = context.applicationContext
        activeJob?.cancel()
        _state.value = AppUpdateState.Checking

        activeJob = scope.launch {
            val currentVersion = BuildConfig.VERSION_NAME
            val supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty()
            val result = client.fetchLatestRelease(supportedAbis, currentVersion)
            result.fold(
                onSuccess = { release ->
                    if (!AppReleaseUpdate.isNewer(currentVersion, release.version)) {
                        ApkInstaller.cleanCache(appContext)
                        clearCachedReady()
                        _state.value = AppUpdateState.UpToDate(currentVersion, release.tagName)
                        return@fold
                    }
                    val reused = tryReuseVerifiedApk(appContext, release)
                    if (reused != null) {
                        _state.value = AppUpdateState.ReadyToInstall(
                            release = release,
                            apkFile = reused,
                            canInstall = ApkInstaller.canInstallPackages(appContext),
                        )
                    } else {
                        _state.value = AppUpdateState.Available(release)
                    }
                },
                onFailure = { cause ->
                    _state.value = AppUpdateState.Error(mapNetworkError(cause))
                },
            )
        }
    }

    fun startDownload(context: Context, release: AppRelease) {
        val appContext = context.applicationContext
        activeJob?.cancel()
        _state.value = AppUpdateState.Downloading(release, 0L, release.apk.sizeBytes)

        activeJob = scope.launch {
            val cacheDir = ApkInstaller.cacheDir(appContext)
            val partFile = File(cacheDir, "${release.apk.name}.part")
            val finalFile = File(cacheDir, release.apk.name)
            try {
                withContext(Dispatchers.IO) {
                    ApkInstaller.cleanCache(appContext)
                    partFile.delete()
                    finalFile.delete()
                }
                val expectedSha = fetchExpectedSha256(release).getOrElse { cause ->
                    _state.value = AppUpdateState.Error(mapChecksumError(cause), release)
                    return@launch
                }
                val actualSha = client.downloadApk(
                    url = release.apk.downloadUrl,
                    destination = partFile,
                    expectedSize = release.apk.sizeBytes,
                    appVersion = BuildConfig.VERSION_NAME,
                ) { downloaded, total ->
                    _state.value = AppUpdateState.Downloading(release, downloaded, total)
                }.getOrElse { cause ->
                    _state.value = AppUpdateState.Error(mapNetworkError(cause), release)
                    return@launch
                }

                _state.value = AppUpdateState.Verifying(release)
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    withContext(Dispatchers.IO) { partFile.delete() }
                    _state.value = AppUpdateState.Error(UpdateError.ChecksumMismatch, release)
                    return@launch
                }

                val moved = withContext(Dispatchers.IO) {
                    if (finalFile.exists()) finalFile.delete()
                    partFile.renameTo(finalFile)
                }
                if (!moved) {
                    withContext(Dispatchers.IO) { partFile.delete() }
                    _state.value = AppUpdateState.Error(UpdateError.StorageError, release)
                    return@launch
                }

                when (val verify = withContext(Dispatchers.IO) { ApkInstaller.verifyApk(appContext, finalFile) }) {
                    is ApkVerifyResult.Valid -> {
                        lastVerifiedRelease = release
                        lastVerifiedApk = finalFile
                        _state.value = AppUpdateState.ReadyToInstall(
                            release = release,
                            apkFile = finalFile,
                            canInstall = ApkInstaller.canInstallPackages(appContext),
                        )
                    }
                    is ApkVerifyResult.Invalid -> {
                        withContext(Dispatchers.IO) { finalFile.delete() }
                        _state.value = AppUpdateState.Error(mapVerifyError(verify.failure), release)
                    }
                }
            } catch (cancelled: CancellationException) {
                partFile.delete()
                throw cancelled
            }
        }
    }

    fun cancelDownload() {
        val current = _state.value
        activeJob?.cancel()
        activeJob = null
        if (current is AppUpdateState.Downloading) {
            _state.value = AppUpdateState.Available(current.release)
        } else if (current is AppUpdateState.Checking) {
            _state.value = AppUpdateState.Idle
        }
    }

    fun refreshInstallPermission(context: Context) {
        val current = _state.value as? AppUpdateState.ReadyToInstall ?: return
        if (!current.apkFile.isFile) {
            clearCachedReady()
            _state.value = AppUpdateState.Available(current.release)
            return
        }
        val canInstall = ApkInstaller.canInstallPackages(context.applicationContext)
        if (canInstall != current.canInstall) {
            _state.value = current.copy(canInstall = canInstall)
        }
    }

    fun installReadyApk(context: Context) {
        val current = _state.value as? AppUpdateState.ReadyToInstall ?: return
        val appContext = context.applicationContext
        if (!current.apkFile.isFile) {
            clearCachedReady()
            _state.value = AppUpdateState.Available(current.release)
            return
        }
        if (!ApkInstaller.canInstallPackages(appContext)) {
            _state.value = current.copy(canInstall = false)
            return
        }
        activeJob?.cancel()
        _state.value = AppUpdateState.Installing(current.release, current.apkFile)
        lastVerifiedRelease = current.release
        lastVerifiedApk = current.apkFile

        activeJob = scope.launch {
            val verify = withContext(Dispatchers.IO) { ApkInstaller.verifyApk(appContext, current.apkFile) }
            if (verify is ApkVerifyResult.Invalid) {
                withContext(Dispatchers.IO) { current.apkFile.delete() }
                clearCachedReady()
                _state.value = AppUpdateState.Error(mapVerifyError(verify.failure), current.release)
                return@launch
            }
            val commit = withContext(Dispatchers.IO) {
                ApkInstaller.commitInstallSession(appContext, current.apkFile)
            }
            commit.onFailure { cause ->
                _state.value = AppUpdateState.Error(UpdateError.InstallFailed(cause.message), current.release)
            }
        }
    }

    fun onInstallPromptOpened() {
        val release = lastVerifiedRelease ?: return
        val apk = lastVerifiedApk ?: return
        if (_state.value !is AppUpdateState.Installing) {
            _state.value = AppUpdateState.Installing(release, apk)
        }
    }

    fun onInstallSuccess(context: Context) {
        val release = lastVerifiedRelease
        ApkInstaller.cleanCache(context.applicationContext)
        clearCachedReady()
        if (release != null) {
            _state.value = AppUpdateState.Installed(release)
        } else {
            _state.value = AppUpdateState.Idle
        }
    }

    fun onInstallCancelled() {
        val release = lastVerifiedRelease
        val apk = lastVerifiedApk
        if (release != null && apk != null && apk.isFile) {
            _state.value = AppUpdateState.ReadyToInstall(
                release = release,
                apkFile = apk,
                canInstall = true,
                notice = UpdateNotice.INSTALL_CANCELLED,
            )
        } else if (release != null) {
            _state.value = AppUpdateState.Available(release)
        } else {
            _state.value = AppUpdateState.Idle
        }
    }

    fun onInstallFailed(status: Int, detail: String?) {
        val release = lastVerifiedRelease
        val summary = detail?.takeIf { it.isNotBlank() } ?: "status $status"
        _state.value = AppUpdateState.Error(UpdateError.InstallFailed(summary), release)
    }

    private suspend fun fetchExpectedSha256(release: AppRelease): Result<String> {
        val checksumsText = release.checksumsUrl?.let { url ->
            client.fetchChecksums(url, BuildConfig.VERSION_NAME).getOrElse { cause ->
                return Result.failure(cause)
            }
        }
        return AppReleaseUpdate.resolveExpectedSha256(release.apk, checksumsText)
    }

    private suspend fun tryReuseVerifiedApk(context: Context, release: AppRelease): File? {
        val cached = File(ApkInstaller.cacheDir(context), release.apk.name)
        if (!cached.isFile) return null
        val expectedSha = release.apk.apiSha256 ?: return null
        val verified = withContext(Dispatchers.IO) {
            val actualSha = ApkInstaller.sha256(cached)
            actualSha != null &&
                actualSha.equals(expectedSha, ignoreCase = true) &&
                ApkInstaller.verifyApk(context, cached) is ApkVerifyResult.Valid
        }
        return if (verified) {
            lastVerifiedRelease = release
            lastVerifiedApk = cached
            cached
        } else {
            withContext(Dispatchers.IO) { cached.delete() }
            null
        }
    }

    private fun clearCachedReady() {
        lastVerifiedRelease = null
        lastVerifiedApk = null
    }

    private fun mapNetworkError(cause: Throwable): UpdateError {
        val net = cause as? UpdateNetworkException ?: return UpdateError.Network
        return when (net.kind) {
            UpdateNetworkException.Kind.RATE_LIMITED -> UpdateError.RateLimited
            UpdateNetworkException.Kind.NO_RELEASE -> UpdateError.NoRelease
            UpdateNetworkException.Kind.HTTP_ERROR -> UpdateError.HttpError(net.message.orEmpty())
            UpdateNetworkException.Kind.INVALID_RESPONSE -> UpdateError.InvalidResponse
            UpdateNetworkException.Kind.TOO_LARGE,
            UpdateNetworkException.Kind.UNTRUSTED_REDIRECT,
            -> UpdateError.InvalidResponse
            UpdateNetworkException.Kind.NETWORK -> UpdateError.Network
        }
    }

    private fun mapChecksumError(cause: Throwable): UpdateError =
        if (cause is UpdateNetworkException) mapNetworkError(cause) else UpdateError.ChecksumMismatch

    private fun mapVerifyError(failure: ApkVerifyFailure): UpdateError = when (failure) {
        ApkVerifyFailure.BAD_PACKAGE -> UpdateError.BadPackage
        ApkVerifyFailure.PACKAGE_MISMATCH -> UpdateError.PackageMismatch
        ApkVerifyFailure.NOT_NEWER_VERSION -> UpdateError.NotNewerVersion
        ApkVerifyFailure.SIGNATURE_MISMATCH -> UpdateError.SignatureMismatch
    }
}
