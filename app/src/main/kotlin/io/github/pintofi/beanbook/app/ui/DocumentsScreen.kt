package io.github.pintofi.beanbook.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.clearFocusOnBlankTap
import io.github.pintofi.beanbook.app.ui.theme.LedgerType
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.core.data.DocumentStore
import io.github.pintofi.beanbook.core.domain.BeancountText
import io.github.pintofi.beanbook.core.domain.DocumentRemoval
import io.github.pintofi.beanbook.core.domain.DocumentRow
import io.github.pintofi.beanbook.core.domain.DocumentStatus
import io.github.pintofi.beanbook.core.domain.LedgerVocabulary
import java.io.File

/** The two jobs the documents screen does, kept apart so neither is in the other's way. */
enum class DocumentsMode(val label: String) {
    ADD("Add"),
    ORGANIZE("Organize"),
}

@Composable
private fun DocumentsMode.localizedLabel(): String = stringResource(
    when (this) {
        DocumentsMode.ADD -> R.string.docs_tab_add
        DocumentsMode.ORGANIZE -> R.string.docs_tab_organize
    },
)

@Composable
private fun DocumentRow.localizedSummary(): String = when {
    status == DocumentStatus.MISSING -> stringResource(R.string.docs_status_missing, account.orEmpty())
    status == DocumentStatus.FILED && !filedByFolder -> stringResource(R.string.docs_status_filed, account.orEmpty())
    attachedTo.isNotEmpty() -> stringResource(R.string.docs_status_attached, attachedTo.joinToString("; "))
    status == DocumentStatus.FILED -> stringResource(R.string.docs_status_folder_only, account.orEmpty())
    else -> stringResource(R.string.docs_status_unfiled)
}

/**
 * Attach a document: photograph the pages, put them in order, and file them against an
 * account.
 *
 * The camera is only bound while this screen is on top, and it is released the moment it
 * goes away — a finance app holding the camera open in the background would be indefensible,
 * whatever the reason.
 */
