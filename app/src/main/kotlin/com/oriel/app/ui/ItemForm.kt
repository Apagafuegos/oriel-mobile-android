package com.oriel.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
    var isFavorite by mutableStateOf(draft.isFavorite)
    val tags = mutableStateListOf<String>().apply { addAll(draft.tags) }

    /** One that is being typed. */
    val newTag = TextFieldState()
    var isProtected by mutableStateOf(draft.isProtected)
    var maker by mutableStateOf<Maker?>(null)

    var isBusy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var needsName by mutableStateOf(false)
    var hasWrongKey by mutableStateOf(false)

    /** Goes up every time that something is wrong, to bring it into view. */
    var refusals by mutableIntStateOf(0)
        private set

    init {
        if (kind == ItemKind.LOGIN) {
            draft.sites.mapTo(sites, ::SiteEntry)
            if (sites.isEmpty()) addSite()
        }
        draft.fields.mapTo(fields, ::FieldEntry)
    }

    fun addSite() = sites.add(SiteEntry(Site("")))

    fun addField() = fields.add(FieldEntry(CustomField("", CustomKind.Text, "")))

    /** Takes what was typed as a tag. */
    fun addTag() {
        val tag = newTag.text.toString().trim()
        if (tag.isNotEmpty() && tag !in tags) tags += tag
        newTag.clearText()
    }

    val isChanged get() = !entered().hasSameContentAs(draft)

    /** Marks what is wrong. */
    fun isComplete(): Boolean {
        needsName = name.text.isBlank()
        val key = inputs[Input.PublicKey]?.text?.toString()
        hasWrongKey = key != null && (id == null || key != draft[Input.PublicKey]) &&
            SshPublicKey.read(key) == null
        val isComplete = !needsName && !hasWrongKey
        if (!isComplete) refusals += 1
        return isComplete
    }

    /** Closing it again brings back what was there, unless the user has typed something else. */
    fun toggleMaker() {
        val password = inputs.getValue(Input.Password)
        val open = maker
        if (open == null) {
            maker = Maker(password)
        } else {
            open.undo()
            maker = null
        }
    }

    fun entered(): Draft = draft.copy().also {
        val typed = name.text.toString()
        if (typed != it.name) it.name = typed.trim()
        for ((input, state) in inputs) it[input] = state.text.toString()
        it.notes = notes.text.toString()
        it.folderId = folderId
        if (isFavorite != it.isFavorite) it.isFavorite = isFavorite
        it.tags = (tags + newTag.text.toString().trim()).filter(String::isNotEmpty).distinct()
        if (isProtected != it.isProtected) it.isProtected = isProtected
        if (kind == ItemKind.LOGIN) {
            it.sites = sites.map(SiteEntry::entered).filter { site -> site.address.isNotEmpty() }
        }
        it.fields = fields.map(FieldEntry::entered)
            .filter { field -> field.kind == null || field.name.isNotEmpty() || field.value.isNotEmpty() }
    }
}

/**
 * The generator. A field that was empty has what it shows. A password that is already there stays
 * until the user takes the new one.
 */
class Maker(private val field: TextFieldState) {
    data class Options(
        val isPhrase: Boolean = false,
        val length: Int = 20,
        val words: Int = 6,
        val hasCapitals: Boolean = true,
        val hasDigits: Boolean = true,
        val hasSymbols: Boolean = true
    )

    var options by mutableStateOf(Options())
        private set
    var made by mutableStateOf(make())
        private set

    private val before = field.text.toString()
    val isLive = before.isEmpty()

    init {
        show()
    }

    fun change(options: Options) {
        this.options = options
        again()
    }

    fun again() {
        made = make()
        show()
    }

    fun use() {
        if (!isLive) fill(made)
    }

    fun undo() {
        if (isLive && field.text.contentEquals(made)) fill(before)
    }

    private fun show() {
        if (isLive) fill(made)
    }

    private fun fill(text: String) = field.setTextAndPlaceCursorAtEnd(text)

    private fun make() = with(options) {
        if (isPhrase) {
            Generator.passphrase(words)
        } else {
            Generator.password(length, hasCapitals, hasDigits, hasSymbols)
        }
    }

    companion object {
        val LENGTHS = listOf(12, 16, 20, 24, 32, 64)
        val WORD_COUNTS = listOf(4, 5, 6, 7, 8)
    }
}
