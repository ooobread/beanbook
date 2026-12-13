package io.github.pintofi.beanbook.app.backup

import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.localized
import io.github.pintofi.beanbook.app.plainReason
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import io.github.pintofi.beanbook.app.storage.ContextHolder
import io.github.pintofi.beanbook.app.ui.AppDataUi
import io.github.pintofi.beanbook.core.data.ArchiveEncryption
import io.github.pintofi.beanbook.core.data.ArchiveProblem
import io.github.pintofi.beanbook.core.data.BackupArchive
import io.github.pintofi.beanbook.core.data.BackupManifest
import io.github.pintofi.beanbook.core.data.BackupRetention
import io.github.pintofi.beanbook.core.data.ProjectRegistry
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import io.github.pintofi.beanbook.core.data.RestorePlan
import io.github.pintofi.beanbook.core.data.RestoreStaged
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backing up and restoring, from the app's point of view.
 *
 * Everything that decides whether data survives lives in `:core-data` and is tested on the
 * JVM. What is here is the part that needs Android: writing through a `content://` URI the
 * user picked, and keeping the UI honest about what happened.
 */
class BackupController(
    private val workspace: ProjectWorkspace,
    private val registry: ProjectRegistry,
    private val scope: CoroutineScope,
    private val appVersion: String,
    /** Engine versions for the manifest; empty when the engine is not running. */
    private val engineVersions: suspend () -> Map<String, String> = { emptyMap() },
    /** The edition's plugin rules; a restored plugin is always turned off, and one this refuses is said so. */
    pluginPolicy: io.github.pintofi.beanbook.core.domain.PluginPolicy? = null,
    /** Installs catalogue plugins by id, one after another; null where this edition cannot. */
    private val installCatalogue: ((List<String>) -> Unit)? = null,
    /** Re-reads the preference files a restore replaced, so the running app shows them and keeps them. */
    private val reloadPreferences: () -> Unit = {},
) {
    /** Catalogue plugins the last restore listed, until the person installs them or leaves. */
    @Volatile private var reinstall: List<String> = emptyList()

    private val context get() = ContextHolder.require()
    private val stateDir = context.filesDir.resolve("state")
    private val appData = AppDataSource(workspace, stateDir)
    private val appDataRestorer = AppDataRestorer(workspace, stateDir)
    private val archives = BackupArchive(workspace)
    private val restores = RestorePlan(workspace, pluginPolicy)
    private val derivation = Argon2idKeyDerivation()

    /** Set when a restore stopped because the archive is encrypted and needs a passphrase. */
    private val _passphraseNeeded = MutableStateFlow(false)
    val passphraseNeeded: StateFlow<Boolean> = _passphraseNeeded.asStateFlow()

    /** The archive a passphrase is being asked for, kept so the retry has something to open. */
    private var pendingArchive: File? = null

    /** A restore waiting for the user to accept or discard it. */
    private val _pendingRestore = MutableStateFlow<RestoreStaged.Ready?>(null)
    val pendingRestore: StateFlow<RestoreStaged.Ready?> = _pendingRestore.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** The app-data items ticked for the backup whose file the person is choosing; read once by [backupTo]. */
    @Volatile var appDataForNextBackup: Set<String>? = null

    /** What the Backup screen offers: what could go into a backup, and what the staged one holds. */
    fun appDataUi(projectId: String?): AppDataUi = if (projectId == null) {
        AppDataUi()
    } else {
        AppDataUi(
            reinstall = reinstall,
            installAgain = installCatalogue?.let { install ->
                {
                    val ids = reinstall
                    reinstall = emptyList()
                    _message.value = context.getString(R.string.backup_installing_catalogue)
                    install(ids)
                }
            },
            available = appData.available(projectId),
            restoreItems = _pendingRestore.value?.appDataStaging
                ?.let { appDataRestorer.preview(it, projectId) }.orEmpty(),
        )
    }

    /** The default name for a new archive: sortable, and obvious a year later. */
    fun suggestedName(projectId: String, now: Instant = Instant.now()): String {
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")
            .withZone(ZoneId.systemDefault())
            .format(now)
        return "$projectId-$stamp.bcaz"
    }

    /**
     * Writes a backup of [projectId] to a document the user chose.
     *
     * Partial failure is reported as failure: if the write throws part-way, the message says
     * so rather than claiming a backup exists (docs/storage-and-backup.md §7).
     */
    fun backupTo(
        resolver: ContentResolver,
        uri: Uri,
        projectId: String,
        passphrase: CharArray? = null,
    ) {
        val appDataKeys = appDataForNextBackup
        appDataForNextBackup = null
        // Copied synchronously, before the coroutine starts. The caller is entitled to wipe
        // its own array the moment this returns — and does — so reading it later would derive
        // a key from a wiped buffer and produce an archive nobody can open. That is exactly
        // what happened the first time this ran on a device.
        val ownPassphrase = passphrase?.copyOf()

        scope.launch {
            _message.value = context.getString(
                if (passphrase == null) R.string.backup_in_progress else R.string.backup_encrypting_in_progress,
            )
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val title = registry.summarise(projectId).title
                    val engines = runCatching { engineVersions() }.getOrDefault(emptyMap())
                    resolver.openOutputStream(uri, "wt")?.use { out ->
                        archives.write(
                            projectId = projectId,
                            out = out,
                            appVersion = appVersion,
                            engineVersions = engines,
                            projectTitle = title,
                            passphrase = ownPassphrase,
                            derivation = if (ownPassphrase == null) null else derivation,
                            appData = appDataKeys?.let { appData.payloads(projectId, it) }.orEmpty(),
                            leaveOutPlugins = appDataKeys?.let { appData.pluginsLeftOut(projectId, it) }.orEmpty(),
                        )
                    } ?: error(context.getString(R.string.backup_write_denied))
                }
            }
            ownPassphrase?.fill('\u0000')
            _message.value = result.fold(
                onSuccess = { manifest -> describe(manifest) },
                onFailure = { failure ->
                    Log.w(TAG, "backup failed", failure)
                    // Opening the destination for writing empties it, so a failure part-way
                    // leaves a truncated file there. Removed when the provider allows it, and
                    // said plainly when it does not.
                    val removed = runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                        .getOrDefault(false)
                    val resId = if (removed) R.string.backup_failed_removed else R.string.backup_failed_partial
                    context.getString(resId, failure.plainReason(context))
                },
            )
        }
    }

    private fun describe(manifest: BackupManifest): String {
        val size = when {
            manifest.totalBytes >= 1_000_000 -> "%.1f MB".format(manifest.totalBytes / 1e6)
            manifest.totalBytes >= 1_000 -> "${manifest.totalBytes / 1000} KB"
            else -> "${manifest.totalBytes} B"
        }
        val files = context.resources.getQuantityString(
            R.plurals.backup_done_files,
            manifest.files.size,
            manifest.files.size,
        )
        val extra = manifest.appData.size.takeIf { it > 0 }?.let {
            context.resources.getQuantityString(R.plurals.backup_done_app_data, it, it)
        }.orEmpty()
        val sealed = if (manifest.encryption is ArchiveEncryption.None) {
            ""
        } else {
            context.getString(R.string.backup_done_encrypted)
        }
        return context.getString(R.string.backup_done_summary, files, extra, size, sealed)
    }

    /**
     * Verifies an archive and stages it, then reports what restoring it would change.
     *
     * Nothing live is touched here: the user sees the diff first and decides
     * ([acceptRestore] / [discardRestore]).
     */
    fun stageRestore(
        resolver: ContentResolver,
        uri: Uri,
        projectId: String,
        passphrase: CharArray? = null,
    ) {
        val ownStagePassphrase = passphrase?.copyOf()
        scope.launch {
            _message.value = context.getString(R.string.backup_checking)
            val staged = withContext(Dispatchers.IO) {
                runCatching {
                    // Copied into the cache first: verification reads the archive several
                    // times, and a content:// stream is not reliably seekable.
                    val local = File(context.cacheDir, "restore.bcaz")
                    resolver.openInputStream(uri)?.use { input ->
                        local.outputStream().use { output -> input.copyTo(output) }
                    } ?: error(context.getString(R.string.backup_open_denied))
                    pendingArchive = local
                    restores.stage(projectId, local, ownStagePassphrase, derivation)
                }
            }

            staged.fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is RestoreStaged.Ready -> {
                            _pendingRestore.value = outcome
                            _passphraseNeeded.value = false
                            _message.value = outcome.diff.localized(context)
                            dropArchiveCopy()
                        }
                        is RestoreStaged.Refused -> {
                            _pendingRestore.value = null
                            // An encrypted archive is not a failure — it is a question.
                            _passphraseNeeded.value =
                                outcome.problems.any {
                                    it is ArchiveProblem.PassphraseNeeded ||
                                        it is ArchiveProblem.WrongPassphrase
                                }
                            _message.value = outcome.problems.first().localized(context)
                        }
                    }
                },
                onFailure = {
                    _pendingRestore.value = null
                    dropArchiveCopy()
                    _message.value = ArchiveProblem
                        .Unreadable(it.message ?: it.javaClass.simpleName)
                        .localized(context)
                },
            )
        }
    }

    /** Retries a staged restore with the passphrase the user has now typed. */
    fun retryRestoreWithPassphrase(projectId: String, passphrase: CharArray) {
        val archive = pendingArchive ?: return
        val ownPassphrase = passphrase.copyOf()
        scope.launch {
            _message.value = context.getString(R.string.backup_opening)
            val staged = withContext(Dispatchers.IO) {
                runCatching { restores.stage(projectId, archive, ownPassphrase, derivation) }
            }
            ownPassphrase.fill('\u0000')
            staged.fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is RestoreStaged.Ready -> {
                            _pendingRestore.value = outcome
                            _passphraseNeeded.value = false
                            _message.value = outcome.diff.localized(context)
                            dropArchiveCopy()
                        }
                        is RestoreStaged.Refused -> {
                            _passphraseNeeded.value = true
                            _message.value = outcome.problems.first().localized(context)
                        }
                    }
                },
                onFailure = {
                    _message.value = context.getString(R.string.backup_open_failed, it.plainReason(context))
                },
            )
        }
    }

    /** Puts the staged restore in place, keeping the previous project as a rollback point. */
    fun acceptRestore(
        projectId: String,
        appDataKeys: Set<String> = emptySet(),
        clash: Clash = Clash.KEEP_MINE,
        onRestored: () -> Unit,
    ) {
        val staged = _pendingRestore.value ?: return
        // Cleared and announced at once, not when the copy ends: the Restore button stays on
        // screen for as long as the staged restore is pending, and a second tap during a
        // long copy would start a second restore over the first.
        val left = staged.appDataStaging != null && appDataKeys.isEmpty()
        _pendingRestore.value = null
        _message.value = context.getString(R.string.backup_restoring)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { restores.activate(projectId, staged.staging, manifest = staged.manifest) }
            }
            val applied = staged.appDataStaging?.let { dir ->
                withContext(Dispatchers.IO) {
                    // Only a restore that went through brings app data back; either way the staging is removed.
                    val outcome = if (result.isSuccess) {
                        runCatching { appDataRestorer.apply(dir, projectId, appDataKeys, clash) }
                    } else {
                        null
                    }
                    dir.deleteRecursively()
                    outcome
                }
            }
            reinstall = applied?.getOrNull()?.catalogue.orEmpty()
            if (applied?.getOrNull()?.needsRestart == true) reloadPreferences()
            _message.value = result.fold(
                onSuccess = { kept ->
                    val heldNote = restores.lastHeld.localized(context)?.let { " $it" }.orEmpty()
                    val appDataNote = applied?.fold(
                        onSuccess = { it.localized(context)?.let { text -> " $text" } },
                        onFailure = {
                            " " + context.getString(R.string.backup_app_data_restore_failed, it.plainReason(context))
                        },
                    ).orEmpty()
                    val leftNote = if (left) " " + context.getString(R.string.backup_app_data_left_out) else ""
                    context.getString(R.string.backup_restored_kept, kept.name) + heldNote + appDataNote + leftNote
                },
                onFailure = { context.getString(R.string.backup_restore_failed, it.plainReason(context)) },
            )
            if (result.isSuccess) onRestored()
        }
    }

    /**
     * Deletes the cache copy of the archive being restored.
     *
     * It is a full copy of someone's ledger (readable, when the archive is not encrypted), and
     * once the restore is staged -- or has failed for good -- nothing needs it. It is kept
     * only while a passphrase is still being asked for, because the retry opens it again.
     */
    private fun dropArchiveCopy() {
        val copy = pendingArchive ?: return
        pendingArchive = null
        scope.launch(Dispatchers.IO) { copy.delete() }
    }

    fun discardRestore(projectId: String) {
        dropArchiveCopy()
        scope.launch {
            withContext(Dispatchers.IO) { restores.discardStaging(projectId) }
            _pendingRestore.value = null
            _message.value = context.getString(R.string.backup_restore_cancelled)
        }
    }

    fun rollbackPoints(projectId: String): List<String> =
        restores.rollbackPoints(projectId).map { it.name }

    /**
     * Applies retention to the backups in a folder the user chose.
     *
     * Only files this app wrote are considered — a `.bcaz` with a manifest naming this
     * project. Nothing else in that folder is ever touched, because it is the user's folder
     * and may hold anything.
     */
    fun applyRetention(
        folder: DocumentFile,
        projectId: String,
        retention: BackupRetention,
        now: Instant = Instant.now(),
    ): List<String> {
        val candidates = folder.listFiles()
            .filter { it.isFile && it.name?.endsWith(".bcaz") == true }
            .mapNotNull { document ->
                val name = document.name ?: return@mapNotNull null
                val local = File(ContextHolder.require().cacheDir, "retention-check.bcaz")
                try {
                    runCatching {
                        ContextHolder.require().contentResolver.openInputStream(document.uri)
                            ?.use { input -> local.outputStream().use { input.copyTo(it) } }
                        val manifest = archives.peek(local) ?: return@mapNotNull null
                        if (manifest.projectId != projectId) return@mapNotNull null
                        document to BackupRetention.Archive(name, manifest.createdAt)
                    }.getOrNull()
                } finally {
                    local.delete()
                }
            }

        val expired = retention.expired(candidates.map { it.second }, now).map { it.name }.toSet()
        return candidates
            .filter { it.second.name in expired }
            .mapNotNull { (document, archive) -> archive.name.takeIf { document.delete() } }
    }

    fun clearMessage() {
        _message.value = null
    }

    private companion object {
        const val TAG = "BackupController"
    }
}
