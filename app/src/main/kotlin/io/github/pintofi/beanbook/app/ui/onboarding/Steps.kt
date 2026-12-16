package io.github.pintofi.beanbook.app.ui.onboarding

import io.github.pintofi.beanbook.app.R

import androidx.annotation.StringRes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.onboarding.AccountChoice
import io.github.pintofi.beanbook.app.onboarding.Creation
import io.github.pintofi.beanbook.app.onboarding.LedgerFacts
import io.github.pintofi.beanbook.app.onboarding.SetupDraft
import io.github.pintofi.beanbook.app.ui.AmountField
import io.github.pintofi.beanbook.app.ui.DateField
import io.github.pintofi.beanbook.app.ui.FolioBody
import io.github.pintofi.beanbook.app.ui.FolioCheckRow
import io.github.pintofi.beanbook.app.ui.FolioGroup
import io.github.pintofi.beanbook.app.ui.FolioHeading
import io.github.pintofi.beanbook.app.ui.FolioNote
import io.github.pintofi.beanbook.app.ui.FolioRow
import io.github.pintofi.beanbook.app.ui.FolioSwitchRow
import io.github.pintofi.beanbook.app.ui.Highlight
import io.github.pintofi.beanbook.app.ui.LedgerHairline
import io.github.pintofi.beanbook.app.ui.RuledColumn
import io.github.pintofi.beanbook.app.ui.WorkingBanner
import io.github.pintofi.beanbook.app.ui.NumberField
import io.github.pintofi.beanbook.app.ui.StatusLine
import io.github.pintofi.beanbook.app.ui.SquircleCheckbox
import io.github.pintofi.beanbook.app.ui.SuggestingField
import io.github.pintofi.beanbook.app.ui.localized
import io.github.pintofi.beanbook.app.ui.localizedUnreadableAmount
import io.github.pintofi.beanbook.app.ui.parseTypedAmount
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.ThemeChoice
import io.github.pintofi.beanbook.core.domain.AccountName
import io.github.pintofi.beanbook.core.domain.CommodityName
import io.github.pintofi.beanbook.core.domain.LedgerBlueprint
import java.util.Currency
import java.util.Locale

private typealias Update = ((SetupDraft) -> SetupDraft) -> Unit

/** Currencies some country uses today; the full list also holds ADP, AFA and other retired codes. */
private val currencyCodes: List<String> by lazy {
    Locale.getAvailableLocales()
        .mapNotNull { runCatching { Currency.getInstance(it)?.currencyCode }.getOrNull() }
        .distinct().sorted()
}

private val PAGES: List<Pair<String?, Int>> = listOf(
    null to R.string.onboarding_page_default,
    "balance_sheet/" to R.string.onboarding_page_balance_sheet,
    "income_statement/" to R.string.income_statement,
    "journal/" to R.string.onboarding_page_journal,
)

@StringRes
private fun LedgerBlueprint.Check.labelRes(): Int = when (this) {
    LedgerBlueprint.Check.CHECK_COMMODITY -> R.string.onboarding_check_commodity
    LedgerBlueprint.Check.LEAFONLY -> R.string.onboarding_check_leafonly
    LedgerBlueprint.Check.UNIQUE_PRICES -> R.string.onboarding_check_unique_prices
    LedgerBlueprint.Check.SELLGAINS -> R.string.onboarding_check_sellgains
    LedgerBlueprint.Check.NOUNUSED -> R.string.onboarding_check_nounused
}

@StringRes
private fun accountRootLabelRes(root: String): Int = when (root) {
    "Assets" -> R.string.onboarding_root_assets
    "Liabilities" -> R.string.onboarding_root_liabilities
    "Income" -> R.string.onboarding_root_income
    "Expenses" -> R.string.onboarding_root_expenses
    else -> R.string.onboarding_root_equity
}

@StringRes
private fun ThemeChoice.onboardingLabelRes(): Int = when (this) {
    ThemeChoice.SYSTEM -> R.string.appearance_theme_follow_system
    ThemeChoice.LIGHT -> R.string.appearance_theme_light
    ThemeChoice.DARK -> R.string.appearance_theme_dark
    ThemeChoice.BLACK -> R.string.appearance_theme_black
}