@Composable
fun DocumentsScreen(
    /**
     * The camera, the captured pages and the page controls, as one thing.
     *
     * These used to be six separate parameters here *and* a [DocumentCaptureHandle] beside
     * them, because the handle was added for transaction entry and this screen was not moved
     * over. Two ways to say the same thing, threaded side by side through three composables.
     */
    capture: DocumentCaptureHandle,
    documents: List<DocumentRow>,
    vocabulary: LedgerVocabulary,
    onSave: (account: String, label: String?) -> Unit,
    onDiscard: () -> Unit,
    onRefile: (String, String, String?) -> Unit,
    onUnlink: (String, String?) -> Unit,
    onDeleteFile: (String) -> Unit,
    onShare: (String) -> Unit,
    /** The document on disk, so it can be read here rather than handed to another app. */
    fileForDocument: ((String) -> java.io.File)? = null,
    modifier: Modifier = Modifier,
    message: String? = null,
    /**
     * Whether the camera may be used. Hoisted rather than read from the context inside, so
     * the screen can be rendered — and its accessibility checked — without a camera.
     */
    hasCamera: Boolean = rememberCameraPermission(),
    /** What this ledger calls its five trees, for the account this screen pre-selects. */
    names: io.github.pintofi.beanbook.core.domain.AccountNames =
        io.github.pintofi.beanbook.core.domain.AccountNames.DEFAULT,
    /**
     * The tab, when the caller keeps it. Home's card for a document that is not linked sends
     * people to Organize, where it is fixed, and a request that the screen consumes once is lost
     * whenever the screen is composed more than once on the way in. Held by the caller, the tab is
     * simply what it was set to. Null leaves the screen to remember it itself.
     */
    mode: DocumentsMode? = null,
    onModeChange: (DocumentsMode) -> Unit = {},
    /** Documents deleted in the last month, to put back or delete for good. */
    trash: DocumentTrash = DocumentTrash(),
) {
    var account by remember {
        mutableStateOf(
            vocabulary.accounts.firstOrNull { it.startsWith(names.expenses) }.orEmpty(),
        )
    }
    // What to call it. Optional: the name only changes how a folder of documents
    // reads, and a document with no name is filed exactly as it always was.
    var label by rememberSaveable { mutableStateOf("") }
    var granted by remember(hasCamera) { mutableStateOf(hasCamera) }
    var pendingRemoval by remember { mutableStateOf<Pair<DocumentRow, DocumentRemoval>?>(null) }
    var ownMode by rememberSaveable { mutableStateOf(DocumentsMode.ADD) }
    val shownMode = mode ?: ownMode
    fun showMode(next: DocumentsMode) {
        ownMode = next
        onModeChange(next)
    }
    var refiling by remember { mutableStateOf<DocumentRow?>(null) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    var cropping by remember { mutableStateOf<Int?>(null) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var editingPages by remember { mutableStateOf<Int?>(null) }

    val askForCamera = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted = it }
    // A file the person already has -- an emailed invoice, a saved PDF -- filed as it is,
    // the way the entry form also offers. The picker needs no permission.
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) capture.onAttachFile(uri)
    }
    val attachedFiles by capture.attachedFiles.collectAsState()
    val hasDocuments = !capture.pages.isEmpty || attachedFiles.isNotEmpty()
    // Back to how the page opened once what was being filed is gone -- filed, or discarded -- so
    // the next document does not start with the last one's account and name already in the boxes.
    androidx.compose.runtime.LaunchedEffect(hasDocuments) {
        if (!hasDocuments) {
            label = ""
            account = vocabulary.accounts.firstOrNull { it.startsWith(names.expenses) }.orEmpty()
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Measure.gutter)
            .padding(top = Measure.gap, bottom = Measure.section),
        verticalArrangement = Arrangement.spacedBy(Measure.gap),
    ) {
        // Two jobs, kept apart. Beyond being what the user asked for, it is what keeps the
        // camera unbound while somebody is only tidying up: CameraPane below is reached only
        // in ADD, so ORGANIZE never opens the device.
        ConnectedChoiceRow(
            options = DocumentsMode.entries,
            selected = shownMode,
            onSelect = { showMode(it) },
            label = { it.localizedLabel() },
            // Two choices with the colour to tell them apart; a tick would break "Organize" at large text.
        )

        if (shownMode == DocumentsMode.ADD) {
        Text(stringResource(R.string.attach_a_document), style = MaterialTheme.typography.titleMedium)

        val attachFile = { pickFile.launch(arrayOf("application/pdf", "image/*")) }
        if (!granted) {
            // Asked for at the moment it is needed, with the reason, rather than at first
            // launch: nothing else in this app needs the camera.
            Text(
                stringResource(R.string.camera_note),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = { askForCamera.launch(Manifest.permission.CAMERA) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.allow_the_camera))
            }
            // In the open here, not in a menu: without the camera this is the only way in.
            val attach = stringResource(R.string.attach_file_from_phone)
            TonalButton(
                onClick = attachFile,
                modifier = Modifier.semantics { contentDescription = attach },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.attach_a_file)) }
        } else {
            // Opens the fullscreen scanner rather than embedding a viewfinder in the form.
            // The camera is the whole job once you are in it, and a preview boxed between a
            // heading and a page list is neither a good viewfinder nor a good form.
            ScanSplitButton(
                label = stringResource(
                    if (capture.pages.isEmpty) R.string.docs_scan_pages else R.string.docs_scan_more_pages,
                ),
                onScan = capture.onStartScanning,
                onAttachFile = attachFile,
            )
        }

        val pictures by capture.attachedPictures.collectAsState()
        var openLastPage by remember { mutableStateOf(false) }
        androidx.compose.runtime.LaunchedEffect(openLastPage, capture.pages.size) {
            if (openLastPage && capture.pages.size > 0) {
                editingPages = capture.pages.size - 1
                openLastPage = false
            }
        }
        attachedFiles.forEachIndexed { index, name ->
            val removeFileCd = stringResource(R.string.quick_add_remove_attached_cd, name)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                if (pictures.getOrNull(index) == true) {
                    val tidy = stringResource(R.string.tidy_file_description, name)
                    TonalButton(
                        onClick = { capture.onTidyFile(index) { openLastPage = true } },
                        modifier = Modifier.semantics { contentDescription = tidy },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(R.string.tidy_as_a_scan)) }
                }
                TonalButton(
                    onClick = { capture.onRemoveFile(index) },
                    modifier = Modifier.semantics { contentDescription = removeFileCd },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.remove)) }
            }
        }

        if (!capture.pages.isEmpty) {
            LedgerHeading(stringResource(R.string.docs_pages_heading))
            // Thumbnails, and one way in: tapping a page opens the editor, where a
            // page is rotated, cropped and re-rendered on the page itself rather than
            // through four text buttons in a form row.
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                capture.pages.pages.forEachIndexed { index, page ->
                    val editPageCd = stringResource(R.string.quick_add_edit_page_cd, index + 1, capture.pages.size)
                    androidx.compose.material3.Surface(
                        onClick = { editingPages = index },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.semantics {
                            contentDescription = editPageCd
                        },
                    ) {
                        PageThumbnail(
                            file = capture.fileFor(page.source),
                            label = stringResource(R.string.quick_add_page_n, index + 1),
                            page = page,
                        )
                    }
                }
            }
            Text(
                pluralStringResource(R.plurals.pages_note, capture.pages.size, capture.pages.size),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (hasDocuments) {
            val docNameCd = stringResource(R.string.quick_add_doc_name_cd)
            SuggestingField(
                value = account,
                onValueChange = { account = it },
                label = stringResource(R.string.file_under_account),
                suggestions = vocabulary.accounts,
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.hint_account),
            )
            localizedAccountProblem(account, vocabulary.accounts)
                ?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text(stringResource(R.string.name_optional)) },
                placeholder = { Text(stringResource(R.string.car_insurance)) },
                singleLine = true,
                supportingText = {
                    Text(
                        stringResource(R.string.document_name_hint),
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = docNameCd },
            )

            Button(
                onClick = { onSave(account.trim(), label.trim().ifBlank { null }) },
                enabled = account.isNotBlank() && BeancountText.ACCOUNT.matches(account.trim()),
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(
                    stringResource(
                        if (capture.pages.isEmpty) R.string.docs_file_under_this else R.string.docs_save_pdf_and_file,
                    ),
                )
            }

            TonalButton(onClick = onDiscard, shapes = ButtonDefaults.shapes()) {
                Text(
                    stringResource(
                        if (attachedFiles.isEmpty()) R.string.docs_discard_pages else R.string.discard,
                    ),
                )
            }
        }
        } // end ADD

        message?.let { StatusLine(it, onDismissError = rememberClear { a -> a.documentCapture.clearMessage() }) }

        if (shownMode == DocumentsMode.ORGANIZE && documents.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_documents_yet),
                detail = stringResource(R.string.docs_empty_detail),
                art = EmptyArt.RECEIPT,
            )
        }

        if (shownMode == DocumentsMode.ORGANIZE && documents.isNotEmpty()) {
            LedgerHeading(stringResource(R.string.docs_in_ledger_heading))
            documents.forEachIndexed { index, row ->
                val path = row.path
                if (index > 0) LedgerHairline()
                run {
                    Column(
                        Modifier.padding(vertical = Measure.snug),
                        verticalArrangement = Arrangement.spacedBy(Measure.tight),
                    ) {
                        // Tapping opens the details rather than a separate screen: there is
                        // little enough to say that pushing a route for it would cost the
                        // user a navigation to read three lines.
                        val open = path in expanded
                        val toggleDetailsCd = stringResource(
                            if (open) R.string.docs_hide_details_cd else R.string.docs_show_details_cd,
                            path,
                        )
                        // A row that reads as a control rather than as a line of text: it
                        // toggles a disclosure, so it carries a chevron and announces itself
                        // as a button.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    expanded = if (open) expanded - path else expanded + path
                                }
                                .semantics {
                                    contentDescription = toggleDetailsCd
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Where a document stands, in the same mark the journal uses for
                            // an entry: filed and found, filed under nothing yet, or named by
                            // the ledger with no file behind it.
                            StampMark(
                                when {
                                    row.status == DocumentStatus.MISSING -> LedgerMark.ATTENTION
                                    // Not linked is not filed, however the folder makes it
                                    // count: the mark has to agree with the line under it.
                                    !row.linked -> LedgerMark.PENDING
                                    else -> LedgerMark.CLEARED
                                },
                                modifier = Modifier.padding(end = Measure.gap),
                            )
                            Text(
                                path.substringAfterLast('/'),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            val turn by androidx.compose.animation.core.animateFloatAsState(
                                targetValue = if (open) 180f else 0f,
                                animationSpec = if (
                                    io.github.pintofi.beanbook.app.ui.theme.LocalMotionEnabled.current
                                ) {
                                    io.github.pintofi.beanbook.app.ui.theme.MotionRole.local()
                                } else {
                                    androidx.compose.animation.core.snap()
                                },
                                label = stringResource(R.string.documentchevron),
                            )
                            Icon(
                                imageVector = Icons.Filled.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.graphicsLayer { rotationZ = turn },
                            )
                        }
                        Text(
                            row.localizedSummary(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // The detail pushes the rows below it down rather than appearing in a
                        // gap that was already there.
                        LedgerReveal(visible = open, label = stringResource(R.string.documentdetail)) {
                            Column {
                                Text(path, style = LedgerType.small)
                                row.date?.let {
                                    Text(
                                        stringResource(R.string.docs_dated, it),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        val viewPathCd = stringResource(R.string.entry_detail_view_doc_cd, path)
                        val sharePathCd = stringResource(R.string.entry_detail_share_doc_cd, path)
                        val unfiled = !row.linked
                        val filePathCd = stringResource(
                            if (unfiled) R.string.docs_file_under_cd else R.string.docs_refile_under_cd,
                            path,
                        )
                        val unlinkPathCd = stringResource(R.string.docs_unlink_cd, path)
                        val deletePathCd = stringResource(R.string.docs_delete_file_cd, path)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (fileForDocument != null && row.status != DocumentStatus.MISSING) {
                                FilledTonalButton(
                                    onClick = { viewing = path },
                                    modifier = Modifier.semantics {
                                        contentDescription = viewPathCd
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                ) { Text(stringResource(R.string.view)) }
                            }
                            DocumentMenu(
                                row = row,
                                onShare = { onShare(path) },
                                onRefile = { refiling = row },
                                onRemove = { pendingRemoval = row to it },
                            )
                        }
                    }
                }
            }
        }

        if (shownMode == DocumentsMode.ORGANIZE) DocumentTrashSection(trash)
    }

    editingPages?.let { index ->
        PageReviewScreen(
            pages = capture.pages,
            fileFor = capture.fileFor,
            startAt = index,
            review = capture.review,
            onDone = { editingPages = null },
            onAddPage = { editingPages = null; capture.onStartScanning() },
        )
    }

    viewing?.let { path ->
        fileForDocument?.let { resolve ->
            DocumentViewer(
                file = resolve(path),
                onShare = {
                    onShare(path)
                    viewing = null
                },
                onDismiss = { viewing = null },
            )
        }
    }

    cropping?.let { index ->
        capture.pages.pages.getOrNull(index)?.let { page ->
            // Over the whole screen, not in a card. This screen scrolls and is not
            // full-bleed itself, so the crop comes as a dialog with the platform's width
            // limit turned off -- the ordinary way to give a screen-sized task a screen.
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { cropping = null },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                androidx.compose.material3.Surface(
                    modifier = Modifier.fillMaxSize(),
                    // Clear, so that Back drawing the crop away shows this page; the crop paints its own black.
                    color = androidx.compose.ui.graphics.Color.Transparent,
                ) {
                    CropPageScreen(
                        file = capture.fileFor(page.source),
                        initial = page.crop,
                        initialRotation = page.rotation,
                        onCropped = { quad, rotation ->
                            capture.onCrop(index, quad)
                            repeat(((rotation - page.rotation).mod(360)) / 90) { capture.onRotateBy(index, true) }
                            cropping = null
                        },
                        onDismiss = { cropping = null },
                    )
                }
            }
        }
    }

    refiling?.let { row ->
        val path = row.path
        // The account is typed into the dialog rather than chosen from a list, because a
        // ledger's accounts are not a short list and the same field elsewhere in the app
        // works this way. Suggestions narrow it as the user types.
        // Pre-filled with where it is now, so the field says what it is changing from and a
        // slip of the finger cannot file it under an empty account.
        var target by remember(row) { mutableStateOf(row.account.orEmpty()) }
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { refiling = null },
            title = {
                Text(
                    stringResource(
                        if (row.linked) R.string.docs_refile_dialog_title else R.string.docs_file_dialog_title,
                    ),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(path, style = MaterialTheme.typography.bodySmall)
                    SuggestingField(
                        value = target,
                        onValueChange = { target = it },
                        label = stringResource(R.string.file_under_account),
                        suggestions = vocabulary.accounts,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = stringResource(R.string.hint_account),
                    )
                    localizedAccountProblem(target, vocabulary.accounts)
                        ?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = {
                        // A directive Beancount made from the folder is not one that can be
                        // rewritten, so this writes the first one instead of moving it.
                        onRefile(path, target.trim(), row.account.takeIf { row.linked })
                        refiling = null
                    },
                    // An account it is not would be written, fail the re-parse and roll back.
                    // Refusing it here says so before the user waits for that.
                    enabled = BeancountText.ACCOUNT.matches(target.trim()),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(if (row.linked) R.string.docs_refile_btn else R.string.docs_file_btn)) }
            },
            dismissButton = { TonalButton(
                onClick = { refiling = null },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.cancel)) } },
        )
    }

    pendingRemoval?.let { (row, removal) ->
        val path = row.path
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { pendingRemoval = null },
            title = {
                Text(
                    stringResource(
                        when (removal) {
                            DocumentRemoval.UNLINK -> R.string.docs_unlink_dialog_title
                            DocumentRemoval.DELETE_FILE -> R.string.docs_delete_dialog_title
                        },
                    ),
                )
            },
            text = {
                // Unlinking cannot undo the folder. A dated file in an account folder is read
                // back as filed there on the next load, so the dialog says so before the act
                // rather than leaving the row looking unchanged.
                val folderNote = if (
                    removal == DocumentRemoval.UNLINK && inAccountFolder(path)
                ) {
                    stringResource(R.string.docs_unlink_folder_note)
                } else {
                    ""
                }
                val removalBody = stringResource(
                    when (removal) {
                        DocumentRemoval.UNLINK -> R.string.docs_removal_unlink_body
                        DocumentRemoval.DELETE_FILE -> R.string.docs_removal_delete_body
                    },
                    path,
                )
                Text(removalBody + folderNote)
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = {
                        when (removal) {
                            DocumentRemoval.UNLINK -> onUnlink(path, row.account)
                            DocumentRemoval.DELETE_FILE -> onDeleteFile(path)
                        }
                        pendingRemoval = null
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        stringResource(
                            when (removal) {
                                DocumentRemoval.UNLINK -> R.string.docs_unlink_btn
                                DocumentRemoval.DELETE_FILE -> R.string.docs_delete_file_btn
                            },
                        ),
                    )
                }
            },
            dismissButton = {
                TonalButton(
                    onClick = { pendingRemoval = null },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** Scans on the wide side; the narrow side opens the other way in, a file already on the phone. */
@Composable
private fun ScanSplitButton(label: String, onScan: () -> Unit, onAttachFile: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val more = stringResource(R.string.document_more_ways)
    val attach = stringResource(R.string.attach_file_from_phone)
    SplitButtonLayout(
        leadingButton = {
            SplitButtonDefaults.LeadingButton(
                onClick = onScan,
                modifier = Modifier.heightIn(min = 52.dp).semantics {
                    contentDescription = "Open the scanner and photograph pages"
                },
            ) { Text(label) }
        },
        trailingButton = {
            Box {
                SplitButtonDefaults.TrailingButton(
                    checked = choosing,
                    onCheckedChange = { choosing = it },
                    modifier = Modifier.heightIn(min = 52.dp).semantics { contentDescription = more },
                ) { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) }
                DropdownMenuPopup(expanded = choosing, onDismissRequest = { choosing = false }) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.attach_a_file)) },
                            onClick = {
                                choosing = false
                                onAttachFile()
                            },
                            shape = MenuDefaults.standaloneItemShape,
                            modifier = Modifier.semantics { contentDescription = attach },
                        )
                    }
                }
            }
        },
    )
}

