package io.github.pintofi.beanbook.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFolderUpload
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Output
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.clearFocusOnBlankTap
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.readableMeasureCentred
import io.github.pintofi.beanbook.core.data.ProjectRename
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DriveFolderUpload
import androidx.compose.material.icons.outlined.FolderZip
import io.github.pintofi.beanbook.core.data.ProjectSummary
import io.github.pintofi.beanbook.core.data.TrashedProject

/** The trash as the project list needs it: what is in it, and what can be done to it. */
class ProjectTrash(
    val items: List<TrashedProject> = emptyList(),
    val onRestore: (String) -> Unit = {},
    val onDeleteForever: (String) -> Unit = {},
    val onEmpty: () -> Unit = {},
)

/** The trash wired to [ProjectsState]; [onRestored] is told the id of a project that came back. */
fun io.github.pintofi.beanbook.app.engine.ProjectsState.trashUi(
    items: List<TrashedProject>,
    onRestored: (String) -> Unit = {},
) = ProjectTrash(
    items = items,
    onRestore = { folder -> restore(folder, onRestored) },
    onDeleteForever = { folder -> deleteForever(folder) },
    onEmpty = { emptyTrash() },
)

/**
 * The project list. Shows enough to recognise a ledger without opening it, and never waits
 * on the engine to draw.
 *
 * Folios, in the order a person needs them: the projects there are, a new
 * one, one brought in from elsewhere, and what can be done with the open one. "New project" has
 * a heading of its own: the field used to sit under "The open project" and read as part of it
 * (device audit 2026-10-10).
 */
@Composable
fun ProjectPickerScreen(
    projects: List<ProjectSummary>,
    activeId: String?,
    onOpen: (String) -> Unit,
    onCreateNew: (String) -> Unit,
    onOpenFolder: () -> Unit,
    onOpenArchive: () -> Unit,
    onImportGitHub: () -> Unit = {},
    onExport: () -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
    onRename: (String, String) -> Unit = { _, _ -> },
    busyMessage: String? = null,
    trash: ProjectTrash = ProjectTrash(),
) {
    var pendingDelete by remember { mutableStateOf<ProjectSummary?>(null) }
    var pendingRename by remember { mutableStateOf<ProjectSummary?>(null) }
    var newTitle by remember { mutableStateOf("") }

    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        FolioPage(modifier = Modifier.readableMeasureCentred()) {
            busyMessage?.let { StatusLine(it, modifier = Modifier.padding(horizontal = Measure.indent)) }

            FolioHeading(stringResource(R.string.projects_your_ledgers))
            // Rename, export and delete are the rare choices, so they are in a menu; deleting asks first.
            val menu: @Composable (ProjectSummary) -> Unit = { project ->
                LedgerMenu(
                    project,
                    onRename = { pendingRename = project },
                    onExport = onExport.takeIf { project.id == activeId },
                    onDelete = { pendingDelete = project },
                )
            }
            projects.firstOrNull { it.id == activeId }?.let { OpenLedgerHero(it, onOpen) { menu(it) } }
            FolioGroup {
                projects.filter { it.id != activeId }.forEach { project ->
                    item {
                        val summary = localizedFilesSummary(project.fileCount, project.totalBytes)
                        FolioRow(
                            title = project.title,
                            detail = summary,
                            icon = Icons.Outlined.Folder,
                            onClick = { onOpen(project.id) },
                            describe = stringResource(R.string.projects_open_cd, project.title, summary),
                        ) { menu(project) }
                    }
                }
            }

            FolioHeading(stringResource(R.string.projects_new_ledger))
            FolioGroup {
                item {
                    val setupNewCd = stringResource(R.string.projects_setup_new_cd)
                    FolioBody {
                        OutlinedTextField(
                            value = newTitle,
                            onValueChange = { newTitle = it },
                            label = { Text(stringResource(R.string.name)) },
                            placeholder = { Text(stringResource(R.string.household)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { onCreateNew(newTitle); newTitle = "" },
                            enabled = newTitle.isNotBlank(),
                            modifier = Modifier.semantics { contentDescription = setupNewCd },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(R.string.set_it_up)) }
                    }
                }
            }
            FolioNote(stringResource(R.string.projects_new_ledger_note))

            FolioHeading(stringResource(R.string.projects_bring_one_in))
            FolioGroup {
                item {
                    FolioRow(
                        title = stringResource(R.string.select_your_beancount_file),
                        detail = stringResource(R.string.import_row_detail),
                        icon = Icons.Outlined.DriveFolderUpload,
                        onClick = onOpenFolder,
                        opens = true,
                    )
                }
                item {
                    FolioRow(
                        title = stringResource(R.string.restore_a_backup_bcaz),
                        detail = stringResource(R.string.projects_backup_detail),
                        icon = Icons.Outlined.FolderZip,
                        onClick = onOpenArchive,
                        opens = true,
                    )
                }
                item {
                    FolioRow(
                        title = stringResource(R.string.github_import_row_title),
                        detail = stringResource(R.string.github_import_row_detail),
                        icon = Icons.Outlined.CloudSync,
                        onClick = onImportGitHub,
                        opens = true,
                    )
                }
            }

            TrashSection(trash)
        }
    }


    pendingRename?.let { project ->
        RenameDialog(
            project = project,
            onRename = { title ->
                onRename(project.id, title)
                pendingRename = null
            },
            onDismiss = { pendingRename = null },
        )
    }

    // Invariant 7: a destructive action names its exact scope, and this one is reversible —
    // the files move to the trash rather than being deleted.
    pendingDelete?.let { project ->
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { pendingDelete = null },
            icon = {
                Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text(stringResource(R.string.projects_delete_title, project.title)) },
            text = {
                Text(pluralStringResource(R.plurals.ledger_trash_body, project.fileCount, project.fileCount))
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = {
                        onDelete(project.id)
                        pendingDelete = null
                    },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.move_to_trash)) }
            },
            dismissButton = {
                TonalButton(
                    onClick = { pendingDelete = null },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.keep_it)) }
            },
        )
    }
}

