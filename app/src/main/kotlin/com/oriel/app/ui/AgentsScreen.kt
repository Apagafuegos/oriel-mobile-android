package com.oriel.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.agents.Act
import com.oriel.agents.Active
import com.oriel.agents.AgentHolder
import com.oriel.agents.Ask
import com.oriel.agents.Entry
import com.oriel.agents.Link
import com.oriel.agents.Machine
import com.oriel.app.Preferences
import com.oriel.app.R
import com.oriel.app.agents.ApprovalActivity
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.AgentLogin
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun AgentsScreen(
    onBack: () -> Unit,
    model: AgentsViewModel = hiltViewModel(),
    setup: AgentSetupViewModel = hiltViewModel()
) {
    val step by setup.step.collectAsStateWithLifecycle()
    val choices by setup.logins.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val phone by model.phone.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The user may have come back from the settings of the phone.
    LifecycleResumeEffect(Unit) {
        model.refresh()
        onPauseOrDispose {}
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.refresh()
    }
    step?.let {
        return AddMachinePage(
            it,
            AddMachineActions(
                onClose = setup::close,
                onName = setup::connect,
                onCopy = setup::copy,
                onAnswer = setup::answer
            )
        )
    }
    choices?.let {
        val shared = state.logins.map { login -> login.itemId }.toSet()
        return ChooseLoginsPage(it, shared, setup::share, setup::close)
    }
    AgentsPage(
        state = state,
        preferences = preferences,
        phone = phone,
        actions = AgentsActions(
            onBack = onBack,
            onTurn = {
                model.turn(it)
                // Without it, nobody sees that an agent asks for something.
                if (it && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !phone.showsNotices) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onStop = model::stop,
            onBattery = {
                context.open(AgentsViewModel.batterySettings(context, phone.isUnrestricted))
            },
            onNotices = { context.open(AgentsViewModel.noticeSettings(context)) },
            onPush = model::togglePush,
            onOpen = { context.startActivity(ApprovalActivity.intent(context, it.id)) },
            onEnd = { model.end(it.grant.id) },
            onRemove = { model.remove(it.id) },
            onAdd = setup::add,
            onChoose = setup::choose,
            onUnshare = { setup.share(it, isShared = false) }
        )
    )
}

/** Never the first thing on a line. */
private const val DOT = "\u00A0· "

class AgentsActions(
    val onBack: () -> Unit = {},
    val onTurn: (Boolean) -> Unit = {},
    val onStop: () -> Unit = {},
    val onBattery: () -> Unit = {},
    val onNotices: () -> Unit = {},
    val onPush: () -> Unit = {},
    val onOpen: (Ask) -> Unit = {},
    val onEnd: (Active) -> Unit = {},
    val onRemove: (Machine) -> Unit = {},
    val onAdd: () -> Unit = {},
    val onChoose: () -> Unit = {},
    val onUnshare: (AgentLogin) -> Unit = {}
)

@Composable
fun AgentsPage(
    state: AgentHolder.State,
    preferences: Preferences,
    phone: AgentsViewModel.Phone,
    actions: AgentsActions
) = Sheet(top = {
    BackBar(actions.onBack)
    Text(
        text = stringResource(R.string.agents),
        style = OrielTokens.Typography.display.toTextStyle(),
        modifier = Modifier
            .padding(start = Space.x5, end = Space.x5, top = Space.x1, bottom = Space.x5)
            .semantics { heading() }
    )
}) {
    var removing by remember { mutableStateOf<Machine?>(null) }
    var filter by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        contentPadding = PaddingValues(start = Space.x4, end = Space.x4, bottom = bottomSpace()),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize()
    ) {
        if (preferences.servesAgents || state.approvals.isNotEmpty()) {
            item(key = "stop") { StopButton(actions.onStop) }
        }
        if (state.asks.isNotEmpty()) {
            title("waiting", R.string.agents_waiting)
            item(key = "asks") {
                Group { for (ask in state.asks) Waiting(ask) { actions.onOpen(ask) } }
            }
        }
        item(key = "serving") { Serving(state, preferences, phone, actions) }
        if (state.approvals.isNotEmpty()) {
            title("allowed", R.string.agents_allowed)
            item(key = "approvals") {
                Group {
                    for (it in state.approvals) {
                        val machine = state.machines.find { one -> one.id == it.grant.machineId }
                        Allowed(it, machine?.name.orEmpty()) { actions.onEnd(it) }
                    }
                }
            }
        }
        title("machines", R.string.agents_machines)
        item(key = "paired") {
            Group {
                for (it in state.machines) Paired(it) { removing = it }
                ActionRow(
                    D.drawable.oriel_ic_action_add,
                    stringResource(R.string.agents_add),
                    actions.onAdd
                )
            }
        }
        title("shared", R.string.agents_logins)
        item(key = "logins") {
            Group {
                for (it in state.logins) Shared(it) { actions.onUnshare(it) }
                ActionRow(
                    D.drawable.oriel_ic_action_add,
                    stringResource(R.string.agents_choose),
                    actions.onChoose
                )
            }
        }
        if (state.entries.isNotEmpty()) record(state.entries, filter) { filter = it }
    }
    removing?.let {
        AskDialog(
            question = stringResource(R.string.agents_remove, it.name),
            action = stringResource(R.string.agents_remove_action),
            onCancel = { removing = null },
            onConfirm = {
                removing = null
                actions.onRemove(it)
            }
        )
    }
}

