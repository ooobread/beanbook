package io.github.pintofi.beanbook.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.core.domain.EntryFilter
import io.github.pintofi.beanbook.core.domain.LedgerSnapshot
import io.github.pintofi.beanbook.core.domain.ViewAnswer
import io.github.pintofi.beanbook.core.domain.ViewRequest

/**
 * The one filter that Home, Journal and Balances share.
 *
 * Held by the application rather than by a screen, so it survives switching tabs and turning the
 * phone, and is gone when the app is. Not written to disk: a filter somebody forgot about would
 * make the first look at the books after a restart a look at part of them.
 */
class LedgerFilterState {
    var filter by mutableStateOf(EntryFilter())
        private set

    /** The Journal's one chip: errors, pending or other flags. */
    internal var chip by mutableStateOf<JournalFilter?>(null)

    /** The open ledger before any filter, for counting what a filter would keep; null on a screen on its own. */
    var whole by mutableStateOf<LedgerSnapshot?>(null)

    fun setQuery(query: String) {
        filter = filter.copy(query = query)
    }

    fun setPayee(payee: String) {
        filter = filter.copy(payee = payee)
    }

    fun setAccount(account: String) {
        filter = filter.copy(account = account)
    }

    /** Sets what Fava is asked, all at once: the sheet applies its fields together when it closes. */
    fun setView(view: ViewRequest) {
        filter = filter.copy(view = view)
    }

    fun clear() {
        filter = EntryFilter()
    }

    /**
     * Fava's answer to the current view request, or null before there is one. It is only ever read together with
     * the request and the ledger it was made for (see `filteredBy`).
     */
    var answer by mutableStateOf<ViewAnswer?>(null)
        private set

    /** True while the engine is working out the current request. */
    var applying by mutableStateOf(false)
        private set

    /** Why there is no answer when the engine itself could not be asked, not when Fava refused an input. */
    internal var unavailableReason by mutableStateOf<FilterUnavailable?>(null)
        private set

    /** Asks the engine for Fava's answer; set by the application, null where there is no engine. */
    var matcher: (suspend (ViewRequest) -> Result<ViewAnswer>?)? = null

    /**
     * Works out the current request. Called again whenever the ledger or the request changes, and cancelled by
     * the caller when either does, so a late answer for an old one is never kept.
     */
    suspend fun resolve() {
        val request = filter.view
        unavailableReason = null
        if (!request.isActive) {
            answer = null
            applying = false
            return
        }
        applying = true
        try {
            val result = matcher?.invoke(request)
            answer = result?.getOrNull()
            unavailableReason = when {
                result == null -> FilterUnavailable.EngineUnavailable
                result.isFailure -> FilterUnavailable.ApplyFailed(result.exceptionOrNull()?.message.orEmpty())
                else -> null
            }
        } finally {
            applying = false
        }
    }
}

internal sealed interface FilterUnavailable {
    data object EngineUnavailable : FilterUnavailable
    data class ApplyFailed(val detail: String) : FilterUnavailable
}

/**
 * The filter the app provides. Null where nothing provides one (a screen on its own, as in a UI
 * test), and [ledgerFilter] then gives that screen a filter of its own. A default shared by
 * everything that reads it would carry one screen's search into the next one's.
 */
val LocalLedgerFilter = staticCompositionLocalOf<LedgerFilterState?> { null }

/** The app's shared filter, or a private one for a screen shown without it. */
@Composable
fun ledgerFilter(): LedgerFilterState =
    LocalLedgerFilter.current ?: androidx.compose.runtime.remember { LedgerFilterState() }