/** The open ledger as the page's subject, with its menu. */
@Composable
private fun OpenLedgerHero(project: ProjectSummary, onOpen: (String) -> Unit, menu: @Composable () -> Unit) {
    PageHero {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button) { onOpen(project.id) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Open ${project.title}, ${project.describe()}. This is the open ledger"
                    }
                    // Inside the rounded clip, or its corners cut into the first and last letters.
                    .padding(horizontal = Measure.snug, vertical = Measure.tight),
            ) {
                Text(stringResource(R.string.ledger_open_now), style = MaterialTheme.typography.labelLarge)
                HeroWords(project.title, project.describe())
            }
            menu()
        }
    }
}

/** What can be done to a ledger besides opening it. [onExport] is null for one that is not open. */
@Composable
private fun LedgerMenu(
    project: ProjectSummary,
    onRename: () -> Unit,
    onExport: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    OverflowMenu(
        stringResource(R.string.files_actions_for, project.title),
        listOfNotNull(
            MenuAction(
                stringResource(R.string.rename), "Rename ${project.title}", Icons.Outlined.Edit, onClick = onRename,
            ),
            onExport?.let {
                MenuAction(
                    stringResource(R.string.export_a_copy),
                    stringResource(R.string.export_a_copy_describe),
                    Icons.Outlined.Output,
                    onClick = it,
                )
            },
            MenuAction(
                stringResource(R.string.delete), "Delete ${project.title}", Icons.Outlined.Delete,
                removes = true, onClick = onDelete,
            ),
        ),
    )
}

/** Asks for a project's new name. The folder, the id and everything keyed by them stay as they are. */
@Composable
private fun RenameDialog(project: ProjectSummary, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var title by remember(project.id) { mutableStateOf(project.title) }
    val problem = when {
        title.isBlank() -> stringResource(R.string.rename_problem_empty)
        title.any { it == '\n' || it == '\r' || it == '\u0000' } ->
            stringResource(R.string.rename_problem_multiline)
        title.trim().length > ProjectRename.MAX_TITLE_LENGTH ->
            stringResource(R.string.rename_problem_too_long, ProjectRename.MAX_TITLE_LENGTH)
        else -> null
    }
    AlertDialog(
        modifier = Modifier.clearFocusOnBlankTap(),
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
        title = { Text(stringResource(R.string.projects_rename_title, project.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Measure.gap)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    isError = problem != null && title.isNotEmpty(),
                    supportingText = { problem?.takeIf { title.isNotEmpty() }?.let { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.hint_ledger_name)) },
                )
                Text(
                    stringResource(R.string.projects_rename_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onRename(title) }, enabled = problem == null,
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.rename)) }
        },
        dismissButton = { TonalButton(
            onClick = onDismiss,
            shapes = ButtonDefaults.shapes(),
        ) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * What the app does, before asking for anything: one line on what it runs, then what it is
 * good for. Each row is something the app provably does, so none of it is a claim a person
 * could later find untrue.
 *
 * No illustrations and no screenshots of itself. The audience keeps books in a text editor;
 * a carousel of stock imagery would be the wrong register.
 */
@Composable
internal fun WhatThisIs() {
    Column(verticalArrangement = Arrangement.spacedBy(Measure.gap)) {
        Text(stringResource(R.string.welcome_subhead), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.welcome_lead),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    // Facts hung off one rule, separated by hairlines: the same page the app uses for
    // everything it states, so the first screen already teaches the second.
    RuledColumn {
        Highlight(stringResource(R.string.welcome_glance), stringResource(R.string.welcome_glance_detail))
        LedgerHairline()
        Highlight(stringResource(R.string.welcome_work), stringResource(R.string.welcome_work_detail))
        LedgerHairline()
        Highlight(stringResource(R.string.welcome_text), stringResource(R.string.welcome_text_detail))
        LedgerHairline()
        Highlight(stringResource(R.string.welcome_documents), stringResource(R.string.welcome_documents_detail))
        LedgerHairline()
        Highlight(stringResource(R.string.welcome_fava), stringResource(R.string.welcome_fava_detail))
        LedgerHairline()
        Highlight(stringResource(R.string.welcome_servers), stringResource(R.string.welcome_servers_detail))
    }
}

/** One capability: a claim, and the detail under it. */
@Composable
internal fun Highlight(title: String, detail: String) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Measure.tight),
        // One description for the pair. Read separately a screen reader announces a heading
        // and then an orphaned sentence.
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Measure.gap)
            .semantics(mergeDescendants = true) { contentDescription = "$title. $detail" },
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun localizedFilesSummary(fileCount: Int, totalBytes: Long): String =
    pluralStringResource(R.plurals.projects_files_summary, fileCount, fileCount, describeBytes(totalBytes))

