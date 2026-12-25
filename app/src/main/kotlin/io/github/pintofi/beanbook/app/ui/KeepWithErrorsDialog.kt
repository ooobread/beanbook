package io.github.pintofi.beanbook.app.ui

import io.github.pintofi.beanbook.app.R

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.undo.HeldOffer

/**
 * The question asked when a change the person wrote would add errors to the ledger.
 *
 * Nothing has been saved when it is shown: the ledger is as it was. Don't save is the first and filled
 * button and is what Back and a tap outside do, so a stray tap never writes a broken ledger; Save anyway
 * makes the change with its errors kept, and Undo can take it back. The errors are listed as the ledger
 * reports them, the first few, so the person can judge them.
 */
@Composable
fun KeepWithErrorsDialog(offer: HeldOffer, onKeep: () -> Unit, onDiscard: () -> Unit, onClose: () -> Unit) {
    val count = offer.held.newErrors.size
    val title = if (offer.problem != null) {
        stringResource(R.string.keep_errors_nothing_saved)
    } else {
        pluralStringResource(R.plurals.keep_errors_adds_errors, count, count)
    }
    val dontSaveCd = stringResource(R.string.keep_errors_dont_save_cd)
    val saveAnywayCd = stringResource(R.string.keep_errors_save_anyway_cd)
    AlertDialog(
        onDismissRequest = if (offer.problem != null) onClose else onDiscard,
        modifier = Modifier.semantics { paneTitle = title },
        title = { Text(title) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                if (offer.problem != null) {
                    Text(offer.problem)
                    return@Column
                }
                Text(stringResource(R.string.keep_errors_not_saved, offer.what))
                offer.held.newErrors.take(SHOWN).forEach { error ->
                    Text(error, style = MaterialTheme.typography.bodySmall)
                }
                if (count > SHOWN) {
                    Text(
                        stringResource(R.string.journal_and_more, count - SHOWN),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    stringResource(R.string.keep_errors_anyway),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            if (offer.problem != null) {
                Button(onClick = onClose, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.close)) }
            } else {
                Button(
                    onClick = onDiscard,
                    modifier = Modifier.semantics { contentDescription = dontSaveCd },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.don_t_save)) }
            }
        },
        dismissButton = {
            if (offer.problem == null) {
                TonalButton(
                    onClick = onKeep,
                    enabled = !offer.working,
                    modifier = Modifier.semantics { contentDescription = saveAnywayCd },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        stringResource(
                            if (offer.working) R.string.keep_errors_saving else R.string.keep_errors_save_anyway,
                        ),
                    )
                }
            }
        },
    )
}

private const val SHOWN = 5
