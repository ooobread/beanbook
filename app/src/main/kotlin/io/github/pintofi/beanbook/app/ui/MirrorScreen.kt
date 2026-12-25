package io.github.pintofi.beanbook.app.ui

import io.github.pintofi.beanbook.app.R

import androidx.annotation.StringRes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.mirror.MirrorHistoryEntry
import io.github.pintofi.beanbook.app.mirror.MirrorStatus
import io.github.pintofi.beanbook.app.ui.theme.BeancountTheme
import io.github.pintofi.beanbook.app.ui.theme.LedgerType
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.readableMeasureCentred
import io.github.pintofi.beanbook.core.data.MirrorAction

/**
 * What the Mirror page and Home's conflict count need, handed down as one thing: the state, and what each button
 * does. Built in [io.github.pintofi.beanbook.app.MainActivity], where the mirror lives.
 */
data class MirrorUi(
    val enabled: Boolean,
    val folder: String?,
    val conflicts: List<MirrorAction.Conflict>,
    val status: MirrorStatus,
    val message: String?,
    val onChooseFolder: () -> Unit,
    val onEnabledChanged: (Boolean) -> Unit,
    val onSyncNow: () -> Unit,
    val onKeepMine: (String) -> Unit,
    val onKeepTheirs: (String) -> Unit,
)

/**
 * Auto-mirror (docs/storage-and-backup.md §6).
 *
 * The screen exists mostly to make conflicts unmissable and their resolution deliberate.
 * Everything else — a file changed here, a file changed there — happens without asking,
 * because there is only one sensible answer. When there is more than one, the app stops.
 */
@Composable
fun MirrorScreen(
    enabled: Boolean,
    folder: String?,
    status: MirrorStatus,
    conflicts: List<MirrorAction.Conflict>,
    onChooseFolder: () -> Unit,
    onEnabledChanged: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onKeepMine: (String) -> Unit,
    onKeepTheirs: (String) -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    val folderName = folder?.let { localizedFolder(it) }
    val mirrorNowCd = stringResource(R.string.mirror_now)
    Column(modifier = modifier.verticalScroll(rememberScrollState())) {
        FolioPage(modifier = Modifier.readableMeasureCentred()) {
            // The state first, before any control. A screen whose top half is settings cannot
            // answer the question people open it to ask -- is my folder current right now -- and
            // the answer used to exist only as a message left over from the last pass.
            MirrorStatusCard(status)

            FolioHeading(stringResource(R.string.mirror_to_folder_heading))
            // The folder first, then what to do about it. The switch cannot be turned on without
            // a folder, so offering it above the folder was offering a dead control.
            FolioGroup {
                item {
                    FolioRow(
                        // The folder by its name, not by Android's handle for it (device audit
                        // 2026-10-10: the raw content:// grant was printed here). The whole row
                        // chooses or changes it: a button beside the words squeezed them into a
                        // column four lines tall on a phone.
                        title = folderName ?: stringResource(R.string.choose_a_folder),
                        detail = stringResource(
                            if (folder == null) {
                                R.string.mirror_folder_empty_detail
                            } else {
                                R.string.mirror_folder_set_detail
                            },
                        ),
                        icon = Icons.Outlined.Folder,
                        tone = if (folder == null) FolioTone.PLAIN else FolioTone.ACCENT,
                        onClick = onChooseFolder,
                        opens = true,
                        describe = if (folderName == null) {
                            stringResource(R.string.mirror_folder_choose_cd)
                        } else {
                            stringResource(R.string.mirror_folder_change_cd, folderName)
                        },
                    )
                }
                item {
                    FolioSwitchRow(
                        title = stringResource(R.string.mirror_after_every_change),
                        checked = enabled,
                        onCheckedChange = onEnabledChanged,
                        enabled = folder != null,
                        detail = stringResource(
                            if (folder == null) R.string.choose_folder_first else R.string.mirror_after_change_detail,
                        ),
                        icon = Icons.Outlined.Sync,
                        describe = stringResource(R.string.mirror_after_every_change),
                    )
                }
            }
            FolioNote(stringResource(R.string.mirror_note))

            Button(
                onClick = onSyncNow,
                enabled = folder != null && !status.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .semantics { contentDescription = mirrorNowCd },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.mirror_now)) }

            message?.let {
                StatusLine(
                    it, modifier = Modifier.padding(horizontal = Measure.indent),
                    onDismissError = rememberClear { a -> a.mirror.clearMessage() },
                )
            }

            if (conflicts.isNotEmpty()) {
                // One summary, then one compact row per file (device audit 2026-10-10: four loud
                // red cards stacked). The status card above already says how many, so the
                // heading names the task rather than saying the count a second time.
                FolioHeading(pluralStringResource(R.plurals.mirror_decide_heading, conflicts.size))
                FolioGroup {
                    conflicts.forEach { conflict ->
                        item { ConflictRow(conflict, onKeepMine, onKeepTheirs) }
                    }
                }
                FolioNote(stringResource(R.string.mirror_conflict_note))
            }

            MirrorRecentActivity()
        }
    }
}