private fun LazyListScope.title(key: String, text: Int) = item(key = key) {
    Row(Modifier.fillMaxWidth()) { ListTitle(stringResource(text)) }
}

@Composable
private fun StopButton(onClick: () -> Unit) = Button(
    onClick = onClick,
    shape = RoundedCornerShape(OrielTokens.Radius.md),
    colors = ButtonDefaults.buttonColors(
        containerColor = Oriel.colors.statusDangerFg,
        contentColor = Oriel.colors.surfaceRaised
    ),
    modifier = Modifier
        .padding(top = Space.x4)
        .fillMaxWidth()
        .heightIn(min = 52.dp)
) {
    Icon(painterResource(D.drawable.oriel_ic_action_stop_agent), null, Modifier.size(20.dp))
    Text(stringResource(R.string.agents_stop), Modifier.padding(start = Space.x2))
}

@Composable
private fun Serving(
    state: AgentHolder.State,
    preferences: Preferences,
    phone: AgentsViewModel.Phone,
    actions: AgentsActions
) = Group(Modifier.padding(top = Space.x4)) {
    val isOn = preferences.servesAgents
    SwitchRow(
        icon = D.drawable.oriel_ic_state_agent_active,
        label = stringResource(R.string.agents_serve),
        note = if (isOn) statusOf(state) else null,
        isOn = isOn,
        onChange = { actions.onTurn(!isOn) }
    )
    if (isOn) {
        OnOffRow(
            icon = R.drawable.battery,
            label = stringResource(R.string.agents_battery),
            isOn = phone.isUnrestricted,
            onClick = actions.onBattery
        )
        if (!phone.showsNotices) {
            OnOffRow(
                icon = D.drawable.oriel_ic_state_warning,
                label = stringResource(R.string.agents_notifications),
                isOn = false,
                onClick = actions.onNotices
            )
        }
        if (phone.hasDistributor || preferences.usesUnifiedPush) {
            SwitchRow(
                icon = R.drawable.bell,
                label = stringResource(R.string.agents_push),
                isOn = preferences.usesUnifiedPush,
                onChange = actions.onPush
            )
        }
    }
}

@Composable
private fun statusOf(state: AgentHolder.State): String {
    val machine = state.serving
    return when (state.link) {
        is Link.Online if machine != null -> stringResource(R.string.agents_serving, machine.name)
        is Link.Online -> stringResource(R.string.agents_ready)
        Link.NoNetwork, is Link.Waiting -> stringResource(R.string.agents_offline)
        Link.SignInNeeded -> stringResource(D.string.oriel_error_session_expired)
        else -> stringResource(R.string.agents_connecting)
    }
}

/** Something with a name, what there is to know about it, and one button. */
@Composable
fun Line(title: String, note: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) =
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(start = Space.x4, end = Space.x1)
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = Space.x2)
        ) {
            Text(title, style = OrielTokens.Typography.bodyStrong.toTextStyle())
            Text(note, color = Oriel.colors.textMuted, style = OrielTokens.Typography.caption.toTextStyle())
        }
        action()
    }

