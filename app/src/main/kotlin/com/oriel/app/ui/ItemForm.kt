package com.oriel.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oriel.vault.CustomField
import com.oriel.vault.CustomKind
import com.oriel.vault.Draft
import com.oriel.vault.Generator
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import com.oriel.vault.Site
import com.oriel.vault.SshPublicKey

/** What the user has entered about an item so far. Only in memory. */
class ItemForm(
    private val draft: Draft,
    /** The user has proven who they are for this item. */
    val isConfirmed: Boolean
) {
    class SiteEntry(private val site: Site) {
        val address = TextFieldState(site.address)

        fun entered() = site.with(address.text.toString().trim())
    }

    class FieldEntry(private val field: CustomField) {
        val name = TextFieldState(field.name)
        val value = TextFieldState(field.value)
        var kind by mutableStateOf(field.kind)

        fun entered() =
            kind?.let { field.with(name.text.toString().trim(), it, value.text.toString()) } ?: field
    }

    val id = draft.id
    val kind = draft.kind
    val name = TextFieldState(draft.name)
    val inputs = draft.inputs.associateWith { TextFieldState(draft[it]) }
    val notes = TextFieldState(draft.notes)
    val sites = mutableStateListOf<SiteEntry>()
    val fields = mutableStateListOf<FieldEntry>()
    var folderId by mutableStateOf(draft.folderId)
    var isProtected by mutableStateOf(draft.isProtected)
    var maker by mutableStateOf<Maker?>(null)

    var isBusy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var needsName by mutableStateOf(false)
    var hasWrongKey by mutableStateOf(false)

    init {
        if (kind == ItemKind.LOGIN) {
            draft.sites.mapTo(sites, ::SiteEntry)
            if (sites.isEmpty()) addSite()
        }
        draft.fields.mapTo(fields, ::FieldEntry)
    }

    fun addSite() = sites.add(SiteEntry(Site("")))

    fun addField() = fields.add(FieldEntry(CustomField("", CustomKind.Text, "")))

    val isChanged get() = !entered().hasSameContentAs(draft)

    /** Marks what is wrong. */
    fun isComplete(): Boolean {
        needsName = name.text.isBlank()
        val key = inputs[Input.PublicKey]?.text?.toString()
        hasWrongKey = key != null && (id == null || key != draft[Input.PublicKey]) &&
            SshPublicKey.read(key) == null
        return !needsName && !hasWrongKey
    }

    fun entered(): Draft = draft.copy().also {
        val typed = name.text.toString()
        if (typed != it.name) it.name = typed.trim()
        for ((input, state) in inputs) it[input] = state.text.toString()
        it.notes = notes.text.toString()
        it.folderId = folderId
        if (isProtected != it.isProtected) it.isProtected = isProtected
        if (kind == ItemKind.LOGIN) {
            it.sites = sites.map(SiteEntry::entered).filter { site -> site.address.isNotEmpty() }
        }
        it.fields = fields.map(FieldEntry::entered)
            .filter { field -> field.kind == null || field.name.isNotEmpty() || field.value.isNotEmpty() }
    }
}

/** The generator, with what it has made last. */
class Maker {
    data class Options(
        val isPhrase: Boolean = false,
        val length: Int = 20,
        val words: Int = 5,
        val hasCapitals: Boolean = true,
        val hasDigits: Boolean = true,
        val hasSymbols: Boolean = true
    )

    var options by mutableStateOf(Options())
        private set
    var made by mutableStateOf(make())
        private set

    fun change(options: Options) {
        this.options = options
        made = make()
    }

    fun again() {
        made = make()
    }

    private fun make() = with(options) {
        if (isPhrase) {
            Generator.passphrase(words)
        } else {
            Generator.password(length, hasCapitals, hasDigits, hasSymbols)
        }
    }

    fun use(field: TextFieldState) = field.setTextAndPlaceCursorAtEnd(made)

    companion object {
        val LENGTHS = listOf(12, 16, 20, 24, 32, 64)
        val WORD_COUNTS = listOf(4, 5, 6, 7, 8)
    }
}
