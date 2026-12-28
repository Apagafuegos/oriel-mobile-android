package com.oriel.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.oriel.agents.Access
import com.oriel.agents.Approval
import com.oriel.agents.AskedLogin
import com.oriel.agents.Lasts
import com.oriel.app.R
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.ListedItem

/**
 * What an agent wants, as this phone knows it. The words of the agent come last and are a quote, so that
 * nobody takes them for something that Oriel says.
 */
@Composable
fun ApprovalScreen(
    approval: Approval,
    /** The logins as they are in the vault, by their IDs. */
    items: Map<String, ListedItem>,
    isBusy: Boolean,
    error: String?,
    onLasting: (Lasts) -> Unit,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onClose: () -> Unit
) = Sheet(top = {
    IconAction(D.drawable.oriel_ic_action_close, stringResource(D.string.oriel_action_cancel), onClose)
    Text(
        text = stringResource(D.string.oriel_agent_request_title, approval.ask.machine.name),
        style = OrielTokens.Typography.heading.toTextStyle(),
        modifier = Modifier
            .padding(start = Space.x5, end = Space.x5, top = Space.x1, bottom = Space.x5)
            .semantics { heading() }
    )
}) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .padding(horizontal = Space.x4)
                .padding(top = Space.x4, bottom = bottomSpace())
        ) {
            Group {
                approval.ask.logins.forEachIndexed { at, login ->
                    if (at > 0) HorizontalDivider(color = Oriel.colors.borderDivider)
                    Wanted(login, items[login.itemId])
                }
            }
            ListTitle(stringResource(R.string.agents_how_long))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.x2),
                modifier = Modifier.padding(horizontal = Space.x4)
            ) {
                for (lasts in Lasts.entries) {
                    ChoiceChip(
                        text = stringResource(lasts.label),
                        isChosen = lasts == approval.lasts,
                        enabled = approval.isPossible(lasts)
                    ) { onLasting(lasts) }
                }
            }
            if (approval.ask.quote.isNotEmpty()) Quote(approval.ask.quote)
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier.padding(top = Space.x6)
            ) {
                ErrorText(error)
                MainButton(stringResource(R.string.agents_allow), isBusy, onClick = onAllow)
                OutlinedButton(
                    onClick = onDeny,
                    shape = RoundedCornerShape(OrielTokens.Radius.md),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) { Text(stringResource(D.string.oriel_agent_request_deny)) }
            }
        }
    }
}

/** One login, where it is sent, and what for. */
@Composable
private fun Wanted(login: AskedLogin, item: ListedItem?) = Row(
    horizontalArrangement = Arrangement.spacedBy(Space.x3),
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Space.x4, vertical = Space.x3)
) {
    if (item != null) ItemMark(item, 44.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.x1)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = login.name,
                style = OrielTokens.Typography.title.toTextStyle(),
                modifier = Modifier.weight(1f, fill = false)
            )
            if (login.isProtected) {
                Icon(
                    painterResource(D.drawable.oriel_ic_state_locked),
                    contentDescription = stringResource(R.string.protected_item),
                    tint = Oriel.colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        // All of them. The user decides about each.
        for (host in login.hosts) Text(host, color = Oriel.colors.textMuted)
        AccessLabel(login.wants, Modifier.padding(top = Space.x1))
    }
}

/** Changing something is more than reading, and looks like it. */
@Composable
private fun AccessLabel(access: Access, modifier: Modifier = Modifier) {
    val color = if (access == Access.Change) Oriel.colors.statusWarningFg else Oriel.colors.textBrand
    val icon = when (access) {
        Access.Read -> D.drawable.oriel_ic_action_reveal
        Access.Change -> D.drawable.oriel_ic_action_edit
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = color)
        Text(
            stringResource(access.label),
            color = color,
            style = OrielTokens.Typography.bodyStrong.toTextStyle()
        )
    }
}

@Composable
private fun Quote(text: String) {
    ListTitle(stringResource(R.string.agents_says))
    Row(
        Modifier
            .padding(horizontal = Space.x4)
            .height(IntrinsicSize.Min)
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(OrielTokens.Radius.full))
                .background(Oriel.colors.borderControl)
        )
        Text(
            text = "“$text”",
            color = Oriel.colors.textMuted,
            fontStyle = FontStyle.Italic,
            modifier = Modifier.padding(start = Space.x3, top = Space.x1, bottom = Space.x1)
        )
    }
}

val Access.label
    get() = when (this) {
        Access.Read -> R.string.agents_read
        Access.Change -> R.string.agents_change
    }

val Lasts.label
    get() = when (this) {
        Lasts.Once -> R.string.agents_once
        Lasts.Today -> R.string.agents_today
        Lasts.Always -> R.string.agents_always
    }