/** The last ten things the mirror did, newest first. */
@Composable
private fun MirrorRecentActivity() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
        as io.github.pintofi.beanbook.app.BeancountApplication
    val history by app.mirror.history.collectAsState()
    FolioHeading(stringResource(R.string.mirror_recent_activity))
    if (history.isEmpty()) {
        FolioNote(stringResource(R.string.mirror_recent_empty))
        return
    }
    val timePattern = stringResource(R.string.mirror_history_time_format)
    val format = androidx.compose.runtime.remember(timePattern) {
        java.text.SimpleDateFormat(timePattern, java.util.Locale.getDefault())
    }
    FolioGroup {
        history.forEach { entry ->
            item {
                val kindLabel = stringResource(entry.kind.labelRes())
                FolioRow(
                    title = entry.detail,
                    detail = "$kindLabel · ${format.format(java.util.Date(entry.atEpochMs))}",
                    tone = if (entry.kind == MirrorHistoryEntry.Kind.FAILED) {
                        FolioTone.ATTENTION
                    } else {
                        FolioTone.PLAIN
                    },
                    describe = stringResource(R.string.mirror_history_cd, kindLabel, entry.detail),
                )
            }
        }
    }
}

@StringRes
private fun MirrorHistoryEntry.Kind.labelRes(): Int = when (this) {
    MirrorHistoryEntry.Kind.SENT -> R.string.mirror_history_sent
    MirrorHistoryEntry.Kind.BROUGHT_IN -> R.string.mirror_history_brought_in
    MirrorHistoryEntry.Kind.REMOVED -> R.string.mirror_history_removed
    MirrorHistoryEntry.Kind.CONFLICT -> R.string.mirror_history_conflict
    MirrorHistoryEntry.Kind.FAILED -> R.string.mirror_history_failed
}