/**
 * What can be done with a document besides reading it. Deleting the file is in a group of its own at the
 * end, away from Unlink: one removes the reference, the other removes the file.
 *
 * Each removal is offered only where there is something to remove: nothing refers to an unfiled document,
 * and a missing one has no file left. An entry that attaches the file as `document:` metadata is a link
 * too, not just a `document` directive.
 */
@Composable
private fun DocumentMenu(
    row: DocumentRow,
    onShare: () -> Unit,
    onRefile: () -> Unit,
    onRemove: (DocumentRemoval) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val path = row.path
    val more = stringResource(R.string.document_more_actions, path)
    val hasFile = row.status != DocumentStatus.MISSING
    val groups = if (hasFile) 2 else 1
    fun choose(action: () -> Unit) {
        open = false
        action()
    }
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = more },
            shapes = IconButtonDefaults.shapes(),
        ) { Icon(Icons.Filled.MoreVert, contentDescription = null) }
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, groups)) {
                DropdownMenuItem(
                    onClick = { choose(onShare) },
                    text = { Text(stringResource(R.string.share)) },
                    shape = MenuDefaults.leadingItemShape,
                    modifier = Modifier.semantics { contentDescription = "Share $path" },
                )
                // "File" and "Refile" are different acts: one gives a document its first
                // directive, the other moves the one it has.
                DropdownMenuItem(
                    onClick = { choose(onRefile) },
                    text = { Text(if (row.linked) "Refile" else "File") },
                    shape = if (row.linked) MenuDefaults.middleItemShape else MenuDefaults.trailingItemShape,
                    modifier = Modifier.semantics {
                        contentDescription = if (row.linked) {
                            "File $path under a different account"
                        } else {
                            "File $path under an account"
                        }
                    },
                )
                if (row.linked) {
                    DropdownMenuItem(
                        onClick = { choose { onRemove(DocumentRemoval.UNLINK) } },
                        text = { Text(stringResource(R.string.unlink)) },
                        shape = MenuDefaults.trailingItemShape,
                        modifier = Modifier.semantics { contentDescription = "Unlink $path from its entry" },
                    )
                }
            }
            if (hasFile) {
                Spacer(Modifier.height(MenuDefaults.GroupSpacing))
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, groups)) {
                    DropdownMenuItem(
                        onClick = { choose { onRemove(DocumentRemoval.DELETE_FILE) } },
                        text = { Text(stringResource(R.string.delete_file)) },
                        shape = MenuDefaults.standaloneItemShape,
                        modifier = Modifier.semantics { contentDescription = "Delete the file $path" },
                    )
                }
            }
        }
    }
}

