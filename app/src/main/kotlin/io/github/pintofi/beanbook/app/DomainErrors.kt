package io.github.pintofi.beanbook.app

import android.content.Context
import io.github.pintofi.beanbook.app.backup.AppDataApplied
import io.github.pintofi.beanbook.core.data.ArchiveProblem
import io.github.pintofi.beanbook.core.data.ImportProblem
import io.github.pintofi.beanbook.core.data.PluginSafeMode
import io.github.pintofi.beanbook.core.data.RestoreDiff
import io.github.pintofi.beanbook.core.data.RestoredPlugins
import io.github.pintofi.beanbook.core.domain.PluginRejection
import io.github.pintofi.beanbook.core.engine.EngineStatus
import io.github.pintofi.beanbook.engine.remote.RemoteAddress
import io.github.pintofi.beanbook.engine.remote.RemoteException
import io.github.pintofi.beanbook.engine.remote.RemoteFailure

/** Localized user-facing descriptions for pure-domain errors and outcomes. */

internal fun ArchiveProblem.localized(context: Context): String = when (this) {
    ArchiveProblem.NotAnArchive -> context.getString(R.string.archive_not_backup)
    is ArchiveProblem.UnsupportedSchema -> context.getString(R.string.archive_unsupported_schema, version)
    is ArchiveProblem.MissingFile -> context.getString(R.string.archive_missing_file, path)
    is ArchiveProblem.ChecksumMismatch -> context.getString(R.string.archive_checksum_mismatch, path)
    is ArchiveProblem.SizeMismatch -> context.getString(R.string.archive_size_mismatch, path, actual, expected)
    is ArchiveProblem.UnexpectedFile -> context.getString(R.string.archive_unexpected_file, path)
    is ArchiveProblem.Unreadable -> context.getString(R.string.archive_unreadable, reason)
    ArchiveProblem.PassphraseNeeded -> context.getString(R.string.archive_passphrase_needed)
    ArchiveProblem.WrongPassphrase -> context.getString(R.string.archive_wrong_passphrase)
    is ArchiveProblem.TooLarge -> context.getString(R.string.archive_too_large, what, limit / (1024 * 1024))
}

internal fun ImportProblem.localized(context: Context): String = when (this) {
    is ImportProblem.PathTraversal -> context.getString(R.string.import_problem_traversal, path)
    is ImportProblem.AbsolutePath -> context.getString(R.string.import_problem_absolute, path)
    is ImportProblem.Symlink -> context.getString(R.string.import_problem_symlink, path)
    is ImportProblem.CaseCollision -> context.getString(R.string.import_problem_case_collision, path, existing)
    is ImportProblem.DuplicateEntry -> context.getString(R.string.import_problem_duplicate, path)
    is ImportProblem.TooDeep -> context.getString(R.string.import_problem_too_deep, path, segments)
    is ImportProblem.NameTooLong -> context.getString(R.string.import_problem_name_too_long, path)
    is ImportProblem.TooLarge -> context.getString(R.string.import_problem_too_large, totalBytes)
    is ImportProblem.TooManyEntries -> context.getString(R.string.import_problem_too_many, count)
    is ImportProblem.ReservedName -> context.getString(R.string.import_problem_reserved, path)
}

internal fun RestoredPlugins.Held.localized(context: Context): String? {
    if (!any) return null
    val off = if (turnedOff.isEmpty()) {
        null
    } else {
        context.resources.getQuantityString(
            R.plurals.restored_plugins_off,
            turnedOff.size,
            turnedOff.size,
            turnedOff.joinToString(", "),
        )
    }
    val refused = if (notAllowed.isEmpty()) {
        null
    } else {
        context.resources.getQuantityString(
            R.plurals.restored_plugins_not_allowed,
            notAllowed.size,
            notAllowed.joinToString(", "),
        )
    }
    return listOfNotNull(off, refused).joinToString(" ")
}

