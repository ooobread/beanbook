package io.github.pintofi.beanbook.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Specific reason an APK failed pre-install verification. */
internal enum class ApkVerifyFailure {
    BAD_PACKAGE,
    PACKAGE_MISMATCH,
    NOT_NEWER_VERSION,
    SIGNATURE_MISMATCH,
}

/** Result of inspecting a downloaded APK before committing an install session. */
internal sealed interface ApkVerifyResult {
    data object Valid : ApkVerifyResult
    data class Invalid(val failure: ApkVerifyFailure) : ApkVerifyResult
}

/**
 * Verifies a downloaded APK's package identity, version code and signing certificate against the
 * running app, then hands it to Android's [PackageInstaller] for user-confirmed installation.
 *
 * Lives strictly in `src/expert`; Play flavor builds never compile this class.
 */
internal object ApkInstaller {

    private const val CACHE_SUBDIR = "app-updates"
    private const val BUFFER_BYTES = 64 * 1024

    fun cacheDir(context: Context): File = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }

    fun cleanCache(context: Context, keepFileName: String? = null) {
        val dir = File(context.cacheDir, CACHE_SUBDIR)
        if (!dir.isDirectory) return
        dir.listFiles().orEmpty().forEach { child ->
            if (child.name != keepFileName) {
                child.delete()
            }
        }
    }

    fun canInstallPackages(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(context: Context): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun verifyApk(context: Context, apk: File): ApkVerifyResult {
        if (!apk.isFile || apk.length() <= 0L) return ApkVerifyResult.Invalid(ApkVerifyFailure.BAD_PACKAGE)
        val manager = context.packageManager
        val archive = archivePackageInfo(manager, apk.absolutePath)
            ?: return ApkVerifyResult.Invalid(ApkVerifyFailure.BAD_PACKAGE)
        if (archive.packageName != context.packageName) {
            return ApkVerifyResult.Invalid(ApkVerifyFailure.PACKAGE_MISMATCH)
        }
        val installed = installedPackageInfo(manager, context.packageName)
            ?: return ApkVerifyResult.Invalid(ApkVerifyFailure.BAD_PACKAGE)
        if (archive.longVersionCode <= installed.longVersionCode) {
            return ApkVerifyResult.Invalid(ApkVerifyFailure.NOT_NEWER_VERSION)
        }
        val archiveSigners = signerDigests(archive.signingInfo)
        val installedSigners = signerDigests(installed.signingInfo)
        if (archiveSigners.isEmpty() || archiveSigners != installedSigners) {
            return ApkVerifyResult.Invalid(ApkVerifyFailure.SIGNATURE_MISMATCH)
        }
        return ApkVerifyResult.Valid
    }

    fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun archivePackageInfo(manager: PackageManager, path: String) =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageArchiveInfo(
                path,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        }

    private fun installedPackageInfo(manager: PackageManager, packageName: String) = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }.getOrNull()

    /**
     * Stages [apk] into a [PackageInstaller.Session] and commits it with an explicit callback to
     * [AppUpdateInstallReceiver], which launches Android's install confirmation dialog.
     *
     * Call from a background I/O thread; copying the APK into the session takes seconds.
     */
    fun commitInstallSession(context: Context, apk: File): Result<Int> {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apk.length())
            setAppPackageName(context.packageName)
        }
        var sessionId = -1
        return try {
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("beanbook-update", 0L, apk.length()).use { output ->
                    apk.inputStream().use { input ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                    session.fsync(output)
                }
                val callbackIntent = Intent(context, AppUpdateInstallReceiver::class.java)
                val pending = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
            }
            Result.success(sessionId)
        } catch (error: IOException) {
            abandonQuietly(installer, sessionId)
            Result.failure(error)
        } catch (error: SecurityException) {
            abandonQuietly(installer, sessionId)
            Result.failure(error)
        } catch (error: IllegalArgumentException) {
            abandonQuietly(installer, sessionId)
            Result.failure(error)
        } catch (error: IllegalStateException) {
            abandonQuietly(installer, sessionId)
            Result.failure(error)
        }
    }

    private fun abandonQuietly(installer: PackageInstaller, sessionId: Int) {
        if (sessionId < 0) return
        runCatching { installer.abandonSession(sessionId) }
    }

    private fun signerDigests(signingInfo: SigningInfo?): Set<String> {
        val signers = signingInfo?.apkContentsSigners.orEmpty()
        if (signers.isEmpty()) return emptySet()
        val digest = MessageDigest.getInstance("SHA-256")
        return signers.map { signature ->
            digest.reset()
            digest.digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}