/** Whether the camera permission is already held. */
@Composable
fun rememberCameraPermission(): Boolean {
    val context = LocalContext.current
    return remember {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }
}

/**
 * Whether [path] sits in one of the account folders Beancount reads documents from.
 *
 * `documents/Expenses/Food/2026-01-02.pdf` (or under another documents folder) is filed under
 * `Expenses:Food` by where it is, with nothing written in the ledger -- so an unlink there removes a link
 * the file does not need.
 */
private fun inAccountFolder(path: String): Boolean {
    val parts = path.split('/')
    // The folder is wherever `option "documents"` points: `documents/` or, say, `files/documents/`.
    val kind = parts.indexOfFirst { it in setOf("Assets", "Liabilities", "Equity", "Income", "Expenses") }
    return kind >= 1 && parts.size > kind + 1
}

/** The documents deleted from this project, and what can be done with them. */
class DocumentTrash(
    val items: List<DocumentStore.TrashedFile> = emptyList(),
    val onRestore: (DocumentStore.Trashed) -> Unit = {},
    val onDeleteForever: (DocumentStore.Trashed) -> Unit = {},
    val onEmpty: () -> Unit = {},
)

/**
 * Deleted documents are kept for 30 days. Tapping one puts it back where it was; the bin button
 * deletes it for good. Draws nothing when the trash is empty.
 */