internal fun PluginRejection.localized(context: Context): String = when (this) {
    PluginRejection.UserCodeNotAllowed -> context.getString(R.string.plugin_reject_user_code)
    is PluginRejection.NativeCode -> context.resources.getQuantityString(
        R.plurals.plugin_reject_native,
        paths.size,
        paths.size,
        paths.first(),
    )
    is PluginRejection.AndroidBridge -> context.getString(
        R.string.plugin_reject_bridge,
        imports.first().file,
        imports.first().line,
    )
    is PluginRejection.UnsafePaths -> context.resources.getQuantityString(
        R.plurals.plugin_reject_unsafe_paths,
        paths.size,
        paths.size,
        paths.first(),
    )
    PluginRejection.NoPythonFound -> context.getString(R.string.plugin_reject_no_python)
    PluginRejection.TooLarge -> context.getString(R.string.plugin_reject_too_large)
}

internal fun PluginSafeMode.Recovery.localized(context: Context): String = if (disabled) {
    context.getString(R.string.plugin_crash_disabled, pluginId, module)
} else {
    context.getString(R.string.plugin_crash_gone, pluginId, module)
}

internal fun RemoteFailure.localized(context: Context): String = when (this) {
    is RemoteFailure.CertificateRejected -> context.getString(R.string.remote_err_cert)
    is RemoteFailure.Unreachable -> context.getString(R.string.remote_err_unreachable)
    is RemoteFailure.Unauthorised -> context.getString(R.string.remote_err_unauthorised, status)
    is RemoteFailure.Rejected -> context.getString(R.string.remote_err_rejected, status)
    is RemoteFailure.Unexpected -> {
        val localizedDetail = when (detail) {
            "not connected to a server yet" -> context.getString(R.string.remote_err_not_connected_detail)
            "the server's answer was too large" -> context.getString(R.string.remote_err_answer_too_large)
            else -> detail
        }
        context.getString(R.string.remote_err_unexpected, localizedDetail)
    }
}

internal fun RemoteAddress.Companion.Problem.localized(context: Context): String = when (this) {
    RemoteAddress.Companion.Problem.Empty -> context.getString(R.string.remote_addr_empty)
    is RemoteAddress.Companion.Problem.UnsupportedScheme ->
        context.getString(R.string.remote_addr_unsupported_scheme, scheme)
    RemoteAddress.Companion.Problem.NoHost -> context.getString(R.string.remote_addr_no_host)
    is RemoteAddress.Companion.Problem.Malformed -> context.getString(R.string.remote_addr_malformed, reason)
}

internal fun EngineStatus.Failed.localizedRemoteMessage(context: Context): String {
    val remote = (cause as? RemoteException)?.failure
    if (remote != null) return remote.localized(context)
    val prefix = "Something went wrong talking to the server: "
    return if (message.startsWith(prefix)) {
        val detail = message.removePrefix(prefix).removeSuffix(".")
        context.getString(R.string.remote_err_unexpected, detail)
    } else {
        message
    }
}

internal fun RestoreDiff.localized(context: Context): String {
    if (isEmpty) return context.getString(R.string.backup_diff_exact_match)
    val parts = buildList {
        if (added.isNotEmpty()) {
            add(context.resources.getQuantityString(R.plurals.backup_diff_added, added.size, added.size))
        }
        if (changed.isNotEmpty()) {
            add(context.resources.getQuantityString(R.plurals.backup_diff_changed, changed.size, changed.size))
        }
        if (removed.isNotEmpty()) {
            add(context.resources.getQuantityString(R.plurals.backup_diff_removed, removed.size, removed.size))
        }
    }
    val joined = parts.reduce { acc, part -> context.getString(R.string.backup_diff_pair, acc, part) }
    return context.getString(R.string.backup_diff_sentence, joined)
}

internal fun AppDataApplied.localized(context: Context): String? {
    if (count == 0 && notes.isEmpty()) return null
    val head = if (count == 0) {
        null
    } else {
        context.resources.getQuantityString(R.plurals.backup_brought_back_app_data, count, count)
    }
    val localizedNotes = notes.map { localizeAppDataNote(context, it) }
    return listOfNotNull(head, *localizedNotes.toTypedArray()).joinToString(" ")
}