@Composable
internal fun BasicsStep(draft: SetupDraft, update: Update) {
    var extra by rememberSaveable { mutableStateOf("") }
    var fine by rememberSaveable { mutableStateOf(false) }
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    val named = Currency.getAvailableCurrencies().firstOrNull { it.currencyCode == draft.mainCurrency }

    FolioHeading(stringResource(R.string.onboarding_your_ledger))
    FolioGroup {
        item {
            FolioBody {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { v -> update { it.copy(name = v) } },
                    label = { Text(stringResource(R.string.ledger_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SuggestingField(
                    value = draft.mainCurrency,
                    onValueChange = { v -> update { it.copy(mainCurrency = v.uppercase(Locale.ROOT)) } },
                    label = stringResource(R.string.main_currency),
                    suggestions = currencyCodes,
                )
                val mainBad = draft.mainCurrency.isNotBlank() && !CommodityName.isValid(draft.mainCurrency.trim())
                Hint(
                    if (mainBad) {
                        stringResource(R.string.onboarding_currency_rule, draft.mainCurrency.trim())
                    } else if (named != null) {
                        stringResource(R.string.onboarding_currency_named_hint, named.getDisplayName(locale))
                    } else {
                        stringResource(R.string.onboarding_currency_fallback_hint)
                    },
                    isError = mainBad,
                )
            }
        }
        item {
            FolioBody {
                SuggestingField(
                    value = extra,
                    onValueChange = { extra = it.uppercase(Locale.ROOT) },
                    label = stringResource(R.string.other_currencies),
                    suggestions = currencyCodes - draft.currencies.toSet(),
                )
                val extraBad = extra.isNotBlank() && !CommodityName.isValid(extra.trim())
                Hint(
                    if (extraBad) {
                        stringResource(R.string.onboarding_currency_rule, extra.trim())
                    } else {
                        stringResource(R.string.onboarding_other_currencies_hint)
                    },
                    isError = extraBad,
                )
                OutlinedButton(
                    onClick = {
                        val code = extra.trim()
                        if (CommodityName.isValid(code) && code !in draft.currencies) {
                            update { it.copy(otherCurrencies = it.otherCurrencies + code) }
                        }
                        extra = ""
                    },
                    enabled = CommodityName.isValid(extra.trim()),
                ) { Text(stringResource(R.string.add_currency)) }
                if (draft.otherCurrencies.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        draft.otherCurrencies.forEach { code ->
                            InputChip(
                                selected = true,
                                onClick = {
                                    update {
                                        it.copy(
                                            otherCurrencies = it.otherCurrencies - code,
                                            reportIn = it.reportIn - code,
                                        )
                                    }
                                },
                                label = { Text("$code  ✕") },
                            )
                        }
                    }
                }
            }
        }
    }

    FolioHeading(stringResource(R.string.onboarding_dates_heading))
    FolioGroup {
        item {
            FolioBody {
                DateField(
                    value = draft.start,
                    onValueChange = { v -> update { it.copy(start = v) } },
                    label = stringResource(R.string.books_begin_on),
                    modifier = Modifier.fillMaxWidth(),
                )
                Hint(stringResource(R.string.onboarding_start_date_hint))
            }
        }
    }

    FolioGroup {
        item {
            FolioRow(
                title = stringResource(
                    if (fine) R.string.onboarding_hide_fine_tuning else R.string.onboarding_fine_tune,
                ),
                detail = stringResource(R.string.onboarding_fine_tune_detail),
                icon = androidx.compose.material.icons.Icons.Outlined.Tune,
                onClick = { fine = !fine },
            )
        }
    }
    if (!fine) return

    FolioHeading(stringResource(R.string.onboarding_decimal_places_heading))
    FolioGroup {
        item {
            FolioBody {
                draft.currencies.forEach { code ->
                    NumberField(
                        value = draft.places[code] ?: SetupDraft.usualPlaces(code),
                        onValueChange = { n -> update { it.copy(places = it.places + (code to n)) } },
                        range = 0..8,
                        label = stringResource(R.string.onboarding_decimal_places_for, code),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Hint(stringResource(R.string.onboarding_decimal_places_hint))
            }
        }
    }

    FolioHeading(stringResource(R.string.onboarding_booking_heading))
    FolioGroup {
        item {
            FolioBody {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("STRICT", "FIFO", "LIFO", "HIFO", "STRICT_WITH_SIZE").forEach { method ->
                        FilterChip(
                            selected = draft.booking == method,
                            onClick = { update { it.copy(booking = method) } },
                            label = { Text(method) },
                        )
                    }
                }
                Hint(stringResource(R.string.onboarding_booking_hint))
            }
        }
    }

    FolioHeading(stringResource(R.string.onboarding_fiscal_heading))
    FolioGroup {
        item {
            FolioBody {
                OutlinedTextField(
                    value = draft.fiscalYearEnd.orEmpty(),
                    onValueChange = { v -> update { it.copy(fiscalYearEnd = v.trim().ifEmpty { null }) } },
                    label = { Text(stringResource(R.string.financial_year_ends_mm_dd)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Hint(
                    if (draft.fiscalYearEndReadable) {
                        stringResource(R.string.onboarding_fiscal_valid_hint)
                    } else {
                        stringResource(R.string.onboarding_fiscal_invalid_hint, draft.fiscalYearEnd.orEmpty())
                    },
                    isError = !draft.fiscalYearEndReadable,
                )
            }
        }
    }

    FolioHeading(stringResource(R.string.onboarding_reports_open_heading))
    FolioGroup {
        item {
            FolioBody {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PAGES.forEach { (path, labelRes) ->
                        FilterChip(
                            selected = draft.reportsOpenOn == path,
                            onClick = { update { it.copy(reportsOpenOn = path) } },
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }
            }
        }
    }

    if (draft.otherCurrencies.isNotEmpty()) {
        FolioHeading(stringResource(R.string.onboarding_also_total_heading))
        FolioGroup {
            draft.otherCurrencies.forEach { code ->
                item {
                    FolioSwitchRow(
                        title = code,
                        checked = draft.reportIn.contains(code),
                        onCheckedChange = { on ->
                            update { it.copy(reportIn = if (on) it.reportIn + code else it.reportIn - code) }
                        },
                    )
                }
            }
        }
    }

    FolioHeading(stringResource(R.string.onboarding_checks_heading))
    FolioGroup {
        LedgerBlueprint.Check.entries.forEach { check ->
            item {
                FolioSwitchRow(
                    title = stringResource(check.labelRes()),
                    checked = check in draft.checks,
                    onCheckedChange = { on ->
                        update { it.copy(checks = if (on) it.checks + check else it.checks - check) }
                    },
                )
            }
        }
    }
    FolioNote(stringResource(R.string.onboarding_checks_note))
}

@Composable
internal fun AccountsStep(draft: SetupDraft, update: Update) {
    FolioNote(stringResource(R.string.onboarding_accounts_note))
    FolioGroup {
        item {
            FolioSwitchRow(
                title = stringResource(R.string.onboarding_every_account_uses, draft.mainCurrency),
                checked = draft.everyAccountUsesMain,
                onCheckedChange = { on -> update { it.copy(everyAccountUsesMain = on) } },
                detail = stringResource(
                    if (draft.everyAccountUsesMain) {
                        R.string.onboarding_every_account_on
                    } else {
                        R.string.onboarding_every_account_off
                    },
                ),
            )
        }
    }
    listOf("Assets", "Liabilities", "Income", "Expenses", "Equity").forEach { root ->
        val rows = draft.accounts.filter { it.name.substringBefore(':') == root }
        if (rows.isEmpty()) return@forEach
        FolioHeading(stringResource(accountRootLabelRes(root)))
        FolioGroup {
            rows.forEach { choice ->
                item { AccountChoiceRow(choice, draft.everyAccountUsesMain, update) }
            }
        }
    }
    FolioHeading(stringResource(R.string.onboarding_add_account_heading))
    FolioGroup { item { FolioBody { AddAccount(draft, update) } } }
    FolioNote(
        stringResource(R.string.custom_account_note),
    )
    if (!draft.accounts.any { it.on && it.name.startsWith("Assets:") }) {
        FolioNote(stringResource(R.string.onboarding_need_asset_note))
    }
}

/** One account of the setup as a row of a folio: a checkbox and its name, and its currencies when asked for. */
@Composable
private fun AccountChoiceRow(choice: AccountChoice, everyAccountUsesMain: Boolean, update: Update) {
    val removeCd = stringResource(R.string.onboarding_remove_account_cd, choice.name)
    FolioCheckRow(
        title = choice.name,
        checked = choice.on || choice.locked,
        onCheckedChange = { on ->
            update { d ->
                val flipped = d.accounts.map { if (it.name == choice.name) it.copy(on = on) else it }
                d.copy(accounts = flipped)
            }
        },
        enabled = !choice.locked,
        detail = if (choice.locked) stringResource(R.string.onboarding_locked_opening_detail) else null,
        // Only an account the person added can be taken out again; the starter list is switched off instead.
        trailing = if (choice.user) {
            {
                androidx.compose.material3.IconButton(
                    onClick = {
                        update { d ->
                            d.copy(
                                accounts = d.accounts.filter { it.name != choice.name },
                                opening = d.opening - choice.name,
                            )
                        }
                    },
                    modifier = Modifier.semantics { contentDescription = removeCd },
                ) {
                    androidx.compose.material3.Icon(
                        androidx.compose.material.icons.Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            null
        },
        below = {
            if (!everyAccountUsesMain && !choice.locked && choice.on) {
                OutlinedTextField(
                    value = choice.currencies,
                    onValueChange = { v ->
                        update { d ->
                            d.copy(
                                accounts = d.accounts.map {
                                    if (it.name == choice.name) it.copy(currencies = v) else it
                                },
                            )
                        }
                    },
                    label = {
                        Text(stringResource(R.string.onboarding_currencies_for, choice.name.substringAfterLast(':')))
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Measure.indent)
                        .padding(bottom = Measure.gap),
                )
            }
        },
    )
}

@Composable
private fun AddAccount(draft: SetupDraft, update: Update) {
    var root by rememberSaveable { mutableStateOf("Assets") }
    var typed by rememberSaveable { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Assets", "Liabilities", "Income", "Expenses", "Equity").forEach {
            FilterChip(
                selected = root == it,
                onClick = { root = it },
                label = { Text(stringResource(accountRootLabelRes(it))) },
            )
        }
    }
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it },
        label = { Text(stringResource(R.string.onboarding_name_under, root)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    val tidy = AccountName.normalise(typed)
    val full = "$root:$tidy"
    val rawProblems = if (typed.isBlank()) {
        emptyList()
    } else {
        AccountName.problems(full, existing = draft.accounts.map { it.name })
    }
    if (typed.isNotBlank()) {
        val hintText = rawProblems.firstOrNull()?.localized()
            ?: stringResource(R.string.onboarding_will_add_as, full)
        Hint(hintText, isError = rawProblems.isNotEmpty())
    }
    OutlinedButton(
        onClick = {
            update { it.copy(accounts = it.accounts + AccountChoice(full, on = true, user = true)) }
            typed = ""
        },
        enabled = typed.isNotBlank() && rawProblems.isEmpty(),
    ) { Text(stringResource(R.string.add_account)) }
}

@Composable
internal fun GetSetStep(
    draft: SetupDraft,
    update: Update,
    themeChoice: ThemeChoice,
    actions: SetupActions,
    notificationsGranted: Boolean,
) {
    val balanceable = draft.accounts.filter {
        it.on && (it.name.startsWith("Assets:") || it.name.startsWith("Liabilities:"))
    }
    FolioHeading(stringResource(R.string.onboarding_opening_heading))
    FolioGroup {
        item {
            FolioBody {
                balanceable.forEach { choice ->
                    val typed = draft.opening[choice.name].orEmpty()
                    AmountField(
                        value = typed,
                        onValueChange = { v -> update { it.copy(opening = it.opening + (choice.name to v)) } },
                        label = choice.name,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (typed.isNotBlank() && parseTypedAmount(typed) == null) {
                        Hint(localizedUnreadableAmount(typed), isError = true)
                    }
                }
            }
        }
    }
    FolioNote(stringResource(R.string.onboarding_opening_note))

    FolioHeading(stringResource(R.string.onboarding_appearance_heading))
    FolioGroup {
        item {
            FolioBody {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeChoice.entries.forEach {
                        FilterChip(
                            selected = themeChoice == it,
                            onClick = { actions.onThemeChoice(it) },
                            label = { Text(stringResource(it.onboardingLabelRes())) },
                        )
                    }
                }
            }
        }
    }

    FolioHeading(stringResource(R.string.onboarding_notifications_heading))
    FolioGroup {
        item {
            // Greyed and saying so once the permission is given, so there is nothing left to press.
            FolioRow(
                title = stringResource(
                    if (notificationsGranted) {
                        R.string.onboarding_notifications_granted
                    } else {
                        R.string.onboarding_notifications_allow
                    },
                ),
                detail = stringResource(R.string.onboarding_notifications_detail),
                icon = androidx.compose.material.icons.Icons.Outlined.Notifications,
                onClick = actions.onAskNotifications,
                enabled = !notificationsGranted,
            )
        }
    }

    if (io.github.pintofi.beanbook.app.work.BatteryExemption.available) {
        FolioHeading(stringResource(R.string.battery_heading))
        FolioGroup { item { BatteryRow() } }
    }

    FolioHeading(stringResource(R.string.onboarding_mirror_heading))
    FolioGroup {
        item {
            FolioRow(
                title = stringResource(
                    if (draft.mirrorFolder == null) {
                        R.string.onboarding_mirror_choose
                    } else {
                        R.string.onboarding_mirror_change
                    },
                ),
                detail = stringResource(
                    if (draft.mirrorFolder == null) {
                        R.string.onboarding_mirror_empty_detail
                    } else {
                        R.string.onboarding_mirror_chosen_detail
                    },
                ),
                icon = androidx.compose.material.icons.Icons.Outlined.Folder,
                onClick = actions.onPickMirrorFolder,
                opens = true,
            )
        }
    }
}

@Composable
internal fun FinishPage(
    creation: Creation,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onDefaults: () -> Unit,
    onFinish: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (creation) {
            is Creation.Idle, is Creation.Working -> {
                Text(stringResource(R.string.making_your_ledger), style = MaterialTheme.typography.headlineSmall)
                StatusLine((creation as? Creation.Working)?.what ?: stringResource(R.string.onboarding_starting))
            }
            is Creation.Done -> {
                Text(stringResource(R.string.your_ledger_is_ready), style = MaterialTheme.typography.headlineSmall)
                RuledColumn {
                    Highlight(
                        stringResource(
                            if (creation.imported) {
                                R.string.onboarding_copied_as_is
                            } else {
                                R.string.onboarding_your_new_ledger
                            },
                        ),
                        creation.summary,
                    )
                    if (creation.facts != null || creation.factsPending) LedgerHairline()
                    when {
                        creation.facts != null ->
                            Highlight(
                                stringResource(R.string.onboarding_what_beancount_found),
                                factsLine(creation.facts, creation.imported),
                            )
                        creation.factsPending -> WorkingBanner(stringResource(R.string.onboarding_reading_banner))
                    }
                }
                Button(onClick = { onFinish(creation.projectId, true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(
                            if (creation.imported) {
                                R.string.onboarding_add_an_entry
                            } else {
                                R.string.onboarding_add_first_entry
                            },
                        ),
                    )
                }
                OutlinedButton(onClick = { onFinish(creation.projectId, false) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.go_to_home))
                }
            }
            is Creation.Failed -> {
                Text(stringResource(R.string.that_did_not_work), style = MaterialTheme.typography.headlineSmall)
                Text(creation.message, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.nothing_was_kept_your_answers_are_still),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(
                    stringResource(R.string.try_again),
                ) }
                OutlinedButton(onClick = onDefaults, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.create_with_defaults_instead))
                }
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.back_to_my_answers)) }
            }
        }
    }
}

@Composable
private fun factsLine(f: LedgerFacts, imported: Boolean): String {
    val errors = if (f.errors == 0) {
        stringResource(R.string.onboarding_facts_no_errors)
    } else {
        pluralStringResource(R.plurals.onboarding_facts_errors, f.errors, "%,d".format(f.errors))
    }
    val entries = pluralStringResource(R.plurals.onboarding_facts_entries, f.entries, "%,d".format(f.entries))
    // A new ledger's first row already counts its files and accounts.
    if (!imported) return stringResource(R.string.onboarding_facts_new, entries, errors)
    val files = pluralStringResource(R.plurals.onboarding_facts_files, f.files, "%,d".format(f.files))
    val accounts = pluralStringResource(R.plurals.onboarding_facts_accounts, f.accounts, "%,d".format(f.accounts))
    return stringResource(R.string.onboarding_facts_imported, files, entries, accounts, errors)
}

private fun Modifier.fillMaxSize(): Modifier = this.then(Modifier.fillMaxWidth())

/**
 * The row that lets Beanbook's background work run without battery limits. Greyed and saying so once it is
 * given; read again when the person comes back from Android's prompt.
 */
@Composable
private fun BatteryRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var granted by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(io.github.pintofi.beanbook.app.work.BatteryExemption.granted(context))
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { granted = io.github.pintofi.beanbook.app.work.BatteryExemption.granted(context) }
    FolioRow(
        title = stringResource(if (granted) R.string.battery_granted else R.string.battery_title),
        detail = stringResource(R.string.battery_detail),
        icon = androidx.compose.material.icons.Icons.Outlined.Sync,
        onClick = {
            runCatching { ask.launch(io.github.pintofi.beanbook.app.work.BatteryExemption.request(context)) }
        },
        enabled = !granted,
    )
}
