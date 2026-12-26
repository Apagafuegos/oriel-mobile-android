package com.oriel.app.ui

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.oriel.app.R
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.Found
import com.oriel.vault.Problem
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Brings the passwords of another password manager here. The file is never copied. */
@HiltViewModel
class ImportViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val scope: CoroutineScope
) : ViewModel() {
    sealed interface Step {
        data object Choose : Step

        /** The file was exported with a password. */
        data object Password : Step

        data class Preview(val found: Found) : Step

        data class Done(
            val count: Int,
            /** Everybody can read the file, unless it has a password. */
            val isReadable: Boolean,
            val canDelete: Boolean,
            /** What is only in the file. */
            val lost: List<String>
        ) : Step

        data class Deleted(val count: Int) : Step
    }

    data class State(
        val step: Step = Step.Choose,
        /** The name of the file. */
        val name: String = "",
        val isBusy: Boolean = false,
        val error: String? = null
    )

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private val mutableHasFile = MutableStateFlow(false)

    /** A file was chosen and not opened yet. It waits here while the vault is locked. */
    val hasFile = mutableHasFile.asStateFlow()
    private var file: Uri? = null
    private var hasPassword = false
    private var work: Job? = null

    init {
        viewModelScope.launch {
            vault.state.filter { it !is VaultState.Unlocked }.collect {
                // Another account does not want it.
                if (it is VaultState.SignedOut) mutableHasFile.value = false
                if (!mutableHasFile.value) reset()
            }
        }
    }

    private fun reset() {
        work?.cancel()
        file = null
        mutable.value = State()
    }

    fun pick(uri: Uri) {
        reset()
        vault.forgetImport()
        file = uri
        mutableHasFile.value = true
    }

    fun open() {
        mutableHasFile.value = false
        viewModelScope.launch {
            val uri = file ?: return@launch
            val name = column(uri, Document.COLUMN_DISPLAY_NAME) { getString(it) }.orEmpty()
            mutable.update { if (file == uri) it.copy(name = name) else it }
        }
        read(null)
    }

    /** Wipes the password. */
    fun read(password: ByteArray?) = run {
        val uri = file ?: return@run
        hasPassword = password != null
        try {
            val found = vault.readImport(bytesOf(uri), password)
            mutable.update { it.copy(step = Step.Preview(found)) }
        } catch (error: VaultException) {
            val asks = error.problem in setOf(Problem.FilePasswordNeeded, Problem.WrongFilePassword)
            mutable.update { it.copy(step = if (asks) Step.Password else Step.Choose) }
            if (error.problem != Problem.FilePasswordNeeded) throw error
        }
    }

    fun import() = run {
        val uri = file ?: return@run
        val lost = (mutable.value.step as? Step.Preview)?.found?.lost.orEmpty()
        val count = try {
            vault.importRead()
        } catch (error: VaultException) {
            mutable.update { it.copy(step = Step.Choose) }
            throw error
        }
        mutable.update { it.copy(step = Step.Done(count, !hasPassword, canDelete(uri), lost)) }
        // Goes on after the user has left.
        scope.launch { vault.sync() }
    }

    fun delete(done: Step.Done) = run {
        val uri = file ?: return@run
        val isDeleted = withContext(Dispatchers.IO) {
            failing(false) { DocumentsContract.deleteDocument(context.contentResolver, uri) }
        }
        // Otherwise the user is asked to do it.
        val next = if (isDeleted) Step.Deleted(done.count) else done.copy(canDelete = false)
        mutable.update { it.copy(step = next) }
    }

    fun leave() {
        reset()
        vault.forgetImport()
    }

    fun clearError() = mutable.update { it.copy(error = null) }

    private fun run(block: suspend () -> Unit) {
        if (mutable.value.isBusy) return
        mutable.update { it.copy(isBusy = true, error = null) }
        work = viewModelScope.launch {
            try {
                block()
                mutable.update { it.copy(isBusy = false) }
            } catch (error: VaultException) {
                mutable.update { it.copy(isBusy = false, error = context.message(error)) }
            }
        }
    }

    private suspend fun bytesOf(uri: Uri) = withContext(Dispatchers.IO) {
        failing(null) { context.contentResolver.openInputStream(uri)?.use { it.readSecret() } }
            ?: throw VaultException(Problem.UnknownFile)
    }

    private suspend fun canDelete(uri: Uri): Boolean {
        val flags = column(uri, Document.COLUMN_FLAGS) { getInt(it) } ?: 0
        return flags and Document.FLAG_SUPPORTS_DELETE != 0
    }

    private suspend fun <T> column(uri: Uri, name: String, read: Cursor.(Int) -> T) =
        withContext(Dispatchers.IO) {
            failing(null) {
                context.contentResolver.query(uri, arrayOf(name), null, null, null)?.use {
                    if (it.moveToFirst()) it.read(0) else null
                }
            }
        }

    /** The app that has the file may be gone, may no longer allow it, or may do it wrong. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun <T> failing(otherwise: T, block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        otherwise
    } catch (_: RuntimeException) {
        otherwise
    }

    private companion object {
        const val START = 64 * 1024
        const val LARGEST = 32 * 1024 * 1024

        /** `null` if it is too large. Leaves no copies behind. */
        fun InputStream.readSecret(): ByteArray? {
            var buffer = ByteArray(START)
            var size = 0
            var count = read(buffer)
            while (count >= 0) {
                size += count
                if (size == buffer.size) {
                    val larger = if (size < LARGEST) buffer.copyOf(size * 2) else null
                    buffer.fill(0)
                    buffer = larger ?: return null
                }
                count = read(buffer, size, buffer.size - size)
            }
            return buffer.copyOf(size).also { buffer.fill(0) }
        }
    }
}

