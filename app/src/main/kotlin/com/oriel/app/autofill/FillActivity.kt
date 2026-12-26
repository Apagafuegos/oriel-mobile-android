package com.oriel.app.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.autofill.AutofillManager
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.R
import com.oriel.app.ui.AskDialog
import com.oriel.app.ui.ConfirmDialog
import com.oriel.app.ui.IconAction
import com.oriel.app.ui.ItemMark
import com.oriel.app.ui.ListTitle
import com.oriel.app.ui.Making
import com.oriel.app.ui.Oriel
import com.oriel.app.ui.SearchBar
import com.oriel.app.ui.Sheet
import com.oriel.app.ui.Signs
import com.oriel.app.ui.bottomSpace
import com.oriel.app.ui.secondLine
import com.oriel.app.ui.toTextStyle
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.ListedItem
import com.oriel.vault.VaultState
import dagger.hilt.android.AndroidEntryPoint

/** Answers one suggestion of autofill. Shows nothing if there is nothing to ask. */
@AndroidEntryPoint
class FillActivity : QuickActivity() {
    private val model: FillViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (vault.state.value is VaultState.Locked) model.wasLocked = true
    }

    @Composable
    override fun Content() {
        val state by model.state.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) {
            val ask = intent.getBundleExtra(ASK) ?: return@LaunchedEffect finish()
            model.start(Ask.of(ask), intent.getStringExtra(ITEM))
        }
        LaunchedEffect(state.answer, state.isOver) {
            state.answer?.let(::answer)
            if (state.isOver) finish()
        }
        if (state.answer != null || state.isOver) return
        state.choices?.let { Picker(it, state.note, model, onClose = ::finish) }
        state.making?.let { NewPassword(it, model, onClose = ::finish) }
        state.warning?.let {
            AskDialog(
                question = it.text,
                action = it.action,
                detail = listOfNotNull(it.item.secondLine, it.appId).joinToString("\n"),
                isWarning = it.isWarning,
                onCancel = model::refuse,
                onConfirm = model::accept
            )
        }
        state.confirmation?.let {
            ConfirmDialog(it, model::confirm, model::clearError, model::cancelConfirmation)
        }
    }

    private fun answer(filled: Dataset) {
        val answer = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, filled)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The next time, it has to ask again.
            answer.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET, true)
        }
        setResult(RESULT_OK, answer)
        finish()
    }

    companion object {
        private const val ASK = "ask"
        private const val ITEM = "item"

        fun intent(context: Context, code: Int, ask: Ask, itemId: String?): PendingIntent {
            val intent = Intent(
                context,
                FillActivity::class.java
            ).putExtra(ASK, ask.toBundle()).putExtra(ITEM, itemId)
            return PendingIntent.getActivity(context, code, intent, ONE_USE)
        }
    }
}

@Composable
private fun Picker(choices: FillViewModel.Choices, note: String?, model: FillViewModel, onClose: () -> Unit) =
    Sheet(top = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = Space.x1, end = Space.x4, top = Space.x1)
        ) {
            IconAction(
                D.drawable.oriel_ic_action_close,
                stringResource(D.string.oriel_action_cancel),
                onClose
            )
            Text(
                text = choices.target,
                style = OrielTokens.Typography.heading.toTextStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = Space.x2)
                    .semantics { heading() }
            )
        }
        SearchBar(choices.query, model::search)
    }) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = PaddingValues(bottom = bottomSpace())
        ) {
            if (note != null) item(key = "note") { Note(note) }
            if (choices.query.isEmpty()) {
                if (choices.likely.isNotEmpty()) {
                    item(key = "likely") { ListTitle(stringResource(R.string.suggestions)) }
                }
                items(choices.likely, key = { it.id }) { Choice(it, model::choose) }
                if (choices.others.isNotEmpty()) {
                    item(key = "others") { ListTitle(stringResource(R.string.all_logins)) }
                }
                items(choices.others, key = { it.id }) { Choice(it, model::choose) }
            } else {
                val found = choices.found
                if (found.isEmpty()) {
                    item(key = "nothing") { Note(stringResource(R.string.nothing_found, choices.query)) }
                }
                items(found, key = { it.id }) { Choice(it, model::choose) }
            }
            if (choices.likely.isEmpty() && choices.others.isEmpty()) {
                item(key = "empty") { Note(stringResource(R.string.empty_vault)) }
            }
        }
    }

@Composable
private fun Note(text: String) = Text(
    text = text,
    color = Oriel.colors.textMuted,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Space.x4, vertical = Space.x4)
)

@Composable
private fun Choice(item: ListedItem, onChoose: (ListedItem) -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x3),
    modifier = Modifier
        .fillMaxWidth()
        .clickable { onChoose(item) }
        .heightIn(min = 64.dp)
        .padding(horizontal = Space.x4, vertical = Space.x2)
) {
    ItemMark(item, 40.dp)
    Column(Modifier.weight(1f)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = item.name,
                style = OrielTokens.Typography.bodyStrong.toTextStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Signs(item)
        }
        item.secondLine?.let {
            Text(it, color = Oriel.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewPassword(making: FillViewModel.Making, model: FillViewModel, onClose: () -> Unit) =
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberBottomSheetState(
            SheetValue.Hidden,
            setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        containerColor = Oriel.colors.surfaceBase
    ) {
        var isReplacing by remember { mutableStateOf(making.replaces != null) }
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.x3),
            modifier = Modifier
                .background(Oriel.colors.surfaceBase)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.x4)
                .padding(bottom = Space.x4)
        ) {
            Text(
                text = stringResource(R.string.new_password_for, making.target),
                style = OrielTokens.Typography.heading.toTextStyle(),
                modifier = Modifier.semantics { heading() }
            )
            making.replaces?.let {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.x3),
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(isReplacing, role = Role.Switch) { on -> isReplacing = on }
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.save_in, it.name), Modifier.weight(1f))
                    Switch(isReplacing, onCheckedChange = null)
                }
            }
            Making(making.maker) { model.use(making, isReplacing) }
        }
    }