private fun describeBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "${bytes / 1000} KB"
    else -> "$bytes B"
}

private fun trashedOn(millis: Long): String =
    java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()

/**
 * Deleted projects: put one back, delete one for good, or empty the lot. Shown on the project
 * list and, when there are no projects at all, on the Add a ledger page, so that deleting the
 * only project is never a one-way door. Draws nothing when the trash is empty.
 */
@Composable
internal fun TrashSection(trash: ProjectTrash) {
    var pendingForever by remember { mutableStateOf<TrashedProject?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    if (trash.items.isNotEmpty()) {
        val total = trash.items.sumOf { it.totalBytes }
        val totalBytesText = describeBytes(total)
        FolioHeading(stringResource(R.string.projects_trash_heading))
        FolioGroup {
            trash.items.forEach { item ->
                item {
                    val summary = localizedFilesSummary(item.fileCount, item.totalBytes)
                    val deleteForeverCd = stringResource(R.string.projects_delete_forever_cd, item.title)
                    FolioRow(
                        title = item.title,
                        // A no-break space before the unit: when the line has to wrap, "799 B" moves down whole.
                        detail = stringResource(
                            R.string.projects_trashed_detail,
                            trashedOn(item.trashedAt),
                            summary,
                        ).replace(Regex(" (B|KB|MB)$"), "\u00a0$1"),
                        icon = Icons.Outlined.Folder,
                        onClick = { trash.onRestore(item.folder) },
                        describe = stringResource(R.string.projects_restore_cd, item.title, summary),
                    ) {
                        IconButton(
                            onClick = { pendingForever = item },
                            modifier = Modifier.semantics {
                                contentDescription = deleteForeverCd
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            item {
                FolioRow(
                    title = stringResource(R.string.empty_the_trash),
                    detail = pluralStringResource(
                        R.plurals.projects_trash_count_detail,
                        trash.items.size,
                        trash.items.size,
                        totalBytesText,
                    ),
                    icon = Icons.Outlined.Delete,
                    tone = FolioTone.PLAIN,
                    onClick = { confirmEmpty = true },
                    describe = stringResource(R.string.projects_empty_trash_cd, trash.items.size, totalBytesText),
                )
            }
        }
        FolioNote(stringResource(R.string.projects_trash_note))
    }

    pendingForever?.let { item ->
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { pendingForever = null },
            title = { Text(stringResource(R.string.projects_delete_forever_title, item.title)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.ledger_delete_body,
                        item.fileCount,
                        item.fileCount,
                        describeBytes(item.totalBytes),
                    ),
                )
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = { trash.onDeleteForever(item.folder); pendingForever = null },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.delete_for_good)) }
            },
            dismissButton = { TonalButton(
                onClick = { pendingForever = null },
                shapes = ButtonDefaults.shapes(),
            ) { Text(
                stringResource(R.string.keep_it),
            ) } },
        )
    }

    if (confirmEmpty) {
        val names = trash.items.joinToString(", ") { "\"${it.title}\"" }
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { confirmEmpty = false },
            title = { Text(stringResource(R.string.empty_the_trash_2)) },
            text = {
                val files = trash.items.sumOf { it.fileCount }
                Text(
                    pluralStringResource(
                        R.plurals.trash_empty_body,
                        files,
                        names,
                        files,
                        describeBytes(trash.items.sumOf { it.totalBytes }),
                    ),
                )
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = { trash.onEmpty(); confirmEmpty = false },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.empty_the_trash)) }
            },
            dismissButton = { TonalButton(
                onClick = { confirmEmpty = false },
                shapes = ButtonDefaults.shapes(),
            ) { Text(
                stringResource(R.string.keep_them),
            ) } },
        )
    }
}