/**
 * What the three screens are filtered by, one chip each with a cross, and a way to drop them all.
 *
 * Shown at the top of every screen that obeys the filter, so a narrowed Home or Balances never
 * looks like the whole ledger. Draws nothing when there is no filter.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedgerFilterBar(modifier: Modifier = Modifier, inset: androidx.compose.ui.unit.Dp = Measure.gutter) {
    val state = ledgerFilter()
    val filter = state.filter
    if (!filter.isActive) return
    // One block, so a parent that spaces its children out does not pull the chips and the
    // sentence beneath them apart.
    androidx.compose.foundation.layout.Column(modifier = modifier.padding(horizontal = inset)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (filter.query.isNotBlank()) {
                val words = filter.query.trim()
                FilterChipWithCross(
                    stringResource(R.string.filter_chip_search, words),
                    stringResource(R.string.filter_chip_search_remove_cd, words),
                ) { state.setQuery("") }
            }
            val view = filter.view
            val withoutWord = stringResource(R.string.filter_without_spoken)
            val spoken = { text: String -> text.trim().replace(Regex("-(?=[#^])"), withoutWord) }
            if (filter.account.isNotBlank()) {
                val account = filter.account.trim()
                FilterChipWithCross(
                    stringResource(R.string.filter_chip_account, account),
                    stringResource(R.string.filter_chip_account_remove_cd, account),
                ) { state.setAccount("") }
            }
            if (filter.payee.isNotBlank()) {
                val payee = filter.payee.trim()
                FilterChipWithCross("Payee: $payee", "Remove the payee $payee") { state.setPayee("") }
            }
            if (view.time.isNotBlank()) {
                val time = view.time.trim()
                FilterChipWithCross(
                    stringResource(R.string.filter_chip_time, time),
                    stringResource(R.string.filter_chip_time_remove_cd, time),
                ) { state.setView(view.copy(time = "")) }
            }
            if (view.text.isNotBlank()) {
                val text = view.text.trim()
                FilterChipWithCross(
                    stringResource(R.string.filter_chip_text, text),
                    stringResource(R.string.filter_chip_text_remove_cd, text),
                ) { state.setView(view.copy(text = "")) }
            }
            if (view.tags.isNotBlank()) {
                FilterChipWithCross(
                    stringResource(R.string.filter_chip_tags, view.tags.trim()),
                    stringResource(R.string.filter_chip_tags_remove_cd, spoken(view.tags)),
                ) {
                    state.setView(view.copy(tags = ""))
                }
            }
            if (view.amount.isNotBlank()) {
                FilterChipWithCross(
                    stringResource(R.string.filter_chip_amount, view.amount.trim()),
                    stringResource(R.string.filter_chip_amount_remove_cd, spoken(view.amount)),
                ) {
                    state.setView(view.copy(amount = ""))
                }
            }
            val clearAllCd = stringResource(R.string.filter_remove_all_cd)
            TonalButton(
                onClick = state::clear,
                modifier = Modifier.semantics { contentDescription = clearAllCd },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.clear_all)) }
        }
        // Why nothing is shown, in Fava's own words when it refused the filter. Never left to look like
        // an empty ledger.
        val refusal = (state.answer as? ViewAnswer.Refused)?.takeIf { it.request == filter.view }
        val unavailableText = when (val reason = state.unavailableReason) {
            FilterUnavailable.EngineUnavailable -> stringResource(R.string.filter_unavailable)
            is FilterUnavailable.ApplyFailed -> stringResource(R.string.filter_apply_failed, reason.detail)
            null -> null
        }
        val status = refusal?.let { "${localizedFieldName(it.field)}: ${it.message}" } ?: unavailableText
        if (filter.view.isActive && status != null) {
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = Measure.snug),
            )
        } else if (filter.view.isActive && state.applying) {
            Text(
                stringResource(R.string.filter_applying),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Measure.snug),
            )
        }
        Text(
            stringResource(R.string.filter_search_active_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = Measure.snug),
        )
    }
}

@Composable
private fun FilterChipWithCross(text: String, describe: String, onRemove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(text, maxLines = 1) },
        trailingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
        modifier = Modifier.semantics { contentDescription = describe },
    )
}

/** What a person calls the box an input was typed in. */
@Composable
internal fun localizedFieldName(field: String): String = when (field) {
    "time" -> stringResource(R.string.filter_field_time)
    "text" -> stringResource(R.string.filter_field_text)
    "amount" -> stringResource(R.string.filter_field_amount)
    else -> stringResource(R.string.filter_field_tags)
}