@Composable
fun ImportScreen(model: ImportViewModel, onChooseFile: () -> Unit, onBack: () -> Unit, onDone: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    fun leave() {
        model.leave()
        onBack()
    }

    fun finish() {
        model.leave()
        onDone()
    }
    BackHandler(onBack = ::leave)
    Sheet(top = {
        BackBar(::leave)
        Text(
            text = stringResource(R.string.import_title),
            style = OrielTokens.Typography.display.toTextStyle(),
            modifier = Modifier
                .padding(start = Space.x5, end = Space.x5, top = Space.x1, bottom = Space.x5)
                .semantics { heading() }
        )
    }) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x4),
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(horizontal = Space.x4)
                    .padding(top = Space.x5, bottom = bottomSpace())
                    .animateContentSize(Motion.small())
            ) {
                when (val step = state.step) {
                    ImportViewModel.Step.Choose -> Choose(state, onChooseFile)

                    ImportViewModel.Step.Password -> FilePassword(state, model)

                    is ImportViewModel.Step.Preview -> Preview(
                        step.found,
                        state,
                        model,
                        onChooseFile,
                        ::leave
                    )

                    is ImportViewModel.Step.Done -> Done(step, state, model, ::finish)

                    is ImportViewModel.Step.Deleted -> Deleted(step.count, ::finish)
                }
            }
        }
    }
}

@Composable
private fun Choose(state: ImportViewModel.State, onChooseFile: () -> Unit) {
    Text(stringResource(R.string.import_sources), color = Oriel.colors.textMuted)
    ErrorText(state.error)
    MainButton(stringResource(R.string.import_choose), state.isBusy, onClick = onChooseFile)
}

@Composable
private fun FilePassword(state: ImportViewModel.State, model: ImportViewModel) {
    val password = remember { TextFieldState() }
    OnTyping(password, action = model::clearError)
    fun submit() {
        if (password.text.isNotEmpty()) model.read(password.toBytes())
    }
    SecretField(
        state = password,
        label = stringResource(R.string.import_password),
        modifier = Modifier.shakeOn(state.error),
        imeAction = ImeAction.Go,
        isError = state.error != null,
        onDone = { submit() }
    )
    ErrorText(state.error)
    MainButton(
        text = stringResource(D.string.oriel_action_continue),
        isBusy = state.isBusy,
        enabled = password.text.isNotEmpty(),
        onClick = ::submit
    )
}