/** One file both sides changed: where it is, what differs, and the two ways to settle it. */
@Composable
private fun ConflictRow(
    conflict: MirrorAction.Conflict,
    onKeepMine: (String) -> Unit,
    onKeepTheirs: (String) -> Unit,
) {
    val keepMineCd = stringResource(R.string.mirror_keep_mine_cd, conflict.path)
    val keepTheirsCd = stringResource(R.string.mirror_keep_theirs_cd, conflict.path)
    FolioBody {
        Row(verticalAlignment = Alignment.Top) {
            StampMark(LedgerMark.ATTENTION, modifier = Modifier.padding(top = 2.dp, end = Measure.gap))
            Column(verticalArrangement = Arrangement.spacedBy(Measure.tight)) {
                Text(conflict.path, style = LedgerType.small)
                Text(
                    conflict.localized(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Outlined, not text: these two decide which copy of a file survives, and a decision
        // that destructive must look like a control rather than a caption.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Measure.snug),
            verticalArrangement = Arrangement.spacedBy(Measure.tight),
        ) {
            TonalButton(
                onClick = { onKeepMine(conflict.path) },
                modifier = Modifier.semantics { contentDescription = keepMineCd },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(keepMineLabelRes(conflict.kind))) }
            TonalButton(
                onClick = { onKeepTheirs(conflict.path) },
                modifier = Modifier.semantics { contentDescription = keepTheirsCd },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(keepTheirsLabelRes(conflict.kind))) }
        }
    }
}

@Composable
private fun MirrorAction.Conflict.localized(): String = when (kind) {
    MirrorAction.Conflict.Kind.BOTH_CHANGED ->
        stringResource(R.string.mirror_conflict_both_changed, path)
    MirrorAction.Conflict.Kind.DELETED_HERE_CHANGED_THERE ->
        stringResource(R.string.mirror_conflict_deleted_here, path)
    MirrorAction.Conflict.Kind.CHANGED_HERE_DELETED_THERE ->
        stringResource(R.string.mirror_conflict_deleted_there_changed_here, path)
    MirrorAction.Conflict.Kind.DELETED_THERE ->
        stringResource(R.string.mirror_conflict_deleted_there, path)
}

/** What the first choice does, in words: a file deleted in the folder is put back there. */
@StringRes
private fun keepMineLabelRes(kind: MirrorAction.Conflict.Kind): Int = when (kind) {
    MirrorAction.Conflict.Kind.DELETED_THERE, MirrorAction.Conflict.Kind.CHANGED_HERE_DELETED_THERE ->
        R.string.mirror_action_put_back
    MirrorAction.Conflict.Kind.DELETED_HERE_CHANGED_THERE -> R.string.mirror_action_delete_there
    MirrorAction.Conflict.Kind.BOTH_CHANGED -> R.string.mirror_action_keep_device
}

/** What the second choice does, in words: a file deleted in the folder is deleted here too. */
@StringRes
private fun keepTheirsLabelRes(kind: MirrorAction.Conflict.Kind): Int = when (kind) {
    MirrorAction.Conflict.Kind.DELETED_THERE, MirrorAction.Conflict.Kind.CHANGED_HERE_DELETED_THERE ->
        R.string.mirror_action_delete_here
    MirrorAction.Conflict.Kind.DELETED_HERE_CHANGED_THERE -> R.string.mirror_action_bring_back
    MirrorAction.Conflict.Kind.BOTH_CHANGED -> R.string.mirror_action_keep_folder
}

/**
 * One card that always says what mirroring is doing.
 *
 * A progress bar only while a pass is running, and a determinate one wherever there is a
 * count: a spinner that never fills says "something is happening" for as long as it is on
 * screen, which is indistinguishable from stuck.
 */
@Composable
private fun MirrorStatusCard(status: MirrorStatus) {
    val headline = when (status) {
        MirrorStatus.Off -> stringResource(R.string.mirror_status_off)
        is MirrorStatus.Manual -> stringResource(R.string.mirror_status_manual)
        is MirrorStatus.Watching -> stringResource(R.string.mirror_status_watching)
        MirrorStatus.Comparing -> stringResource(R.string.mirror_status_comparing)
        is MirrorStatus.Copying -> stringResource(R.string.mirror_status_copying, status.done, status.total)
        is MirrorStatus.NeedsDecision ->
            pluralStringResource(R.plurals.mirror_status_needs_decision, status.count, status.count)
        is MirrorStatus.Failed -> stringResource(R.string.mirror_status_failed)
    }
    val detail = when (status) {
        MirrorStatus.Off -> stringResource(R.string.mirror_detail_off)
        is MirrorStatus.Manual ->
            stringResource(R.string.mirror_detail_manual, lastPass(status.lastPassAtEpochMs))
        is MirrorStatus.Watching -> lastPass(status.lastPassAtEpochMs)
        MirrorStatus.Comparing -> stringResource(R.string.mirror_detail_comparing)
        is MirrorStatus.Copying -> stringResource(R.string.mirror_detail_copying)
        is MirrorStatus.NeedsDecision -> stringResource(R.string.mirror_detail_needs_decision)
        is MirrorStatus.Failed -> stringResource(R.string.mirror_detail_failed, status.reason)
    }
    val tone = when (status) {
        is MirrorStatus.NeedsDecision -> FolioTone.ATTENTION
        is MirrorStatus.Failed -> FolioTone.PROBLEM
        else -> FolioTone.ACCENT
    }
    val statusCd = stringResource(R.string.mirror_status_cd, headline, detail)

    PageHero(
        modifier = Modifier.semantics { contentDescription = statusCd },
        tone = tone,
    ) {
        // A pass changes what this says several times in a few seconds -- comparing, copying
        // 3 of 40, done -- and text that is replaced between frames reads as flicker. The
        // words dissolve into each other instead.
        io.github.pintofi.beanbook.app.ui.LedgerContent(
            targetState = headline to detail,
            label = stringResource(R.string.mirrorstatus),
            move = { _, _ -> io.github.pintofi.beanbook.app.ui.Move.none },
        ) { (shownHeadline, shownDetail) -> HeroWords(shownHeadline, shownDetail) }
        // A rule filling, in the app's own measure: a pass that is counting files fills it
        // by count, and one that is still comparing draws it without a figure to fill to.
        when (status) {
            is MirrorStatus.Copying -> LedgerProgressRule(
                progress = {
                    if (status.total <= 0) 0f else status.done.toFloat() / status.total
                },
                colour = LocalContentColor.current,
            )

            // Still, with animations off (LedgerProgressRule).
            MirrorStatus.Comparing -> LedgerProgressRule(colour = LocalContentColor.current)

            else -> Unit
        }
    }
}

/** "Last mirrored 4 minutes ago", in the words a person would use. */
@Composable
private fun lastPass(atEpochMs: Long?): String {
    if (atEpochMs == null) return stringResource(R.string.mirror_last_never)
    val minutes = (System.currentTimeMillis() - atEpochMs) / 60_000
    return when {
        minutes < 1L -> stringResource(R.string.mirror_last_moment)
        minutes < 60L ->
            pluralStringResource(R.plurals.mirror_last_minutes, minutes.toInt(), minutes)
        minutes < 24L * 60L -> {
            val hours = minutes / 60L
            pluralStringResource(R.plurals.mirror_last_hours, hours.toInt(), hours)
        }
        else -> {
            val days = minutes / (24L * 60L)
            pluralStringResource(R.plurals.mirror_last_days, days.toInt(), days)
        }
    }
}
