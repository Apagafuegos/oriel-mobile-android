package com.oriel.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.R
import com.oriel.app.ui.VaultViewModel.Place
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.SyncState
import com.oriel.vault.VaultState

@Composable
fun VaultScreens(vault: VaultState.Unlocked, model: VaultViewModel = hiltViewModel()) {
    val place by model.place.collectAsStateWithLifecycle()
    val shown by model.shown.collectAsStateWithLifecycle()
    val notes = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.notes.collect {
            notes.currentSnackbarData?.dismiss()
            notes.showSnackbar(it)
        }
    }
    BackHandler(enabled = place != Place.List && place != Place.SignIn, onBack = model::back)
    if (place == Place.SignIn) {
        SignInScreen(vault.server, vault.email, onBack = model::back)
        return
    }
    Scaffold(
        snackbarHost = { SnackbarHost(notes) },
        containerColor = Oriel.colors.surfaceBase,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { insets ->
        val item = shown
        when {
            place == Place.Settings -> SettingsScreen(vault, insets, model::back)
            place == Place.Item && item != null -> DetailScreen(item, insets, model)
            else -> VaultList(insets, model)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultList(insets: PaddingValues, model: VaultViewModel) {
    val items by model.items.collectAsStateWithLifecycle()
    val query by model.query.collectAsStateWithLifecycle()
    val sync by model.sync.collectAsStateWithLifecycle()
    BackHandler(enabled = query.isNotEmpty()) { model.search("") }
    Column(
        Modifier
            .fillMaxSize()
            .padding(insets)
    ) {
        SearchBar(query, model)
        SyncLine(sync, onSignIn = { model.go(Place.SignIn) })
        PullToRefreshBox(
            isRefreshing = sync == SyncState.Syncing,
            onRefresh = { model.refresh() },
            modifier = Modifier.fillMaxSize()
        ) {
            val all = items ?: return@PullToRefreshBox
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.x6)) {
                if (all.isEmpty() && sync != SyncState.Syncing) item { Nothing(query) }
                val favorites = if (query.isEmpty()) all.filter { it.isFavorite } else emptyList()
                if (favorites.isNotEmpty()) {
                    item { ListTitle(stringResource(R.string.favorites)) }
                    items(favorites, key = { "favorite ${it.id}" }) { ItemRow(it) { model.open(it.id) } }
                    item { ListTitle(stringResource(R.string.all_items)) }
                }
                items(all, key = { it.id }) { ItemRow(it) { model.open(it.id) } }
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, model: VaultViewModel) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.padding(start = Space.x4, end = Space.x1, top = Space.x2, bottom = Space.x2)
) {
    TextField(
        value = query,
        onValueChange = model::search,
        placeholder = { Text(stringResource(R.string.search)) },
        leadingIcon = {
            Icon(painterResource(D.drawable.oriel_ic_action_search), null, Modifier.size(20.dp))
        },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconAction(D.drawable.oriel_ic_action_close, stringResource(R.string.clear)) {
                    model.search("")
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        shape = RoundedCornerShape(OrielTokens.Radius.lg),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Oriel.colors.surfaceSubtle,
            unfocusedContainerColor = Oriel.colors.surfaceSubtle,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        modifier = Modifier.weight(1f)
    )
    IconAction(D.drawable.oriel_ic_action_settings, stringResource(R.string.settings)) {
        model.go(Place.Settings)
    }
}

@Composable
private fun SyncLine(sync: SyncState, onSignIn: () -> Unit) {
    val text = when (sync) {
        SyncState.Idle, SyncState.Syncing -> return
        SyncState.Offline -> D.string.oriel_vault_offline
        SyncState.Failed -> R.string.error_server
        SyncState.SignInNeeded -> D.string.oriel_error_session_expired
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.x4)
    ) {
        Text(
            text = stringResource(text),
            color = if (sync == SyncState.Offline) Oriel.colors.textMuted else Oriel.colors.statusWarningFg,
            style = OrielTokens.Typography.caption.toTextStyle(),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = Space.x2)
        )
        if (sync == SyncState.SignInNeeded) {
            TextButton(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
        }
    }
}

@Composable
private fun Nothing(query: String) = Column(
    verticalArrangement = Arrangement.spacedBy(Space.x3),
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Space.x8, vertical = Space.x16)
) {
    Text(
        text = if (query.isEmpty()) {
            stringResource(R.string.empty_vault)
        } else {
            stringResource(R.string.nothing_found, query)
        },
        color = Oriel.colors.textMuted
    )
}

@Composable
fun ListTitle(text: String) = Text(
    text = text,
    color = Oriel.colors.textMuted,
    style = OrielTokens.Typography.label.toTextStyle(),
    modifier = Modifier
        .padding(start = Space.x4, end = Space.x4, top = Space.x4, bottom = Space.x1)
        .semantics { heading() }
)

@Composable
private fun ItemRow(item: ListedItem, onClick: () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x4),
    modifier = Modifier
        .fillMaxWidth()
        .clickable(onClick = onClick)
        .heightIn(min = 60.dp)
        .padding(horizontal = Space.x4, vertical = Space.x2)
) {
    KindIcon(item.kind)
    Column(Modifier.weight(1f)) {
        Text(
            text = item.name,
            style = OrielTokens.Typography.bodyStrong.toTextStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        item.subtitle?.takeIf { it.isNotEmpty() && it != item.name }?.let {
            Text(it, color = Oriel.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun KindIcon(kind: ItemKind) = Icon(
    painter = painterResource(kind.icon),
    contentDescription = stringResource(kind.label),
    tint = Oriel.colors.textBrand,
    modifier = Modifier.size(24.dp)
)

@get:DrawableRes
private val ItemKind.icon
    get() = when (this) {
        ItemKind.LOGIN -> D.drawable.oriel_ic_item_login
        ItemKind.API_KEY -> D.drawable.oriel_ic_item_api_key
        ItemKind.PAYMENT_CARD -> D.drawable.oriel_ic_item_payment_card
        ItemKind.IDENTITY -> D.drawable.oriel_ic_item_identity
        ItemKind.SECURE_NOTE -> D.drawable.oriel_ic_item_secure_note
        ItemKind.SSH_KEY -> D.drawable.oriel_ic_item_ssh_key
        ItemKind.OTHER -> D.drawable.oriel_ic_item_custom_field
    }

private val ItemKind.label
    get() = when (this) {
        ItemKind.LOGIN -> D.string.oriel_item_type_login
        ItemKind.API_KEY -> D.string.oriel_item_type_api_key
        ItemKind.PAYMENT_CARD -> D.string.oriel_item_type_payment_card
        ItemKind.IDENTITY -> D.string.oriel_item_type_identity
        ItemKind.SECURE_NOTE -> D.string.oriel_item_type_secure_note
        ItemKind.SSH_KEY -> D.string.oriel_item_type_ssh_key
        ItemKind.OTHER -> R.string.item
    }
