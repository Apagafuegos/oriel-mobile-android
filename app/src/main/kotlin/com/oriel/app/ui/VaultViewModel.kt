package com.oriel.app.ui

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.oriel.app.Settings
import com.oriel.security.SecretClipboard
import com.oriel.vault.DetailField
import com.oriel.vault.Draft
import com.oriel.vault.Folder
import com.oriel.vault.ItemDetail
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.TotpCode
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.Collator
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

/** The open vault. Keeps nothing of it once the vault is locked, and never saves anything. */
@HiltViewModel
class VaultViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val clipboard: SecretClipboard,
    private val settings: Settings
) : ViewModel() {
    /** Those further inside come later. */
    enum class Place { List, Item, Edit, Arrange, Settings, Agents, Organize, Import, SignIn }

    data class Shown(
        val detail: ItemDetail,
        val revealed: Map<String, String> = emptyMap(),
        val code: TotpCode? = null,
        /** The user has proven who they are for this item. */
        val isConfirmed: Boolean = false
    )

    data class Confirmation(
        /** `null` if it is not about one of them. */
        val item: ListedItem?,
        val isBusy: Boolean = false,
        val error: String? = null
    )

    /** What the list is narrowed down to. */
    sealed interface Filter {
        data object All : Filter

        data object Favorites : Filter

        data object Trash : Filter

        data class Kind(val kind: ItemKind) : Filter

        /** `folders` are the IDs of all. An item from the trash may name one that is gone. */
        data class NoFolder(val folders: Set<String>) : Filter

        data class InFolder(val id: String, val name: String) : Filter

        data class Tagged(val tag: String) : Filter

        fun has(item: ListedItem) = when (this) {
            All -> true
            Favorites -> item.isFavorite
            Trash -> item.deletedAt != null
            is Kind -> item.kind == kind
            is NoFolder -> item.folderId !in folders
            is InFolder -> item.folderId == id
            is Tagged -> tag in item.tags
        }
    }

    data class Listing(
        val items: List<ListedItem>,
        /** Every filter that finds something, with how much. */
        val filters: List<Pair<Filter, Int>>,
        /** Their names by ID. */
        val folders: Map<String, String>
    )

    val sync = vault.sync
    private val mutablePlace = MutableStateFlow(Place.List)
    val place = mutablePlace.asStateFlow()
    private val mutableQuery = MutableStateFlow("")
    val query = mutableQuery.asStateFlow()
    private val mutableShown = MutableStateFlow<Shown?>(null)
    val shown = mutableShown.asStateFlow()
    private val mutableForm = MutableStateFlow<ItemForm?>(null)
    val form = mutableForm.asStateFlow()
    private val mutableConfirmation = MutableStateFlow<Confirmation?>(null)
    val confirmation = mutableConfirmation.asStateFlow()

    private val mutableFilter = MutableStateFlow<Filter>(Filter.All)
    val filter = mutableFilter.asStateFlow()

    /** What was copied a moment ago: the ID of an item in the list, or the path of a field. */
    private val mutableCopied = MutableStateFlow<String?>(null)
    val copied = mutableCopied.asStateFlow()
    private var forgetting: Job? = null

    /** Where the user was before a place that is in the settings and in the list. */
    private var before = Place.List

    /** Short texts for the bottom of the screen. */
    private val mutableNotes = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val notes = mutableNotes.asSharedFlow()

    /** What to do after the confirmation. */
    private var next: (() -> Unit)? = null

    val listing = combine(
        vault.items,
        vault.trash,
        vault.folders,
        query,
        filter
    ) { items, trash, folders, query, filter ->
        val filters = filtersOf(items, folders) +
            listOfNotNull((Filter.Trash to trash.size).takeIf { trash.isNotEmpty() })
        // The last item of a filter may have gone.
        val current = if (filters.any { it.first == filter }) filter else Filter.All
        val searched = if (current == Filter.Trash) trash else items
        Listing(found(searched.filter(current::has), query), filters, folders.associate { it.id to it.name })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    init {
        viewModelScope.launch {
            vault.state.filter { it !is VaultState.Unlocked }.collect { clear() }
        }
    }

    private fun clear() {
        mutablePlace.value = Place.List
        mutableQuery.value = ""
        mutableFilter.value = Filter.All
        mutableCopied.value = null
        mutableForm.value = null
        closeItem()
    }

    private fun closeItem() {
        mutableShown.value = null
        mutableConfirmation.value = null
        next = null
    }

    /** Starts in the whole vault. Filters can narrow it down afterwards. */
    fun search(text: String) {
        if (mutableQuery.value.isEmpty() && text.isNotEmpty()) mutableFilter.value = Filter.All
        mutableQuery.value = text
    }

    fun narrow(filter: Filter) {
        mutableFilter.value = filter
    }

    fun refresh() = run { vault.sync() }

    fun go(place: Place) {
        if (place == Place.Import || place == Place.Organize) {
            before = if (mutablePlace.value == Place.Settings) Place.Settings else Place.List
        }
        mutablePlace.value = place
    }

    fun back() {
        mutablePlace.value = Place.List
        closeItem()
    }

    /** Back to where the import or the folders and tags were opened. */
    fun leave() {
        mutablePlace.value = before
    }

    fun open(id: String) = run { show(id, isConfirmed = false) }

    private suspend fun show(id: String, isConfirmed: Boolean) {
        val detail = vault.detail(id)
        mutableShown.value = Shown(detail, isConfirmed = isConfirmed)
        mutablePlace.value = Place.Item
        if (detail.item.kind == ItemKind.SECURE_NOTE && !detail.item.needsConfirmation) {
            detail.fields.find { it.path == NOTES }?.let(::toggle)
        }
        if (detail.fields.any { it.path == TOTP } && !detail.item.needsConfirmation) countDown(id)
    }

    fun add(kind: ItemKind) {
        mutableForm.value = ItemForm(Draft.new(kind), isConfirmed = false)
        mutablePlace.value = Place.Edit
    }

    fun edit() {
        val item = mutableShown.value?.detail?.item ?: return
        confirmed(item) { isConfirmed ->
            val draft = vault.draft(item.id, isConfirmed)
            // It may have been locked meanwhile.
            if (vault.state.value !is VaultState.Unlocked) return@confirmed
            mutableForm.value = ItemForm(draft, isConfirmed)
            mutablePlace.value = Place.Edit
        }
    }

    /** Without storing anything. */
    fun leaveForm() {
        val form = mutableForm.value ?: return
        mutableForm.value = null
        mutablePlace.value = if (form.id == null) Place.List else Place.Item
    }

    fun save() {
        val form = mutableForm.value?.takeIf { !it.isBusy && it.isComplete() } ?: return
        form.isBusy = true
        form.error = null
        viewModelScope.launch {
            try {
                val id = vault.save(form.entered(), form.isConfirmed)
                show(id, form.isConfirmed)
                mutableForm.value = null
                vault.sync()
            } catch (error: VaultException) {
                form.error = context.message(error)
            } finally {
                form.isBusy = false
            }
        }
    }

    fun moveToTrash(item: ListedItem) = run {
        vault.moveToTrash(item.id)
        back()
        vault.sync()
    }

    fun restore(item: ListedItem) = run {
        vault.restore(item.id)
        vault.sync()
    }

    fun toggle(field: DetailField) {
        val shown = mutableShown.value ?: return
        if (field.path in shown.revealed) {
            mutableShown.value = shown.copy(revealed = shown.revealed - field.path)
            return
        }
        val item = shown.detail.item
        confirmed(item) { isConfirmed ->
            val secret = vault.withSecret(item.id, field.path, isConfirmed) { it.decodeToString() }
            change(item.id) { it.copy(revealed = it.revealed + (field.path to secret)) }
        }
    }

    fun copy(field: DetailField, label: String) {
        val item = mutableShown.value?.detail?.item ?: return
        copy(item, field, label, copiedAs = field.path)
    }

    /** Copies what an item is mostly for, without opening it. `labelOf` names the field. */
    fun copyMain(item: ListedItem, labelOf: (DetailField) -> String) = run {
        val path = item.kind.mainPath
        val field = vault.detail(item.id).fields.find { it.path == path }
        // Such as a login that has only a passkey.
        if (field == null) open(item.id) else copy(item, field, labelOf(field), copiedAs = item.id)
    }

    private fun copy(item: ListedItem, field: DetailField, label: String, copiedAs: String) {
        val value = field.value
        if (value != null) {
            copy(label, value, copiedAs)
            return
        }
        confirmed(item) { isConfirmed ->
            val text = if (field.path == TOTP) {
                vault.totp(item.id, isConfirmed).code
            } else {
                vault.withSecret(item.id, field.path, isConfirmed) { it.decodeToString() }
            }
            copy(label, text, copiedAs)
        }
    }

    private fun copy(label: String, text: String, copiedAs: String) {
        clipboard.copy(label, text, settings.current.value.clearClipboard)
        // Later versions of Android show this themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            mutableNotes.tryEmit(context.getString(com.oriel.design.R.string.oriel_clipboard_copied, label))
        }
        mutableCopied.value = copiedAs
        forgetting?.cancel()
        forgetting = viewModelScope.launch {
            delay(COPIED_MS)
            mutableCopied.value = null
        }
    }

    fun showCode() {
        val item = mutableShown.value?.detail?.item ?: return
        confirmed(item) { countDown(item.id) }
    }

    /** Until the item is closed. */
    private fun countDown(id: String) = run {
        while (true) {
            val shown = mutableShown.value?.takeIf { it.detail.item.id == id } ?: break
            val code = vault.totp(id, shown.isConfirmed)
            change(id) { it.copy(code = code) }
            delay(MILLIS - System.currentTimeMillis() % MILLIS)
        }
    }

    private fun change(id: String, change: (Shown) -> Shown) =
        mutableShown.update { it?.takeIf { shown -> shown.detail.item.id == id }?.let(change) }

    /** Runs `block` after the user has proven who they are, if the item needs it. */
    private fun confirmed(item: ListedItem, block: suspend (isConfirmed: Boolean) -> Unit) {
        val isConfirmed = mutableShown.value?.takeIf { it.detail.item.id == item.id }?.isConfirmed == true
        if (!item.needsConfirmation || isConfirmed) {
            run { block(isConfirmed) }
            return
        }
        next = { run { block(true) } }
        mutableConfirmation.value = Confirmation(item)
    }

    fun confirm(password: ByteArray) {
        val asked = mutableConfirmation.value?.takeIf { !it.isBusy } ?: return
        mutableConfirmation.value = asked.copy(isBusy = true, error = null)
        viewModelScope.launch {
            try {
                vault.confirm(password)
                asked.item?.let { item -> change(item.id) { it.copy(isConfirmed = true) } }
                mutableConfirmation.value = null
                next?.invoke()
                next = null
            } catch (error: VaultException) {
                val message = context.message(error, vault.retryAt)
                mutableConfirmation.update { it?.copy(isBusy = false, error = message) }
            }
        }
    }

    fun clearError() = mutableConfirmation.update { it?.copy(error = null) }

    fun cancelConfirmation() {
        mutableConfirmation.value = null
        next = null
    }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: VaultException) {
                mutableNotes.tryEmit(context.message(error))
            }
        }
    }

    companion object {
        const val PASSWORD = "/data/login/password"
        const val TOTP = "/data/login/totp"
        const val NOTES = "notes"
        private const val MILLIS = 1000L
        private const val COPIED_MS = 1600L

        /** The field that people open an item for. */
        val ItemKind.mainPath
            get() = when (this) {
                ItemKind.LOGIN -> PASSWORD
                ItemKind.PAYMENT_CARD -> "/data/payment_card/number"
                ItemKind.API_KEY -> "/data/api_key/key"
                ItemKind.SSH_KEY -> "/data/ssh_key/public_key"
                ItemKind.IDENTITY, ItemKind.SECURE_NOTE, ItemKind.OTHER -> null
            }

        internal fun filtersOf(items: List<ListedItem>, folders: List<Folder>): List<Pair<Filter, Int>> {
            val collator = Collator.getInstance()
            val kinds = ItemKind.entries.filter { it != ItemKind.OTHER }.map(Filter::Kind)
            val named = folders.sortedWith(
                compareBy(collator) {
                    it.name
                }
            ).map { Filter.InFolder(it.id, it.name) }
            val tags = items.flatMap { it.tags }.distinct().sortedWith(collator).map(Filter::Tagged)
            // To find what still has to be sorted.
            val unsorted = listOfNotNull(
                Filter.NoFolder(folders.mapTo(mutableSetOf(), Folder::id)).takeIf { folders.isNotEmpty() }
            )
            return (listOf(Filter.All, Filter.Favorites) + kinds + unsorted + named + tags)
                .map { it to items.count(it::has) }
                .filter { (filter, count) -> filter == Filter.All || count > 0 }
        }

        /** Every word has to be somewhere in the item. */
        internal fun found(items: List<ListedItem>, query: String): List<ListedItem> {
            val words = query.lowercase().split(' ').filter(String::isNotEmpty)
            val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
            return items.filter { item ->
                val texts = listOfNotNull(item.name, item.subtitle) + item.addresses + item.tags
                words.all { word -> texts.any { it.contains(word, ignoreCase = true) } }
            }.sortedWith(compareBy(collator) { it.name })
        }
    }
}
