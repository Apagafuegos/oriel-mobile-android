package com.oriel.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oriel.core.FolderChoice
import com.oriel.vault.Arrange
import com.oriel.vault.Folder
import com.oriel.vault.ListedItem

/** How something is for several items. The last two are not saved yet. */
enum class Mark { None, Some, All, Added, Removed }

/** What a tap makes of it. The last one takes the choice back. */
internal fun nextWanted(share: Mark, wanted: Boolean?) = when {
    share == Mark.All -> if (wanted == null) false else null
    wanted == null -> true
    share == Mark.Some && wanted -> false
    else -> null
}

/** The folder, the tags and the star of many items at once. Nothing changes before the user saves. */
@Stable
class ArrangeForm(val items: List<ListedItem>, val folders: List<Folder>, private val known: List<String>) {
    /** `null` leaves them where they are. */
    private var folder by mutableStateOf<FolderChoice?>(null)

    /** Whether all or none will have it, by tag. */
    private val wanted = mutableStateMapOf<String, Boolean>()
    private var wantsFavorite by mutableStateOf<Boolean?>(null)
    val newFolder = TextFieldState()
    val newTag = TextFieldState()
    var isBusy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    /** New ones come last, where the user has just typed. */
    val tags get() = known + wanted.keys.filter { it !in known }.sorted()

    /** Of a folder that is made when the user saves. */
    var newFolderName by mutableStateOf<String?>(null)
        private set
    val isChanged
        get() = folder != null || newFolderName != null || wantsFavorite != null || wanted.isNotEmpty() ||
            newFolder.text.isNotBlank() || newTag.text.isNotBlank()

    private fun share(has: (ListedItem) -> Boolean) = when (items.count(has)) {
        0 -> Mark.None
        items.size -> Mark.All
        else -> Mark.Some
    }

    private fun markOf(share: Mark, wanted: Boolean?) = when (wanted) {
        null -> share
        true -> Mark.Added
        false -> Mark.Removed
    }

    /** An item from the trash may still name a folder that is gone. */
    private fun folderOf(item: ListedItem) = item.folderId?.takeIf { id -> folders.any { it.id == id } }

    private fun folderShare(id: String?) = share { folderOf(it) == id }

    private fun choiceOf(id: String?) = if (id == null) FolderChoice.NoFolder else FolderChoice.Folder(id)

    fun folderMark(id: String?) = when {
        newFolderName != null -> Mark.None
        folder == null -> folderShare(id)
        folder == choiceOf(id) -> Mark.Added
        else -> Mark.None
    }

    fun chooseFolder(id: String?) {
        newFolderName = null
        // Choosing it again takes the choice back. Where all are already, there is nothing to choose.
        val choice = choiceOf(id)
        folder = choice.takeIf { it != folder && folderShare(id) != Mark.All }
    }

    /** Takes what was typed as the folder. Another spelling of a folder is that folder. */
    fun addFolder() {
        val typed = newFolder.text.toString().trim()
        newFolder.clearText()
        if (typed.isEmpty()) return
        val known = folders.find { it.name.equals(typed, ignoreCase = true) }
        folder = null
        newFolderName = typed.takeIf { known == null }
        if (known != null && folderShare(known.id) != Mark.All) folder = choiceOf(known.id)
    }

    fun forgetNewFolder() {
        newFolderName = null
    }

    fun folderCount(id: String?) = items.count { folderOf(it) == id }

    fun tagCount(tag: String) = items.count { tag in it.tags }

    val favoriteCount = items.count(ListedItem::isFavorite)

    private fun tagShare(tag: String) = share { tag in it.tags }

    fun tagMark(tag: String) = markOf(tagShare(tag), wanted[tag])

    fun tapTag(tag: String) = setTag(tag, nextWanted(tagShare(tag), wanted[tag]))

    private fun setTag(tag: String, to: Boolean?) {
        if (to == null) wanted -= tag else wanted[tag] = to
    }

    /** Takes what was typed as a tag. Another spelling of a tag is that tag. */
    fun addTag() {
        val typed = newTag.text.toString().trim()
        newTag.clearText()
        if (typed.isEmpty()) return
        val tag = tags.find { it.equals(typed, ignoreCase = true) } ?: typed
        setTag(tag, if (tagShare(tag) == Mark.All) null else true)
    }

    private val favoriteShare = share(ListedItem::isFavorite)
    val favoriteMark get() = markOf(favoriteShare, wantsFavorite)

    fun tapFavorite() {
        wantsFavorite = nextWanted(favoriteShare, wantsFavorite)
    }

    /** `newFolderId` is the folder that was made for [newFolderName]. */
    fun entered(newFolderId: String?) = Arrange(
        addTags = wanted.filterValues { it }.keys.toList(),
        removeTags = wanted.filterValues { !it }.keys.toList(),
        folder = newFolderId?.let(FolderChoice::Folder) ?: folder,
        isFavorite = wantsFavorite
    )
}