private fun localizeAppDataNote(context: Context, note: String): String {
    if (note == "The ledger colour in the backup was not recognised, so it was left out.") {
        return context.getString(R.string.backup_note_colour_unrecognised)
    }
    if (note == "The remote server address in the backup was not usable, so it was left out.") {
        return context.getString(R.string.backup_note_remote_unusable)
    }
    if (note == "The remote server's password is not in a backup: enter it again to connect.") {
        return context.getString(R.string.backup_note_remote_password)
    }
    val catPrefix = "Catalogue plugins that were installed: "
    val catSuffix = ". Install them again from Plugins."
    if (note.startsWith(catPrefix) && note.endsWith(catSuffix)) {
        val names = note.removePrefix(catPrefix).removeSuffix(catSuffix)
        return context.getString(R.string.backup_note_catalogue_reinstall, names)
    }
    val failMarker = " could not be brought back: "
    val idx = note.indexOf(failMarker)
    if (idx > 0 && note.endsWith(".")) {
        val rawWhat = note.substring(0, idx)
        val detail = note.substring(idx + failMarker.length, note.length - 1)
        val what = when (rawWhat) {
            "Templates" -> context.getString(R.string.backup_section_templates)
            "Where entries are saved" -> context.getString(R.string.backup_section_entry_files)
            "Rules for shared text" -> context.getString(R.string.backup_section_share_rules)
            "Scripts" -> context.getString(R.string.backup_section_scripts)
            "Preferences" -> context.getString(R.string.backup_section_preferences)
            "The ledger colour" -> context.getString(R.string.backup_item_ledger_colour)
            "The server address" -> context.getString(R.string.backup_section_remote)
            else -> rawWhat
        }
        return context.getString(R.string.backup_note_item_failed, what, detail)
    }
    return note
}

internal fun localizeAttachReason(context: Context, raw: String): String {
    if (raw == "only files from another app can be attached") {
        return context.getString(R.string.attach_only_other_app)
    }
    if (raw == "that file belongs to Beanbook already") {
        return context.getString(R.string.attach_belongs_to_beanbook)
    }
    if (raw == "only JPEG, PNG and PDF files can be shared here") {
        return context.getString(R.string.attach_only_jpg_png_pdf)
    }
    val largeMatch = ATTACH_TOO_LARGE.matchEntire(raw)
    if (largeMatch != null) {
        val mb = largeMatch.groupValues[1].toLongOrNull() ?: 25L
        return context.getString(R.string.attach_too_large, mb)
    }
    return raw
}

internal fun localizeProbeReason(context: Context, raw: String): String = when (raw) {
    "it could not be tried" -> context.getString(R.string.probe_could_not_try)
    "it did not import" -> context.getString(R.string.probe_did_not_import)
    else -> raw
}

internal fun localizePdfReason(context: Context, raw: String): String {
    if (raw == "a document needs at least one page") return context.getString(R.string.pdf_needs_one_page)
    PDF_UNREADABLE.matchEntire(raw)?.let { m ->
        val page = m.groupValues[1].toIntOrNull() ?: 1
        return context.getString(R.string.pdf_page_unreadable, page, m.groupValues[2])
    }
    PDF_ENCODE.matchEntire(raw)?.let { m ->
        val page = m.groupValues[1].toIntOrNull() ?: 1
        return context.getString(R.string.pdf_page_encode_failed, page)
    }
    return raw
}

internal fun localizePackageReason(context: Context, raw: String): String =
    localizeExactPackageReason(context, raw)
        ?: localizeWheelPackageReason(context, raw)
        ?: localizeUpstreamPackageReason(context, raw)
        ?: raw