@Composable
private fun Waiting(ask: Ask, onClick: () -> Unit) = Line(
    title = ask.logins.joinToString { it.name },
    note = ask.machine.name,
    modifier = Modifier.clickable(onClick = onClick)
) {
    Icon(
        painterResource(D.drawable.oriel_ic_action_forward),
        contentDescription = null,
        tint = Oriel.colors.textMuted,
        modifier = Modifier
            .padding(end = Space.x3)
            .size(22.dp)
    )
}

@Composable
private fun Allowed(approval: Active, machine: String, onEnd: () -> Unit) = Line(
    title = approval.loginName,
    note = listOf(
        machine,
        stringResource(approval.grant.access.label),
        stringResource(approval.lasts.label)
    ).joinToString(DOT)
) {
    IconAction(
        D.drawable.oriel_ic_action_close,
        stringResource(R.string.agents_end, approval.loginName),
        onEnd
    )
}

@Composable
private fun Paired(machine: Machine, onRemove: () -> Unit) = Line(
    title = machine.name,
    note = stringResource(R.string.agents_paired_on, dateOf(machine.pairedAt))
) {
    IconAction(D.drawable.oriel_ic_action_close, stringResource(R.string.remove, machine.name), onRemove)
}

@Composable
private fun Shared(login: AgentLogin, onRemove: () -> Unit) = Line(
    title = login.name,
    note = login.hosts.joinToString()
) {
    IconAction(D.drawable.oriel_ic_action_close, stringResource(R.string.remove, login.name), onRemove)
}

/** What has happened, also for one machine or one login alone. */
private fun LazyListScope.record(entries: List<Entry>, filter: String?, onFilter: (String?) -> Unit) {
    title("record", R.string.agents_record)
    val names = (entries.mapNotNull { it.machine } + entries.mapNotNull { it.login }).distinctBy { it.id }
    if (names.size > 1) {
        item(key = "filters") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.x2),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = Space.x2)
            ) {
                ChoiceChip(stringResource(R.string.agents_everything), filter == null) { onFilter(null) }
                for (name in names) {
                    ChoiceChip(name.name, filter == name.id) { onFilter(name.id) }
                }
            }
        }
    }
    val shown = entries.filter { filter == null || it.machine?.id == filter || it.login?.id == filter }
    items(shown) { Happened(it) }
}

@Composable
private fun Happened(entry: Entry) {
    val act = entry.act
    val facts = when (act) {
        is Act.Request -> listOfNotNull(
            "${act.method} ${act.host}${act.path}",
            act.status?.toString() ?: stringResource(R.string.agents_refused),
            act.removed.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.agents_hidden, it, it) }
        )

        is Act.Signed -> listOf("SSH ${act.host}")

        is Act.Approved -> listOf(
            stringResource(R.string.agents_was_allowed),
            stringResource(act.access.label),
            stringResource(act.lasts.label)
        )

        Act.Denied -> listOf(stringResource(R.string.agents_denied))

        Act.Ended -> listOf(stringResource(R.string.agents_ended))

        Act.Stopped -> emptyList()

        Act.CutOff -> emptyList()
    }
    val title = when (act) {
        Act.Stopped -> stringResource(R.string.agents_stopped)
        Act.CutOff -> stringResource(R.string.agents_cut_off)
        else -> entry.login?.name ?: entry.machine?.name.orEmpty()
    }
    val from = entry.machine?.name.takeIf { entry.login != null }
    val origin = listOfNotNull(from, timeOf(entry.at))
    // Addresses are long. What comes after them has its own line.
    Line(
        title,
        listOf(facts, origin).filter {
            it.isNotEmpty()
        }.joinToString("\n") { it.joinToString(DOT) }
    )
}

private fun dateOf(millis: Long): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(millis))

/** With the day, if it was not today. */
private fun timeOf(millis: Long): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val isToday = at.toLocalDate() == LocalDate.now(at.zone)
    val format = if (isToday) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    } else {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
    }
    return format.format(at)
}