@Composable
internal fun DocumentTrashSection(trash: DocumentTrash) {
    var pendingForever by remember {
        mutableStateOf<DocumentStore.TrashedFile?>(null)
    }
    var confirmEmpty by remember { mutableStateOf(false) }
    if (trash.items.isEmpty()) return
    FolioHeading(stringResource(R.string.projects_trash_heading))
    FolioGroup {
        trash.items.forEach { entry ->
            val name = entry.trashed.relativePath.substringAfterLast('/')
            val deleted = java.time.Instant.ofEpochMilli(entry.trashedAt)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            item {
                val deleteForeverCd = stringResource(R.string.projects_delete_forever_cd, name)
                FolioRow(
                    title = name,
                    detail = stringResource(R.string.docs_trashed_detail, deleted, entry.bytes / 1000),
                    icon = Icons.Outlined.Description,
                    onClick = { trash.onRestore(entry.trashed) },
                    describe = stringResource(R.string.docs_restore_cd, entry.trashed.relativePath),
                ) {
                    androidx.compose.material3.IconButton(
                        onClick = { pendingForever = entry },
                        modifier = Modifier.semantics { contentDescription = deleteForeverCd },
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
                    R.plurals.docs_trash_count_detail,
                    trash.items.size,
                    trash.items.size,
                ),
                icon = Icons.Outlined.Delete,
                onClick = { confirmEmpty = true },
            )
        }
    }
    FolioNote(stringResource(R.string.docs_trash_note))

    pendingForever?.let { item ->
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { pendingForever = null },
            title = { Text(stringResource(R.string.delete_this_document_for_good)) },
            text = { Text(stringResource(R.string.docs_delete_forever_body, item.trashed.relativePath)) },
            confirmButton = {
                Button(
                    onClick = { trash.onDeleteForever(item.trashed); pendingForever = null },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.delete_for_good))
                }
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
        AlertDialog(
            modifier = Modifier.clearFocusOnBlankTap(),
            onDismissRequest = { confirmEmpty = false },
            title = { Text(stringResource(R.string.empty_the_trash_2)) },
            text = {
                Text(pluralStringResource(R.plurals.documents_trash_empty, trash.items.size, trash.items.size))
            },
            confirmButton = {
                Button(onClick = { trash.onEmpty(); confirmEmpty = false }, shapes = ButtonDefaults.shapes()) { Text(
                    stringResource(R.string.empty_the_trash),
                ) }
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

/** What is wrong with an account typed to file a document under, or null when it is fine or empty. */
@Composable
private fun localizedAccountProblem(typed: String, open: List<String>): String? {
    val account = typed.trim()
    return when {
        account.isEmpty() -> null
        !BeancountText.ACCOUNT.matches(account) -> stringResource(R.string.problem_invalid_account, account)
        account !in open -> stringResource(R.string.docs_unknown_account, account)
        else -> null
    }
}

/** Pure-Kotlin variant kept for tests. */
internal fun accountProblem(typed: String, open: List<String>): String? {
    val account = typed.trim()
    return when {
        account.isEmpty() -> null
        !BeancountText.ACCOUNT.matches(account) ->
            "\"$account\" is not a valid account name; accounts look like Expenses:Food"
        account !in open ->
            "\"$account\" is not an account in this ledger yet. Open it first, or pick one from the list."
        else -> null
    }
}
