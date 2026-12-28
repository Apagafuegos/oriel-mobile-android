package com.oriel.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.R
import com.oriel.app.ui.OrganizeViewModel.Label
import com.oriel.app.ui.OrganizeViewModel.LabelKind
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D

/** What is under the title of a screen, in one column that scrolls. */
@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier
        .fillMaxSize()
        .imePadding()
        .verticalScroll(rememberScrollState())
) {
    Column(
        modifier = Modifier
            .widthIn(max = 640.dp)
            .padding(horizontal = Space.x4)
            .padding(bottom = bottomSpace()),
        content = content
    )
}

/** Changes all selected items at once. */
@Composable
fun ArrangeScreen(form: ArrangeForm, onLeave: () -> Unit, onSave: () -> Unit) {
    var asksToDiscard by remember(form) { mutableStateOf(false) }
    val leave = {
        when {
            form.isBusy -> Unit
            form.isChanged -> asksToDiscard = true
            else -> onLeave()
        }
    }
    BackHandler(onBack = leave)
    Sheet(top = {
        FormBar(
            title = stringResource(R.string.selected_items, form.items.size),
            canSave = form.isChanged && !form.isBusy,
            onClose = leave,
            onSave = onSave
        )
    }) {
        Page {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x6),
                modifier = Modifier.padding(top = Space.x4)
            ) { Choices(form) }
        }
    }
    if (asksToDiscard) {
        AskDialog(
            question = stringResource(R.string.discard_confirm),
            action = stringResource(R.string.discard),
            otherwise = stringResource(R.string.keep_editing),
            onCancel = { asksToDiscard = false },
            onConfirm = onLeave
        )
    }
}

@Composable
private fun ColumnScope.Choices(form: ArrangeForm) {
    ErrorText(form.error)
    fun share(count: Int) = "$count/${form.items.size}"
    Column(verticalArrangement = Arrangement.spacedBy(Space.x1)) {
        Choice(stringResource(D.string.oriel_item_type_folder)) {
            val all =
                listOf(null to stringResource(R.string.no_folder)) + form.folders.map { it.id to it.name }
            for ((id, name) in all) {
                MarkChip(name, form.folderMark(id), isOneOf = true, share = share(form.folderCount(id))) {
                    form.chooseFolder(id)
                }
            }
            form.newFolderName?.let {
                MarkChip(it, Mark.Added, isOneOf = true, onClick = form::forgetNewFolder)
            }
        }
        AddField(form.newFolder, R.string.new_folder, R.string.add_folder, form::addFolder)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.x1)) {
        if (form.tags.isNotEmpty()) {
            Choice(stringResource(R.string.tags)) {
                for (tag in form.tags) {
                    MarkChip(tag, form.tagMark(tag), share = share(form.tagCount(tag))) { form.tapTag(tag) }
                }
            }
        }
        AddField(form.newTag, R.string.new_tag, R.string.add_tag, form::addTag)
    }
    MarkChip(
        text = stringResource(R.string.is_favorite),
        mark = form.favoriteMark,
        share = share(form.favoriteCount),
        onClick = form::tapFavorite
    )
}

