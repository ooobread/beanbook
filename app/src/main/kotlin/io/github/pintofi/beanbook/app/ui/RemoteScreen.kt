package io.github.pintofi.beanbook.app.ui

import io.github.pintofi.beanbook.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.readableMeasureCentred
import io.github.pintofi.beanbook.core.engine.EngineStatus
import io.github.pintofi.beanbook.engine.remote.RemoteAddress
import io.github.pintofi.beanbook.engine.remote.RemoteException
import io.github.pintofi.beanbook.engine.remote.RemoteFailure
import io.github.pintofi.beanbook.engine.remote.ServerCapabilities

/**
 * What an `http://` address actually means, said plainly and before the fact.
 *
 * Cleartext is allowed because LAN and VPN hosting are real and a certificate for
 * `192.168.1.5` is not a realistic thing to ask for. Allowed is not the same as unremarkable,
 * and a warning that appears only after the ledger has been sent is not a warning. It is
 * stated in terms of what happens to the user's data, not as a security abstraction.
 */
@Composable
private fun CleartextWarning(hasPassword: Boolean) {
    val warningCd = stringResource(R.string.remote_http_warning_cd)
    Notice(
        NoticeTone.PROBLEM,
        modifier = Modifier.semantics { contentDescription = warningCd },
    ) {
        run {
            Text(stringResource(R.string.this_address_is_not_encrypted), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.remote_http_warning),
                style = MaterialTheme.typography.bodySmall,
            )
            if (hasPassword) {
                Text(
                    stringResource(R.string.remote_http_password),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** What the Remote page needs, and what Reports needs when a server is connected, handed down as one thing. */
data class RemoteUi(
    val status: EngineStatus,
    val capabilities: ServerCapabilities?,
    val savedAddress: String?,
    val savedUsername: String?,
    val pendingRetry: Boolean,
    val message: String?,
    val reports: io.github.pintofi.beanbook.app.RemoteReports?,
    val onConnect: (String, String?, CharArray?) -> Unit,
    val onDisconnect: () -> Unit,
    val onForget: () -> Unit,
    val onRetry: () -> Unit,
    val onDiscard: () -> Unit,
)

/**
 * Remote mode: point the app at your own Fava.
 *
 * Two things this screen must never do, and does not: offer a way past a certificate error,
 * and imply the app keeps a copy of a remote ledger. Remote is a viewer plus quick-add — the
 * ledger stays on the server, which is the point of self-hosting it.
 *
 * `http://` is accepted, and saying so is this screen's job: see [CleartextWarning].
 */
@Composable
fun RemoteScreen(
    status: EngineStatus,
    capabilities: ServerCapabilities?,
    savedAddress: String?,
    savedUsername: String?,
    pendingRetry: Boolean,
    onConnect: (String, String?, CharArray?) -> Unit,
    onDisconnect: () -> Unit,
    onForget: () -> Unit,
    onRetryPending: () -> Unit,
    onDiscardPending: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    var address by remember(savedAddress) { mutableStateOf(savedAddress.orEmpty()) }
    var username by remember(savedUsername) { mutableStateOf(savedUsername.orEmpty()) }
    var secret by remember { mutableStateOf("") }

    // Derived from what is in the field right now, so the warning is there while the user is
    // still deciding rather than after they have already sent a ledger over the wire.
    val cleartext = remember(address) {
        RemoteAddress.parse(address).getOrNull()?.isCleartext == true
    }

    val retryCd = stringResource(R.string.remote_retry_cd)
    val addressCd = stringResource(R.string.remote_server_address_cd)
    val usernameCd = stringResource(R.string.username)
    val passwordCd = stringResource(R.string.password)
    val connectCd = stringResource(R.string.remote_connect_cd)

    Column(modifier = modifier.verticalScroll(rememberScrollState())) {
    FolioPage(modifier = Modifier.readableMeasureCentred()) {
        Text(
            stringResource(R.string.remote_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Measure.tight),
        )

        // Where the connection stands, first: the answer people open the page for.
        when (status) {
            is EngineStatus.Starting ->
                StatusLine(
                    stringResource(R.string.remote_connecting),
                    modifier = Modifier.padding(horizontal = Measure.indent),
                )
            is EngineStatus.Serving -> {
                val connected: @Composable () -> Unit = {
                    Text(
                        capabilities?.localized() ?: stringResource(R.string.remote_connected_plain),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(R.string.remote_reports_from_server),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (savedAddress != null) AddressHero(savedAddress) { connected() } else PageHero { connected() }
            }
            is EngineStatus.Failed ->
                Notice(NoticeTone.PROBLEM) {
                    Text(
                        status.localizedMessage(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            EngineStatus.Stopped -> Unit
        }
        message?.takeIf { status !is EngineStatus.Failed }?.let {
            StatusLine(
                it, modifier = Modifier.padding(horizontal = Measure.indent),
                onDismissError = rememberClear { a -> a.remoteState.clearMessage() },
            )
        }

        if (pendingRetry) {
            Notice(NoticeTone.PROBLEM) {
                run {
                    Text(
                        stringResource(R.string.an_entry_may_not_have_got_through),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.remote_retry_safe),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onRetryPending,
                            modifier = Modifier.semantics { contentDescription = retryCd },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(R.string.try_again)) }
                        TonalButton(
                            onClick = onDiscardPending,
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(R.string.discard_it)) }
                    }
                }
            }
        }

        FolioHeading(stringResource(R.string.remote_server_heading))
        FolioGroup {
            item {
                FolioBody {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text(stringResource(R.string.address)) },
                        placeholder = { Text(stringResource(R.string.https_fava_example_com)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = addressCd },
                    )
                    if (cleartext) {
                        CleartextWarning(hasPassword = secret.isNotEmpty())
                    }
                }
            }
        }
        FolioNote(stringResource(R.string.remote_https_note))

        FolioHeading(stringResource(R.string.remote_login_heading))
        FolioGroup {
            item {
                FolioBody {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.username_optional)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = usernameCd },
                        placeholder = { Text(stringResource(R.string.hint_username)) },
                    )
                    PasswordField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = stringResource(R.string.password_optional),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = passwordCd },
                    )
                }
            }
        }
        FolioNote(stringResource(R.string.remote_login_note))

        Button(
            onClick = {
                val typed = secret.toCharArray()
                onConnect(address.trim(), username.trim().ifBlank { null }, typed.takeIf { it.isNotEmpty() })
                secret = ""
            },
            enabled = address.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .semantics { contentDescription = connectCd },
            shapes = ButtonDefaults.shapes(),
        ) {
            Text(
                stringResource(
                    if (status is EngineStatus.Serving) R.string.remote_reconnect else R.string.remote_connect,
                ),
            )
        }

        if (savedAddress != null) {
            FolioGroup {
                item {
                    FolioRow(
                        title = stringResource(R.string.disconnect),
                        detail = stringResource(R.string.remote_disconnect_detail),
                        icon = Icons.Outlined.LinkOff,
                        onClick = onDisconnect,
                    )
                }
                item {
                    FolioRow(
                        title = stringResource(R.string.forget_this_server),
                        detail = stringResource(R.string.remote_forget_detail),
                        icon = Icons.Outlined.Delete,
                        tone = FolioTone.PROBLEM,
                        onClick = onForget,
                        describe = stringResource(R.string.remote_forget_cd),
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun ServerCapabilities.localized(): String = buildList {
    add(stringResource(R.string.remote_connected_to, slug))
    favaVersion?.let { add(stringResource(R.string.remote_version_fava, it)) }
    beancountVersion?.let { add(stringResource(R.string.remote_version_beancount, it)) }
    if (favaVersion == null) add(stringResource(R.string.remote_version_unknown))
}.joinToString(" · ")

@Composable
private fun EngineStatus.Failed.localizedMessage(): String {
    val remote = (cause as? RemoteException)?.failure
    if (remote != null) {
        return when (remote) {
            is RemoteFailure.CertificateRejected -> stringResource(R.string.remote_err_cert)
            is RemoteFailure.Unreachable -> stringResource(R.string.remote_err_unreachable)
            is RemoteFailure.Unauthorised -> stringResource(R.string.remote_err_unauthorised, remote.status)
            is RemoteFailure.Rejected -> stringResource(R.string.remote_err_rejected, remote.status)
            is RemoteFailure.Unexpected -> {
                val detail = when (remote.detail) {
                    "not connected to a server yet" -> stringResource(R.string.remote_err_not_connected_detail)
                    "the server's answer was too large" -> stringResource(R.string.remote_err_answer_too_large)
                    else -> remote.detail
                }
                stringResource(R.string.remote_err_unexpected, detail)
            }
        }
    }
    val prefix = "Something went wrong talking to the server: "
    return if (message.startsWith(prefix)) {
        val detail = message.removePrefix(prefix).removeSuffix(".")
        stringResource(R.string.remote_err_unexpected, detail)
    } else {
        message
    }
}
