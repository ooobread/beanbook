package io.github.pintofi.beanbook.app

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.pintofi.beanbook.core.domain.LedgerSnapshot
import io.github.pintofi.beanbook.core.domain.Valuation
import io.github.pintofi.beanbook.core.engine.EngineStatus

/** Localised valuation label resource, keeping [Valuation.label] untouched for core-domain tests. */
@StringRes
internal fun Valuation.labelRes(): Int = when (this) {
    Valuation.UNITS -> R.string.units
    Valuation.COST -> R.string.at_cost
    Valuation.VALUE -> R.string.market_value_w
}

/** Localised edition name resource. */
@StringRes
internal fun editionNameRes(name: String): Int =
    if (name == "Expert") R.string.edition_expert_name else R.string.edition_play_name

/** Localised label resource for each top-level destination, keeping [Surface.label] untouched. */
@StringRes
internal fun Surface.labelRes(): Int = when (this) {
    Surface.HOME -> R.string.nav_home
    Surface.JOURNAL -> R.string.nav_journal
    Surface.BALANCES -> R.string.nav_balances
    Surface.REPORTS -> R.string.nav_reports
    Surface.MORE -> R.string.nav_more
}

/** Localised label resource for each More hub section, keeping [MoreSection.label] untouched. */
@StringRes
internal fun MoreSection.labelRes(): Int = when (this) {
    MoreSection.PROJECTS -> R.string.more_projects
    MoreSection.FILES -> R.string.more_files
    MoreSection.ACCOUNTS -> R.string.more_accounts
    MoreSection.ENTRY_FILES -> R.string.more_entry_files
    MoreSection.DOCUMENTS -> R.string.more_documents
    MoreSection.BACKUP -> R.string.more_backup
    MoreSection.MIRROR -> R.string.more_mirror
    MoreSection.GITHUB_SYNC -> R.string.more_github_sync
    MoreSection.REMOTE -> R.string.more_remote
    MoreSection.SHARING -> R.string.more_sharing
    MoreSection.PLUGINS -> R.string.more_plugins
    MoreSection.APPEARANCE -> R.string.more_appearance
    MoreSection.SCRIPTS -> R.string.more_scripts
    MoreSection.LICENCES -> R.string.more_licences
    MoreSection.DIAGNOSTICS -> R.string.more_diagnostics
    MoreSection.ABOUT -> R.string.more_about
}

/** Localised subtitle resource for each row in [MoreMenu]. */
@StringRes
internal fun MoreSection.descriptionRes(): Int = when (this) {
    MoreSection.PROJECTS -> R.string.more_projects_desc
    MoreSection.FILES -> R.string.more_files_desc
    MoreSection.ACCOUNTS -> R.string.more_accounts_desc
    MoreSection.ENTRY_FILES -> R.string.more_entry_files_desc
    MoreSection.DOCUMENTS -> R.string.more_documents_desc
    MoreSection.BACKUP -> R.string.more_backup_desc
    MoreSection.MIRROR -> R.string.more_mirror_desc
    MoreSection.GITHUB_SYNC -> R.string.more_github_sync_desc
    MoreSection.REMOTE -> R.string.more_remote_desc
    MoreSection.SHARING -> R.string.more_sharing_desc
    MoreSection.PLUGINS -> R.string.more_plugins_desc
    MoreSection.APPEARANCE -> R.string.more_appearance_desc
    MoreSection.SCRIPTS -> R.string.more_scripts_desc
    MoreSection.LICENCES -> R.string.more_licences_desc
    MoreSection.DIAGNOSTICS -> R.string.more_diagnostics_desc
    MoreSection.ABOUT -> R.string.more_about_desc
}

/** Localised top-bar health line, mirroring [ledgerHealth] without altering its plain-Kotlin tests. */
@Composable
internal fun ledgerHealthText(status: EngineStatus, ledger: LedgerSnapshot?): String = when {
    ledger == null && status is EngineStatus.Failed -> stringResource(R.string.health_read_failed)
    ledger == null -> stringResource(R.string.health_loading)
    else -> {
        val txns = ledger.entryCounts["Transaction"] ?: 0
        val errors = ledger.errors.size
        val extFailures = ledger.extensionFailures
        listOfNotNull(
            pluralStringResource(R.plurals.health_transactions, txns, txns),
            if (errors == 0) {
                stringResource(R.string.health_no_errors)
            } else {
                pluralStringResource(R.plurals.health_errors, errors, errors)
            },
            if (extFailures == 0) {
                null
            } else {
                pluralStringResource(R.plurals.health_extensions_failed, extFailures, extFailures)
            },
        ).joinToString(" · ")
    }
}
