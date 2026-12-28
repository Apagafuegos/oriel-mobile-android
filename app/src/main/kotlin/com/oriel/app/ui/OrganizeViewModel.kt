package com.oriel.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.oriel.app.R
import com.oriel.vault.Folder
import com.oriel.vault.ListedItem
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.Collator
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Changes many items at once, and all folders and tags. Forgets everything once the vault is locked. */
@HiltViewModel
class OrganizeViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway
) : ViewModel() {
    /** What the user has selected in the list. */
    data class Picks(val ids: Set<String>, val isTrash: Boolean)

    enum class LabelKind { Folder, Tag }

    /** A folder or a tag. The ID of a tag is its name. */
    data class Label(val kind: LabelKind, val id: String, val name: String, val count: Int)

    private val mutablePicks = MutableStateFlow<Picks?>(null)

    /** `null` while the user is not selecting. */
    val picks = mutablePicks.asStateFlow()
    private val mutableForm = MutableStateFlow<ArrangeForm?>(null)
    val form = mutableForm.asStateFlow()

    /** Short texts for the bottom of the screen. */
    private val mutableNotes = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val notes = mutableNotes.asSharedFlow()
    val labels = combine(vault.items, vault.folders, ::labelsOf)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    init {
        viewModelScope.launch {
            vault.state.filter { it !is VaultState.Unlocked }.collect {
                mutablePicks.value = null
                mutableForm.value = null
            }
        }
        // Another device may have moved some of them.
        viewModelScope.launch {
            combine(vault.items, vault.trash) { _, _ -> }.collect {
                mutablePicks.update { it?.copy(ids = pickedItems(it).mapTo(mutableSetOf(), ListedItem::id)) }
            }
        }
    }

    private fun pickedItems(picks: Picks) =
        (if (picks.isTrash) vault.trash else vault.items).value.filter { it.id in picks.ids }

    /** Their names, for the question before they go to the trash. */
    fun pickedNames() = picks.value?.let(::pickedItems).orEmpty().map { it.name }

    fun startPicking(isTrash: Boolean, first: ListedItem? = null) {
        mutablePicks.value = Picks(setOfNotNull(first?.id), isTrash)
    }

    fun stopPicking() {
        mutablePicks.value = null
    }

    fun toggle(item: ListedItem) = mutablePicks.update {
        it?.copy(ids = if (item.id in it.ids) it.ids - item.id else it.ids + item.id)
    }

    /** All of `items`, or none of them if they are selected already. */
    fun toggleAll(items: List<ListedItem>) = mutablePicks.update {
        val ids = items.mapTo(mutableSetOf(), ListedItem::id)
        it?.copy(ids = if (it.ids.containsAll(ids)) it.ids - ids else it.ids + ids)
    }

    /** Items in the trash and others have nothing in common that could be done with them. */
    fun showing(isTrash: Boolean) = mutablePicks.update {
        if (it == null || it.isTrash == isTrash) it else Picks(emptySet(), isTrash)
    }

    fun arrange() {
        val items = picks.value?.let(::pickedItems).orEmpty()
        val labels = labelsOf(vault.items.value, vault.folders.value)
        val names = vault.folders.value.associateBy { it.id }
        mutableForm.value = ArrangeForm(
            items = items,
            folders = labels.filter { it.kind == LabelKind.Folder }.mapNotNull { names[it.id] },
            known = labels.filter { it.kind == LabelKind.Tag }.map { it.name }
        )
    }

    /** The items stay selected. */
    fun leaveForm() {
        mutableForm.value = null
    }

    fun save(onDone: () -> Unit) {
        val form = mutableForm.value?.takeIf { !it.isBusy && it.isChanged } ?: return
        form.addTag()
        form.isBusy = true
        form.error = null
        viewModelScope.launch {
            try {
                val folder = form.newFolderName.takeIf(String::isNotEmpty)?.let { vault.createFolder(it) }
                val count = vault.arrange(form.items.map { it.id }, form.entered(folder))
                stopPicking()
                leaveForm()
                onDone()
                say(R.string.items_changed, count)
                vault.sync()
            } catch (error: VaultException) {
                form.error = context.message(error)
            } finally {
                form.isBusy = false
            }
        }
    }

    fun moveToTrash() = withPicks { say(R.string.items_trashed, vault.moveToTrash(it)) }

    fun restore() = withPicks {
        vault.restore(it)
        say(R.string.items_restored, it.size)
    }

    private fun withPicks(change: suspend (Set<String>) -> Unit) {
        val ids = picks.value?.ids?.takeIf { it.isNotEmpty() } ?: return
        run {
            change(ids)
            stopPicking()
        }
    }

    private fun say(@StringRes text: Int, count: Int) = mutableNotes.tryEmit(context.getString(text, count))

    fun addFolder(name: String) = run { vault.createFolder(name) }

    /** Makes one of the two if there is another one with that name. */
    fun rename(label: Label, name: String) = run {
        when (label.kind) {
            LabelKind.Folder -> vault.renameFolder(label.id, name)
            LabelKind.Tag -> vault.renameTag(label.id, name)
        }
    }

    fun delete(label: Label) = run {
        when (label.kind) {
            LabelKind.Folder -> vault.deleteFolder(label.id)
            LabelKind.Tag -> vault.deleteTag(label.id)
        }
    }

    private fun run(change: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                change()
                vault.sync()
            } catch (error: VaultException) {
                mutableNotes.tryEmit(context.message(error))
            }
        }
    }

    companion object {
        /** All folders and then all tags, each by name. */
        internal fun labelsOf(items: List<ListedItem>, folders: List<Folder>): List<Label> {
            val byName = compareBy<Label, String>(Collator.getInstance()) { it.name }
            val inFolders = items.groupingBy { it.folderId }.eachCount()
            val tagged = items.flatMap { it.tags.distinct() }.groupingBy { it }.eachCount()
            return folders.map { Label(LabelKind.Folder, it.id, it.name, inFolders[it.id] ?: 0) }
                .sortedWith(byName) +
                tagged.map { (tag, count) -> Label(LabelKind.Tag, tag, tag, count) }.sortedWith(byName)
        }
    }
}
