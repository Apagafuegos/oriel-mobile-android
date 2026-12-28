package com.oriel.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.oriel.app.R
import com.oriel.app.ui.AgentSetupViewModel.Step
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.AgentLogin

class AddMachineActions(
    val onClose: () -> Unit = {},
    val onName: (String) -> Unit = {},
    val onCopy: () -> Unit = {},
    val onAnswer: (Boolean) -> Unit = {}
)

/** From the name to the words that the user compares. */
@Composable
fun AddMachinePage(step: Step, actions: AddMachineActions) {
    BackHandler(onBack = actions.onClose)
    SetupPage(R.string.agents_add, actions.onClose) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.x4),
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = Space.x4, end = Space.x4, top = Space.x5, bottom = bottomSpace())
        ) {
            when (step) {
                is Step.Naming -> Naming(step, actions.onName)
                is Step.Waiting -> Command(step, actions.onCopy)
                is Step.Comparing -> Words(step, actions.onAnswer)
            }
        }
    }
}

@Composable
private fun Naming(step: Step.Naming, onName: (String) -> Unit) {
    val name = rememberTextFieldState(step.name)
    val typed = name.text.trim().toString()
    PlainField(
        state = name,
        label = stringResource(R.string.item_name),
        keyboard = KeyboardType.Text,
        imeAction = ImeAction.Done,
        takesFocus = step.error == null,
        onDone = { if (typed.isNotEmpty()) onName(typed) }
    )
    ErrorText(step.error)
    MainButton(
        text = stringResource(D.string.oriel_action_continue),
        isBusy = false,
        enabled = typed.isNotEmpty()
    ) { onName(typed) }
}

@Composable
private fun Command(step: Step.Waiting, onCopy: () -> Unit) {
    Text(stringResource(R.string.agents_run))
    Group {
        Text(
            text = step.command.orEmpty(),
            style = OrielTokens.Typography.secret.toTextStyle().copy(fontFamily = Oriel.mono),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .padding(Space.x4)
        )
    }
    MainButton(
        text = stringResource(if (step.isCopied) R.string.copied else D.string.oriel_action_copy),
        isBusy = step.command == null,
        onClick = onCopy
    )
}

@Composable
private fun ColumnScope.Words(step: Step.Comparing, onAnswer: (Boolean) -> Unit) {
    var isAnswered by rememberSaveable { mutableStateOf(false) }
    Text(
        text = stringResource(R.string.agents_compare, step.name),
        style = OrielTokens.Typography.title.toTextStyle(),
        modifier = Modifier.semantics { heading() }
    )
    Group {
        for (word in step.words) {
            Text(
                text = word,
                style = OrielTokens.Typography.title.toTextStyle().copy(fontFamily = Oriel.mono),
                modifier = Modifier.padding(horizontal = Space.x4, vertical = Space.x2)
            )
        }
    }
    MainButton(stringResource(R.string.agents_same), isBusy = isAnswered) {
        isAnswered = true
        onAnswer(true)
    }
    if (!isAnswered) {
        LinkButton(
            stringResource(R.string.agents_different),
            Modifier.align(Alignment.CenterHorizontally)
        ) { onAnswer(false) }
    }
}

/** What agents may ask for. */
@Composable
fun ChooseLoginsPage(
    logins: List<AgentLogin>,
    shared: Set<String>,
    onShare: (AgentLogin, Boolean) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)
    var query by rememberSaveable { mutableStateOf("") }
    SetupPage(R.string.agents_logins, onClose, below = { SearchBar(query) { query = it } }) {
        val found = logins.filter { login ->
            login.name.contains(query, ignoreCase = true) ||
                login.hosts.any { it.contains(query, ignoreCase = true) }
        }
        LazyColumn(
            contentPadding = PaddingValues(top = Space.x3, bottom = bottomSpace()),
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            if (found.isEmpty()) {
                item {
                    Text(
                        text = if (query.isEmpty()) {
                            stringResource(R.string.agents_no_logins)
                        } else {
                            stringResource(R.string.nothing_found, query)
                        },
                        color = Oriel.colors.textMuted,
                        modifier = Modifier.padding(Space.x4)
                    )
                }
            }
            items(found, key = { it.itemId }) { login ->
                val isShared = login.itemId in shared
                Choice(login, isShared) { onShare(login, !isShared) }
            }
        }
    }
}

@Composable
private fun Choice(login: AgentLogin, isShared: Boolean, onChange: () -> Unit) = Line(
    title = login.name,
    note = login.hosts.joinToString(),
    modifier = Modifier.toggleable(isShared, role = Role.Checkbox, onValueChange = { onChange() })
) {
    Checkbox(isShared, onCheckedChange = null, modifier = Modifier.padding(horizontal = Space.x3))
}

@Composable
private fun SetupPage(
    title: Int,
    onClose: () -> Unit,
    below: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) = Sheet(
    top = {
        BackBar(onClose)
        Text(
            text = stringResource(title),
            style = OrielTokens.Typography.display.toTextStyle(),
            modifier = Modifier
                .padding(start = Space.x5, end = Space.x5, top = Space.x1, bottom = Space.x5)
                .semantics { heading() }
        )
        below()
    },
    content = content
)
