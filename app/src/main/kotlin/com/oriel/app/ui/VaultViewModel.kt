package com.oriel.app.ui

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.oriel.app.Settings
import com.oriel.security.SecretClipboard
import com.oriel.vault.DetailField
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
    enum class Place { List, Item, Settings, SignIn }

    data class Shown(
        val detail: ItemDetail,
        val revealed: Map<String, String> = emptyMap(),
        val code: TotpCode? = null,
        /** The user has proven who they are for this item. */
        val isConfirmed: Boolean = false
    )

    data class Confirmation(val itemName: String, val isBusy: Boolean = false, val error: String? = null)

    val sync = vault.sync
    private val mutablePlace = MutableStateFlow(Place.List)
    val place = mutablePlace.asStateFlow()
    private val mutableQuery = MutableStateFlow("")
    val query = mutableQuery.asStateFlow()
    private val mutableShown = MutableStateFlow<Shown?>(null)
    val shown = mutableShown.asStateFlow()
    private val mutableConfirmation = MutableStateFlow<Confirmation?>(null)
    val confirmation = mutableConfirmation.asStateFlow()

    /** Short texts for the bottom of the screen. */
    private val mutableNotes = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val notes = mutableNotes.asSharedFlow()

    /** What to do after the confirmation. */
    private var next: (() -> Unit)? = null

    val items = combine(vault.items, query) { items, query -> found(items, query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    init {
        viewModelScope.launch {
            vault.state.filter { it !is VaultState.Unlocked }.collect { clear() }
        }
    }

    private fun clear() {
        mutablePlace.value = Place.List
        mutableQuery.value = ""
        closeItem()
    }

    private fun closeItem() {
        mutableShown.value = null
        mutableConfirmation.value = null
        next = null
    }

    fun search(text: String) {
        mutableQuery.value = text
    }

    fun refresh() = run { vault.sync() }

    fun go(place: Place) {
        mutablePlace.value = place
    }

    fun back() {
        mutablePlace.value = Place.List
        closeItem()
    }

    fun open(id: String) = run {
        val detail = vault.detail(id)
        mutableShown.value = Shown(detail)
        mutablePlace.value = Place.Item
        if (detail.item.kind == ItemKind.SECURE_NOTE && !detail.item.needsConfirmation) {
            detail.fields.find { it.path == NOTES }?.let(::toggle)
        }
        if (detail.fields.any { it.path == TOTP } && !detail.item.needsConfirmation) countDown(id)
    }

    fun toggle(field: DetailField) {
        val shown = mutableShown.value ?: return
        if (field.path in shown.revealed) {
            mutableShown.value = shown.copy(revealed = shown.revealed - field.path)
            return
        }
        confirmed { id, isConfirmed ->
            val secret = vault.withSecret(id, field.path, isConfirmed) { it.decodeToString() }
            change(id) { it.copy(revealed = it.revealed + (field.path to secret)) }
        }
    }

    fun copy(field: DetailField, label: String) {
        if (field.path == TOTP) {
            confirmed { id, isConfirmed -> copy(label, vault.totp(id, isConfirmed).code) }
            return
        }
        val value = field.value
        if (value != null) {
            copy(label, value)
            return
        }
        confirmed { id, isConfirmed ->
            copy(label, vault.withSecret(id, field.path, isConfirmed) { it.decodeToString() })
        }
    }

    private fun copy(label: String, text: String) {
        clipboard.copy(label, text, settings.current.value.clearClipboard)
        // Later versions of Android show this themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            mutableNotes.tryEmit(context.getString(com.oriel.design.R.string.oriel_clipboard_copied, label))
        }
    }

    fun showCode() = confirmed { id, _ -> countDown(id) }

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

    /** Runs `block` with the ID of the open item, after the user has proven who they are if needed. */
    private fun confirmed(block: suspend (id: String, isConfirmed: Boolean) -> Unit) {
        val shown = mutableShown.value ?: return
        val item = shown.detail.item
        if (!item.needsConfirmation || shown.isConfirmed) {
            run { block(item.id, shown.isConfirmed) }
            return
        }
        next = { run { block(item.id, true) } }
        mutableConfirmation.value = Confirmation(item.name)
    }

    fun confirm(password: ByteArray) {
        val asked = mutableConfirmation.value?.takeIf { !it.isBusy } ?: return
        val id = mutableShown.value?.detail?.item?.id ?: return
        mutableConfirmation.value = asked.copy(isBusy = true, error = null)
        viewModelScope.launch {
            try {
                vault.confirm(password)
                change(id) { it.copy(isConfirmed = true) }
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
        const val TOTP = "/data/login/totp"
        const val NOTES = "notes"
        private const val MILLIS = 1000L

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