@Composable
private fun ColumnScope.Preview(
    found: Found,
    state: ImportViewModel.State,
    model: ImportViewModel,
    onChooseFile: () -> Unit,
    onCancel: () -> Unit
) {
    if (found.kinds.isEmpty() && found.lost.isEmpty()) {
        Text(stringResource(R.string.import_nothing))
        MainButton(stringResource(R.string.import_choose), state.isBusy, onClick = onChooseFile)
        return
    }
    FileName(state.name)
    Group {
        for ((kind, count) in found.kinds) CountRow(kind.icon, stringResource(kind.pluralName), count)
        if (found.known > 0) {
            CountRow(
                D.drawable.oriel_ic_action_copied,
                stringResource(R.string.import_known),
                found.known,
                false
            )
        }
        LostRow(found.lost)
    }
    if (found.kinds.isEmpty()) {
        MainButton(stringResource(R.string.import_choose), state.isBusy, onClick = onChooseFile)
        return
    }
    MainButton(stringResource(R.string.import_action), state.isBusy, onClick = model::import)
    LinkButton(
        stringResource(D.string.oriel_action_cancel),
        Modifier.align(Alignment.CenterHorizontally),
        onCancel
    )
}

@Composable
private fun CountRow(
    @DrawableRes icon: Int,
    label: String,
    count: Int,
    isNew: Boolean = true,
    note: String = ""
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x4),
    modifier = Modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {}
        .heightIn(min = 52.dp)
        .padding(horizontal = Space.x4, vertical = Space.x2)
) {
    val muted = Oriel.colors.textMuted
    val color = if (isNew) Oriel.colors.textDefault else muted
    Icon(
        painterResource(icon),
        contentDescription = null,
        tint = if (isNew) Oriel.colors.textBrand else muted,
        modifier = Modifier.size(22.dp)
    )
    Column(Modifier.weight(1f)) {
        Text(label, color = color)
        if (note.isNotEmpty()) {
            Text(note, color = muted, style = OrielTokens.Typography.caption.toTextStyle())
        }
    }
    Text(count.toString(), color = color)
}

@Composable
private fun ColumnScope.Done(
    step: ImportViewModel.Step.Done,
    state: ImportViewModel.State,
    model: ImportViewModel,
    onDone: () -> Unit
) {
    Imported(step.count)
    if (step.lost.isNotEmpty()) Group { LostRow(step.lost) }
    val asksToDelete = step.isReadable && step.canDelete
    if (step.isReadable) {
        if (step.lost.isNotEmpty()) {
            Text(stringResource(R.string.import_rescue))
        } else if (asksToDelete) {
            Text(stringResource(D.string.oriel_import_delete_file))
        }
        if (asksToDelete) {
            FileName(state.name)
        } else {
            Text(stringResource(R.string.import_manual, state.name))
        }
    }
    if (!asksToDelete) {
        MainButton(stringResource(R.string.done), isBusy = false, onClick = onDone)
        return
    }
    MainButton(stringResource(R.string.import_delete), state.isBusy) { model.delete(step) }
    LinkButton(
        stringResource(R.string.done),
        Modifier.align(Alignment.CenterHorizontally),
        onDone
    )
}

@Composable
private fun FileName(name: String) {
    if (name.isEmpty()) return
    Text(name, color = Oriel.colors.textMuted, style = OrielTokens.Typography.caption.toTextStyle())
}

/** How much cannot be imported, and its names. */
@Composable
private fun LostRow(lost: List<String>) {
    if (lost.isEmpty()) return
    CountRow(
        D.drawable.oriel_ic_action_close,
        stringResource(R.string.import_lost),
        lost.size,
        isNew = false,
        note = lost.filter(String::isNotEmpty).joinToString()
    )
}

@Composable
private fun Deleted(count: Int, onDone: () -> Unit) {
    Imported(count)
    Text(stringResource(R.string.import_deleted))
    MainButton(stringResource(R.string.done), isBusy = false, onClick = onDone)
}

@Composable
private fun Imported(count: Int) = Text(
    text = pluralStringResource(D.plurals.oriel_import_items_imported, count, count),
    style = OrielTokens.Typography.heading.toTextStyle(),
    modifier = Modifier.semantics { heading() }
)
