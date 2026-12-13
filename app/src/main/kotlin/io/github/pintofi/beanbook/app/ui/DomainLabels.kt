package io.github.pintofi.beanbook.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.core.domain.AccountNames
import io.github.pintofi.beanbook.core.domain.AccountProblem
import io.github.pintofi.beanbook.core.domain.DraftProblem
import io.github.pintofi.beanbook.core.domain.NewLedgerFile
import io.github.pintofi.beanbook.core.domain.SpendingPeriod

/** Localised wording for a [DraftProblem], keeping [DraftProblem.describe] intact for unit tests. */
@Composable
internal fun DraftProblem.localized(): String = when (this) {
    is DraftProblem.InvalidDate -> stringResource(R.string.problem_invalid_date, value)
    is DraftProblem.InvalidFlag -> when {
        value.isBlank() -> stringResource(R.string.problem_flag_empty)
        value.codePointCount(0, value.length) > 1 -> stringResource(R.string.problem_flag_too_long, value)
        value.length == 1 && value[0] in 'a'..'z' ->
            stringResource(R.string.problem_flag_lowercase, value, value.uppercase())
        else -> stringResource(R.string.problem_flag_invalid, value)
    }
    is DraftProblem.TooFewPostings -> stringResource(R.string.problem_too_few_postings, count)
    is DraftProblem.InvalidAccount -> stringResource(R.string.problem_invalid_account, account)
    is DraftProblem.UnknownAccount -> stringResource(R.string.problem_unknown_account, account)
    is DraftProblem.ClosedAccount -> stringResource(R.string.problem_closed_account, account, closed)
    is DraftProblem.TooManyElidedPostings -> stringResource(R.string.problem_too_many_elided, count)
    is DraftProblem.DoesNotBalance ->
        stringResource(R.string.problem_does_not_balance, residuals.joinToString(", ") { it.format() })
    is DraftProblem.InvalidTag -> stringResource(R.string.problem_invalid_tag, tag)
    is DraftProblem.InvalidLink -> stringResource(R.string.problem_invalid_link, link)
    is DraftProblem.InvalidCurrency -> stringResource(R.string.problem_invalid_currency, currency)
    is DraftProblem.InvalidMetadataKey -> stringResource(R.string.problem_invalid_metadata_key, key)
    is DraftProblem.MissingText -> stringResource(R.string.problem_missing_text, localizedMissingWhat(what))
    is DraftProblem.PathOutsideProject -> stringResource(R.string.problem_path_outside_project, path)
    DraftProblem.MissingAmount -> stringResource(R.string.problem_missing_amount)
    is DraftProblem.UnreadableDetails -> stringResource(R.string.problem_unreadable_details, account, reason)
}

@Composable
private fun localizedMissingWhat(what: String): String = when (what) {
    "note" -> stringResource(R.string.problem_missing_note)
    "document path" -> stringResource(R.string.problem_missing_doc_path)
    "event type" -> stringResource(R.string.problem_missing_event_type)
    "event description" -> stringResource(R.string.problem_missing_event_desc)
    "query name" -> stringResource(R.string.problem_missing_query_name)
    "query" -> stringResource(R.string.problem_missing_query)
    "custom type" -> stringResource(R.string.problem_missing_custom_type)
    else -> what
}

/** Localised wording for an [AccountProblem], keeping [AccountProblem.describe] intact for tests. */
@Composable
internal fun AccountProblem.localized(roots: AccountNames = AccountNames.DEFAULT): String = when (this) {
    AccountProblem.UnknownRoot -> stringResource(
        R.string.account_problem_unknown_root,
        roots.assets,
        roots.liabilities,
        roots.equity,
        roots.income,
        roots.expenses,
    )
    is AccountProblem.NoName -> stringResource(R.string.account_problem_no_name, root)
    is AccountProblem.BadComponent -> stringResource(R.string.account_problem_bad_component, text)
    AccountProblem.EmptyComponent -> stringResource(R.string.account_problem_empty_component)
    is AccountProblem.Duplicate -> stringResource(R.string.account_problem_duplicate, name)
}

/** Localised wording for a [NewLedgerFile.Result.Problem]. */
@Composable
internal fun NewLedgerFile.Result.Problem.localized(): String = when (message) {
    "Give the file a name." -> stringResource(R.string.new_file_problem_empty)
    "Leave out quotes, backslashes and the characters * ? [ ]." -> stringResource(R.string.new_file_problem_chars)
    "Write the place from the main file's folder, not from the root." ->
        stringResource(R.string.new_file_problem_absolute)
    "Use a file name, with folders from the main file's folder; no \"..\"." ->
        stringResource(R.string.new_file_problem_path)
    "The ledger already reads this file. Pick it from the list." -> stringResource(R.string.new_file_problem_exists)
    else -> message
}

/** Non-composable [Context] variant of [AccountProblem.localized] for controllers. */
internal fun AccountProblem.localized(context: Context, roots: AccountNames = AccountNames.DEFAULT): String =
    when (this) {
        AccountProblem.UnknownRoot -> context.getString(
            R.string.account_problem_unknown_root,
            roots.assets,
            roots.liabilities,
            roots.equity,
            roots.income,
            roots.expenses,
        )
        is AccountProblem.NoName -> context.getString(R.string.account_problem_no_name, root)
        is AccountProblem.BadComponent -> context.getString(R.string.account_problem_bad_component, text)
        AccountProblem.EmptyComponent -> context.getString(R.string.account_problem_empty_component)
        is AccountProblem.Duplicate -> context.getString(R.string.account_problem_duplicate, name)
    }

@StringRes
internal fun SpendingPeriod.labelRes(): Int = when (this) {
    SpendingPeriod.THIS_MONTH -> R.string.spending_period_this_month
    SpendingPeriod.LAST_30_DAYS -> R.string.spending_period_last_30_days
    SpendingPeriod.THIS_YEAR -> R.string.spending_period_this_year
}

@StringRes
internal fun SpendingPeriod.shortLabelRes(): Int = when (this) {
    SpendingPeriod.THIS_MONTH -> R.string.spending_period_this_month_short
    SpendingPeriod.LAST_30_DAYS -> R.string.spending_period_last_30_days_short
    SpendingPeriod.THIS_YEAR -> R.string.spending_period_this_year_short
}

@StringRes
internal fun HomeCard.labelRes(): Int = when (this) {
    HomeCard.FIGURES -> R.string.home_card_figures_label
    HomeCard.CASH_FLOW -> R.string.home_cash_flow_title
    HomeCard.SPENDING -> R.string.home_spending_title
    HomeCard.ATTENTION -> R.string.home_attention_title
    HomeCard.PENDING -> R.string.home_pending_title
}

@StringRes
internal fun HomeCard.detailRes(): Int = when (this) {
    HomeCard.FIGURES -> R.string.home_card_figures_detail
    HomeCard.CASH_FLOW -> R.string.home_card_cash_flow_detail
    HomeCard.SPENDING -> R.string.home_card_spending_detail
    HomeCard.ATTENTION -> R.string.home_card_attention_detail
    HomeCard.PENDING -> R.string.home_card_pending_detail
}
