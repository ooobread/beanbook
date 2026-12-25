package io.github.pintofi.beanbook.app.ui.onboarding

import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.diagnostics.orLog
import io.github.pintofi.beanbook.app.ledgerBack

import androidx.annotation.StringRes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.onboarding.AccountChoice
import io.github.pintofi.beanbook.app.onboarding.Creation
import io.github.pintofi.beanbook.app.onboarding.LedgerFacts
import io.github.pintofi.beanbook.app.onboarding.SetupDraft
import io.github.pintofi.beanbook.app.ui.AmountField
import io.github.pintofi.beanbook.app.ui.DateField
import io.github.pintofi.beanbook.app.ui.FilterChip
import io.github.pintofi.beanbook.app.ui.FolioBody
import io.github.pintofi.beanbook.app.ui.FolioCheckRow
import io.github.pintofi.beanbook.app.ui.FolioGroup
import io.github.pintofi.beanbook.app.ui.FolioHeading
import io.github.pintofi.beanbook.app.ui.FolioNote
import io.github.pintofi.beanbook.app.ui.FolioRow
import io.github.pintofi.beanbook.app.ui.FolioSwitchRow
import io.github.pintofi.beanbook.app.ui.Highlight
import io.github.pintofi.beanbook.app.ui.InBalanceStamp
import io.github.pintofi.beanbook.app.ui.InputChip
import io.github.pintofi.beanbook.app.ui.LedgerHairline
import io.github.pintofi.beanbook.app.ui.LedgerReveal
import io.github.pintofi.beanbook.app.ui.NumberField
import io.github.pintofi.beanbook.app.ui.TonalButton
import io.github.pintofi.beanbook.app.ui.OutlinedTextField
import io.github.pintofi.beanbook.app.ui.PageLoadingIndicator
import io.github.pintofi.beanbook.app.ui.RuledColumn
import io.github.pintofi.beanbook.app.ui.SquircleCheckbox
import io.github.pintofi.beanbook.app.ui.SuggestingField
import io.github.pintofi.beanbook.app.ui.WorkingBanner
import io.github.pintofi.beanbook.app.ui.localized
import io.github.pintofi.beanbook.app.ui.localizedUnreadableAmount
import io.github.pintofi.beanbook.app.ui.parseTypedAmount
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.ThemeChoice
import io.github.pintofi.beanbook.app.ui.theme.readableMeasureCentred
import io.github.pintofi.beanbook.app.ui.unreadableAmountMessage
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
                    placeholder = { Text(stringResource(R.string.hint_ledger_name)) },
                )
                SuggestingField(
                    value = draft.mainCurrency,
                    onValueChange = { v -> update { it.copy(mainCurrency = v.uppercase(Locale.ROOT)) } },
                    label = stringResource(R.string.main_currency),
                    suggestions = currencyCodes,
                    placeholder = stringResource(R.string.hint_currency),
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
                    placeholder = stringResource(R.string.hint_other_currencies),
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
                TonalButton(
                    onClick = {
                        val code = extra.trim()
                        if (CommodityName.isValid(code) && code !in draft.currencies) {
                            update { it.copy(otherCurrencies = it.otherCurrencies + code) }
                        }
                        extra = ""
                    },
                    enabled = CommodityName.isValid(extra.trim()),
                    shapes = ButtonDefaults.shapes(),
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
                                label = { Text(code) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.remove),
                                        modifier = Modifier.size(InputChipDefaults.IconSize),
                                    )
                                },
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

    PrecisionGroup(draft, update)
    AssetClassGroup(draft, update)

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
                            shapes = FilterChipDefaults.shapes(),
                        )
                    }
                }
                Hint(stringResource(R.string.onboarding_booking_hint))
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
                            shapes = FilterChipDefaults.shapes(),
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
                    shapes = IconButtonDefaults.shapes(),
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
                    placeholder = { Text(stringResource(R.string.hint_currencies)) },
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
                shapes = FilterChipDefaults.shapes(),
            )
        }
    }
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it },
        label = { Text(stringResource(R.string.onboarding_name_under, root)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.hint_new_account)) },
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
    TonalButton(
        onClick = {
            update { it.copy(accounts = it.accounts + AccountChoice(full, on = true, user = true)) }
            typed = ""
        },
        enabled = typed.isNotBlank() && rawProblems.isEmpty(),
        shapes = ButtonDefaults.shapes(),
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
                            shapes = FilterChipDefaults.shapes(),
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
    ledgerBack(enabled = true, preview = true, onBack = onBack)
    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .readableMeasureCentred()
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (creation) {
                is Creation.Idle, is Creation.Working -> MakingLedger(creation)
                is Creation.Done -> LedgerReady(creation)
                is Creation.Failed -> {
                    Text(
                        stringResource(R.string.that_did_not_work),
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(creation.message, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.nothing_was_kept_your_answers_are_still),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.try_again))
                    }
                    TonalButton(
                        onClick = onDefaults, modifier = Modifier.fillMaxWidth(),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(R.string.create_with_defaults_instead))
                    }
                    TonalButton(
                        onClick = onBack,
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(R.string.back_to_my_answers)) }
                }
            }
        }
        // At the foot and outside the scroll, so they do not move under a finger when Beancount's summary arrives.
        LedgerReveal(visible = creation is Creation.Done) {
            val done = creation as? Creation.Done ?: return@LedgerReveal
            Column(
                modifier = Modifier
                    .readableMeasureCentred()
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { onFinish(done.projectId, true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        stringResource(
                            if (done.imported) {
                                R.string.onboarding_add_an_entry
                            } else {
                                R.string.onboarding_add_first_entry
                            },
                        ),
                    )
                }
                TonalButton(
                    onClick = { onFinish(done.projectId, false) }, modifier = Modifier.fillMaxWidth(),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.go_to_home))
                }
            }
        }
    }
}