/** All folders and tags, to rename, merge, delete and add them. */
@Composable
fun OrganizeScreen(model: OrganizeViewModel, onBack: () -> Unit, onOpen: (Label) -> Unit) {
    val labels by model.labels.collectAsStateWithLifecycle()
    var renamed by remember { mutableStateOf<Label?>(null) }
    var deleted by remember { mutableStateOf<Label?>(null) }
    BackHandler(onBack = onBack)
    Sheet(top = {
        BackBar(onBack)
        Text(
            text = stringResource(R.string.organize),
            style = OrielTokens.Typography.display.toTextStyle(),
            modifier = Modifier
                .padding(start = Space.x5, end = Space.x5, top = Space.x1, bottom = Space.x5)
                .semantics { heading() }
        )
    }) {
        Page {
            val (folders, tags) = labels.partition { it.kind == LabelKind.Folder }
            ListTitle(stringResource(R.string.folders))
            Labels(folders, onOpen, onRename = { renamed = it }, onDelete = { deleted = it })
            NewFolder(model::addFolder)
            if (tags.isNotEmpty()) {
                ListTitle(stringResource(R.string.tags))
                Labels(tags, onOpen, onRename = { renamed = it }, onDelete = { deleted = it })
            }
        }
    }
    renamed?.let { label ->
        RenameDialog(label, labels, onCancel = { renamed = null }) {
            renamed = null
            if (it != label.name) model.rename(label, it)
        }
    }
    deleted?.let { label ->
        val isFolder = label.kind == LabelKind.Folder
        AskDialog(
            question = stringResource(
                if (isFolder) R.string.delete_folder_confirm else R.string.delete_tag_confirm,
                label.name
            ),
            action = stringResource(R.string.delete),
            onCancel = { deleted = null }
        ) {
            deleted = null
            model.delete(label)
        }
    }
}

@Composable
private fun Labels(
    labels: List<Label>,
    onOpen: (Label) -> Unit,
    onRename: (Label) -> Unit,
    onDelete: (Label) -> Unit
) {
    if (labels.isEmpty()) return
    Group {
        for (label in labels) LabelRow(label, { onOpen(label) }, { onRename(label) }, { onDelete(label) })
    }
}

@Composable
private fun LabelRow(label: Label, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        // An empty one has nothing to show.
        .clickable(enabled = label.count > 0, onClick = onOpen)
        .heightIn(min = 56.dp)
        .padding(start = Space.x4, end = Space.x1)
) {
    Icon(
        painterResource(
            if (label.kind == LabelKind.Folder) {
                D.drawable.oriel_ic_item_folder
            } else {
                D.drawable.oriel_ic_vault_tags
            }
        ),
        contentDescription = null,
        tint = Oriel.colors.textBrand,
        modifier = Modifier.size(22.dp)
    )
    Text(
        text = label.name,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(horizontal = Space.x4)
            .weight(1f)
    )
    Text(label.count.toString(), color = Oriel.colors.textMuted, modifier = Modifier.padding(end = Space.x2))
    val rename = stringResource(R.string.rename)
    val delete = stringResource(R.string.delete)
    IconAction(D.drawable.oriel_ic_action_edit, "$rename: ${label.name}", onRename)
    IconAction(D.drawable.oriel_ic_vault_trash, "$delete: ${label.name}", onDelete)
}

@Composable
private fun NewFolder(onAdd: (String) -> Unit) {
    val name = remember { TextFieldState() }
    fun add() {
        val typed = name.text.toString().trim()
        if (typed.isEmpty()) return
        onAdd(typed)
        name.clearText()
    }
    AddField(name, R.string.new_folder, R.string.add_folder, ::add, Modifier.padding(top = Space.x3))
}

@Composable
private fun RenameDialog(label: Label, all: List<Label>, onCancel: () -> Unit, onRename: (String) -> Unit) {
    val name = remember { TextFieldState(label.name, TextRange(0, label.name.length)) }
    val typed = name.text.toString().trim()
    // Another one that is called so already, with which this one becomes one.
    val twin = all.find { it.kind == label.kind && it.id != label.id && it.name.equals(typed, true) }
    fun submit() {
        if (typed.isNotEmpty()) onRename(typed)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(if (twin == null) R.string.rename else R.string.merge)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.x3)) {
                PlainField(
                    state = name,
                    label = stringResource(R.string.item_name),
                    keyboard = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                    takesFocus = true,
                    onDone = { submit() }
                )
                if (twin != null) {
                    Text(
                        text = stringResource(R.string.merge_into, label.name, twin.name),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = typed.isNotEmpty()) {
                Text(stringResource(if (twin == null) D.string.oriel_action_save else R.string.merge))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(D.string.oriel_action_cancel)) }
        }
    )
}