private fun localizeExactPackageReason(context: Context, raw: String): String? = when (raw) {
    "GitHub is limiting requests right now. Try again later." ->
        context.getString(R.string.pkg_err_github_rate_limit)
    "the install could not be journalled" -> context.getString(R.string.pkg_err_journal_failed)
    "the packages could not be moved into place" -> context.getString(R.string.pkg_err_move_failed)
    "the new packages could not be recorded" -> context.getString(R.string.pkg_err_record_failed)
    "the new packages could not be switched to" -> context.getString(R.string.pkg_err_switch_failed)
    "the download is larger than expected" -> context.getString(R.string.pkg_err_download_too_large)
    "this edition does not download packages" -> context.getString(R.string.pkg_err_edition_no_download)
    "This edition does not download plugins." -> context.getString(R.string.pkg_err_edition_no_plugins)
    "This edition does not check for plugin updates." ->
        context.getString(R.string.pkg_err_edition_no_update_check)
    "This edition cannot download packages. The version from the project's own site can." ->
        context.getString(R.string.packages_edition_no_download)
    else -> null
}

private fun localizeWheelPackageReason(context: Context, raw: String): String? {
    PKG_NO_WHEEL.matchEntire(raw)?.let { return context.getString(R.string.pkg_err_no_wheel, it.groupValues[1]) }
    PKG_NOT_NAME.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_not_package_name, it.groupValues[1])
    }
    PKG_NATIVE.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_native_disallowed, it.groupValues[1])
    }
    PKG_DOWNLOAD.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_download_failed, it.groupValues[1])
    }
    PKG_DIGEST.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_digest_mismatch, it.groupValues[1])
    }
    PKG_UNPACK.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_unpack_failed, it.groupValues[1])
    }
    return null
}

private fun localizeUpstreamPackageReason(context: Context, raw: String): String? {
    PKG_ARCHIVE_LARGE.matchEntire(raw)?.let { m ->
        return context.getString(R.string.pkg_err_archive_too_large, m.groupValues[1].toIntOrNull() ?: 50)
    }
    PKG_ANSWER_LARGE.matchEntire(raw)?.let { m ->
        return context.getString(R.string.pkg_err_answer_too_large, m.groupValues[1].toIntOrNull() ?: 3)
    }
    PKG_PYPI_HTTP.matchEntire(raw)?.let { m ->
        return context.getString(R.string.pkg_err_pypi_http, m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2])
    }
    PKG_GITHUB_HTTP.matchEntire(raw)?.let { m ->
        return context.getString(
            R.string.pkg_err_github_http,
            m.groupValues[1].toIntOrNull() ?: 0,
            m.groupValues[2],
        )
    }
    PKG_GITHUB_UNREAD.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_github_unreadable, it.groupValues[1])
    }
    PKG_UNKNOWN_ORIGIN.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_unknown_origin, it.groupValues[1])
    }
    PKG_UNSUP_SOURCE.matchEntire(raw)?.let {
        return context.getString(R.string.pkg_err_unsupported_source, it.groupValues[1])
    }
    return null
}

private val ATTACH_TOO_LARGE = Regex("""the file is larger than (\d+) MB""")
private val PDF_UNREADABLE = Regex("""page (\d+) could not be read: (.+)""")
private val PDF_ENCODE = Regex("""page (\d+) could not be encoded""")
private val PKG_NO_WHEEL = Regex("""no Android-compatible wheel for (.+)""")
private val PKG_NOT_NAME = Regex(""""(.+)" is not a package name""")
private val PKG_NATIVE = Regex("""(.+) contains native code, which this edition may not install""")
private val PKG_DOWNLOAD = Regex("""(.+) could not be downloaded""")
private val PKG_DIGEST = Regex("""(.+) did not match the digest its index published""")
private val PKG_UNPACK = Regex("""(.+) could not be unpacked""")
private val PKG_ARCHIVE_LARGE = Regex("""the archive is larger than (\d+) MB""")
private val PKG_ANSWER_LARGE = Regex("""the answer is larger than (\d+) MB""")
private val PKG_PYPI_HTTP = Regex("""PyPI answered HTTP (\d+) for (.+)""")
private val PKG_GITHUB_HTTP = Regex("""GitHub answered HTTP (\d+) for (.+)""")
private val PKG_GITHUB_UNREAD = Regex("""GitHub's answer for (.+) could not be read""")
private val PKG_UNKNOWN_ORIGIN = Regex("""the app does not know where (.+) came from""")
private val PKG_UNSUP_SOURCE = Regex("""(.+) comes from a source the app cannot ask""")