/** The ledger being written and read: the page's one subject, with the stage in words under the loader. */
@Composable
private fun MakingLedger(creation: Creation) {
    Text(
        stringResource(R.string.making_your_ledger),
        style = MaterialTheme.typography.headlineMediumEmphasized,
        modifier = Modifier.semantics { heading() },
    )
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = Measure.chapter),
        verticalArrangement = Arrangement.spacedBy(Measure.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PageLoadingIndicator()
        Text(
            (creation as? Creation.Working)?.what ?: stringResource(R.string.onboarding_starting),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * What was made or imported, and what Beancount found in it. The stamp lands only once Beancount has read the
 * ledger and found no errors. Its room is kept from the start and the summary is last, so nothing moves when
 * they arrive.
 */
@Composable
private fun LedgerReady(done: Creation.Done) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Measure.gap),
    ) {
        Text(
            stringResource(R.string.your_ledger_is_ready),
            style = MaterialTheme.typography.headlineMediumEmphasized,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Box(Modifier.size(FINISH_STAMP)) {
            // The words are in the summary below; the stamp's own say "again", which is for Home.
            if (done.facts?.errors == 0) {
                InBalanceStamp(modifier = Modifier.clearAndSetSemantics { }, size = FINISH_STAMP)
            }
        }
    }
    RuledColumn {
        Highlight(
            stringResource(
                if (done.imported) R.string.onboarding_copied_as_is else R.string.onboarding_your_new_ledger,
            ),
            done.summary,
        )
        if (done.facts != null || done.factsPending) LedgerHairline()
        when {
            done.facts != null -> Highlight(
                stringResource(R.string.onboarding_what_beancount_found),
                factsLine(done.facts, done.imported),
            )
            done.factsPending -> WorkingBanner(stringResource(R.string.onboarding_reading_banner))
        }
    }
}

private val FINISH_STAMP = 72.dp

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
            orLog("ask about battery use") {
                ask.launch(io.github.pintofi.beanbook.app.work.BatteryExemption.request(context))
            }
        },
        enabled = !granted,
    )
}

/** Decimal places and tolerance for every currency, and for all the others together. */
@Composable
private fun PrecisionGroup(draft: SetupDraft, update: Update) {
    FolioHeading(stringResource(R.string.setup_precision))
    FolioGroup {
        item {
            FolioBody {
                PrecisionRow(
                    title = stringResource(R.string.setup_precision_all),
                    places = draft.generalPlaces,
                    onPlaces = { n -> update { it.copy(generalPlaces = n) } },
                    tolerance = draft.generalTolerance,
                    onTolerance = { t -> update { it.copy(generalTolerance = t) } },
                )
            }
        }
        draft.currencies.forEach { code ->
            item {
                FolioBody {
                    val places = draft.places[code] ?: SetupDraft.usualPlaces(code)
                    PrecisionRow(
                        title = code,
                        places = places,
                        onPlaces = { n -> update { it.copy(places = it.places + (code to n)) } },
                        tolerance = draft.tolerances[code] ?: halfOfLastPlace(places),
                        onTolerance = { t -> update { it.copy(tolerances = it.tolerances + (code to t)) } },
                    )
                }
            }
        }
        item {
            FolioBody {
                Hint(
                    stringResource(
                        if (draft.tolerancesReadable) R.string.setup_precision_hint else R.string.setup_tolerance_error,
                    ),
                    isError = !draft.tolerancesReadable,
                )
            }
        }
    }
}

@Composable
private fun PrecisionRow(
    title: String,
    places: Int,
    onPlaces: (Int) -> Unit,
    tolerance: String,
    onTolerance: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        NumberField(
            value = places,
            onValueChange = onPlaces,
            range = 0..8,
            label = stringResource(R.string.setup_places),
            modifier = Modifier.fillMaxWidth(),
        )
        AmountField(
            value = tolerance,
            onValueChange = onTolerance,
            label = stringResource(R.string.setup_tolerance),
            placeholder = stringResource(R.string.hint_tolerance),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Half of the last shown place: the tolerance Beancount itself would infer for that precision. */
private fun halfOfLastPlace(places: Int): String =
    java.math.BigDecimal("5").movePointLeft(places + 1).toPlainString()

private val ASSET_CLASSES = listOf(
    "equity" to R.string.setup_class_equity,
    "bond" to R.string.setup_class_bond,
    "fund" to R.string.setup_class_fund,
    "other" to R.string.setup_class_other,
)

/** For a code that is not an ISO currency (a share, a fund), what kind of commodity it is. */
@Composable
private fun AssetClassGroup(draft: SetupDraft, update: Update) {
    // Android's Currency.getInstance does not throw for every unknown code, so compare with the list.
    val known = Currency.getAvailableCurrencies().map { it.currencyCode }.toSet()
    val others = draft.currencies.filter { it !in known }
    if (others.isEmpty()) return
    FolioHeading(stringResource(R.string.setup_asset_class))
    FolioGroup {
        others.forEach { code ->
            item {
                FolioBody {
                    Text(code, style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ASSET_CLASSES.forEach { (kind, label) ->
                            FilterChip(
                                selected = (draft.assetClasses[code] ?: "other") == kind,
                                onClick = { update { it.copy(assetClasses = it.assetClasses + (code to kind)) } },
                                label = { Text(stringResource(label)) },
                                shapes = FilterChipDefaults.shapes(),
                            )
                        }
                    }
                }
            }
        }
    }
}
