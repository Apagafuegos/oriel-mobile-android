package com.oriel.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.R
import com.oriel.app.ui.OrganizeViewModel.Picks
import com.oriel.app.ui.VaultViewModel.Companion.mainPath
import com.oriel.app.ui.VaultViewModel.Filter
import com.oriel.app.ui.VaultViewModel.Listing
import com.oriel.app.ui.VaultViewModel.Place
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.SyncState
import java.text.Normalizer
import kotlin.math.roundToInt

private typealias OnOpen = (item: ListedItem, from: String) -> Unit

/** Below this, headings would only be in the way. */
private const val LONG_LIST = 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultList(model: VaultViewModel, organizer: OrganizeViewModel, sharing: Sharing, onOpen: OnOpen) {
    val listing by model.listing.collectAsStateWithLifecycle()
    val query by model.query.collectAsStateWithLifecycle()
    val filter by model.filter.collectAsStateWithLifecycle()
    val sync by model.sync.collectAsStateWithLifecycle()
    BackHandler(enabled = query.isNotEmpty() || filter != Filter.All) {
        if (query.isNotEmpty()) model.search("") else model.narrow(Filter.All)
    }
    val picks by organizer.picks.collectAsStateWithLifecycle()
    val isPicking = picks != null
    BackHandler(enabled = isPicking, onBack = organizer::stopPicking)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // It would be over half of the list.
    LaunchedEffect(isPicking) {
        if (isPicking) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
    LaunchedEffect(filter) { organizer.showing(isTrash = filter == Filter.Trash) }
    val scroll = rememberLazyListState()
    // A new selection starts at its top.
    LaunchedEffect(query, filter) { scroll.scrollToItem(0) }
    val title = remember { Collapsing() }
    // The app also syncs by itself, which needs no more than the small sign at the top.
    var isPulled by remember { mutableStateOf(false) }
    LaunchedEffect(sync) { if (sync != SyncState.Syncing) isPulled = false }

    var asksForKind by remember { mutableStateOf(false) }
    if (asksForKind) {
        KindSheet(onClose = { asksForKind = false }) {
            asksForKind = false
            model.add(it)
        }
    }
    Box(Modifier.fillMaxSize()) {
        Sheet(
            modifier = if (isPicking) Modifier else Modifier.nestedScroll(title),
            top = {
                // What is selected stays in sight.
                picks?.let {
                    PickBar(
                        count = it.ids.size,
                        onStop = organizer::stopPicking,
                        onAll = { organizer.pickAll(listing?.items.orEmpty()) }
                    )
                } ?: TitleBar(
                    sync = sync,
                    modifier = Modifier.collapse(title),
                    onPick = { organizer.startPicking(isTrash = filter == Filter.Trash) }
                        .takeIf { listing?.items.orEmpty().isNotEmpty() },
                    onSettings = { model.go(Place.Settings) }
                )
                SearchBar(query, model::search)
            }
        ) {
            SyncLine(sync, onSignIn = { model.go(Place.SignIn) })
            PullToRefreshBox(
                isRefreshing = isPulled && sync == SyncState.Syncing,
                onRefresh = {
                    isPulled = true
                    model.refresh()
                },
                modifier = Modifier.fillMaxSize()
            ) {
                val it = listing ?: return@PullToRefreshBox
                LazyColumn(
                    state = scroll,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = Space.x2, bottom = bottomSpace() + BUTTON_ROOM)
                ) {
                    if (!isPicking) item(key = "setup") { SetupCard(Modifier.animateItem()) }
                    if (it.filters.size > 2 ||
                        it.filters.any { (filter) -> filter == Filter.Trash }
                    ) {
                        item(key = "filters") {
                            Filters(
                                filters = it.filters,
                                current = filter,
                                onChoose = model::narrow,
                                onOrganize = { model.go(Place.Organize) }.takeIf { !isPicking }
                            )
                        }
                    }
                    if (it.items.isEmpty() && (query.isNotEmpty() || sync != SyncState.Syncing)) {
                        item(key = "nothing") { Nothing(query) { model.go(Place.Import) } }
                    }
                    val favorites = it.items.filter(ListedItem::isFavorite)
                    val hasEverything = filter == Filter.All && query.isEmpty() && !isPicking
                    if (hasEverything && favorites.isNotEmpty()) {
                        item(key = "favorites") {
                            Favorites(favorites, sharing, onOpen, Modifier.animateItem())
                        }
                    }
                    rows(it, isGrouped = query.isEmpty()) { item ->
                        ItemRow(
                            item = item,
                            folder = it.folders[item.folderId],
                            model = model,
                            sharing = sharing,
                            modifier = Modifier.animateItem(),
                            isPicked = picks?.let { item.id in it.ids },
                            onPick = {
                                if (picks == null) {
                                    organizer.startPicking(isTrash = item.deletedAt != null, first = item)
                                } else {
                                    organizer.toggle(item)
                                }
                            },
                            onClick = { onOpen(item, IN_LIST) }
                        )
                    }
                }
            }
        }
        picks?.let {
            PickActions(
                picks = it,
                organizer = organizer,
                onChange = {
                    organizer.arrange()
                    model.go(Place.Arrange)
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        } ?: FloatingActionButton(
            onClick = { asksForKind = true },
            shape = RoundedCornerShape(OrielTokens.Radius.xl),
            containerColor = Oriel.colors.actionPrimaryBg,
            contentColor = Oriel.colors.actionPrimaryFg,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Space.x4)
        ) {
            Icon(painterResource(D.drawable.oriel_ic_action_add), stringResource(R.string.new_item))
        }
    }
}

/** So that the last row can be moved out from under the button. */
private val BUTTON_ROOM = 72.dp

private fun LazyListScope.rows(
    listing: Listing,
    isGrouped: Boolean,
    row: @Composable LazyItemScope.(ListedItem) -> Unit
) {
    val groups = if (isGrouped && listing.items.size >= LONG_LIST) {
        listing.items.groupBy { initialOf(it.name) }.toList()
    } else {
        listOf("" to listing.items)
    }
    for ((initial, items) in groups) {
        // In some scripts, hardly any two names start with the same character.
        if (initial.isNotEmpty() && groups.size * 2 <= listing.items.size + 2) {
            stickyHeader(key = "initial $initial", contentType = "initial") {
                Text(
                    text = initial,
                    color = Oriel.colors.textMuted,
                    style = OrielTokens.Typography.label.toTextStyle(),
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .background(Oriel.colors.surfaceBase)
                        .padding(horizontal = Space.x4, vertical = 6.dp)
                        .semantics { heading() }
                )
            }
        }
        items(items, key = { it.id }, contentType = { "item" }) { item ->
            row(item)
        }
    }
}

/** `Á` is with `A`. */
internal fun initialOf(name: String): String {
    val first = Normalizer.normalize(name.trim().take(2), Normalizer.Form.NFD).firstOrNull()
    return if (first?.isLetter() == true) first.uppercase() else "#"
}

/** The title, which leaves when the list goes up and comes back when it goes down. */
private class Collapsing : NestedScrollConnection {
    var height = 0f
    var hidden by mutableFloatStateOf(0f)
        private set

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val before = hidden
        hidden = (hidden - available.y).coerceIn(0f, height)
        return Offset(0f, before - hidden)
    }
}

private fun Modifier.collapse(title: Collapsing) = clipToBounds().layout { measurable, constraints ->
    val it = measurable.measure(constraints)
    title.height = it.height.toFloat()
    layout(it.width, (it.height - title.hidden).roundToInt()) {
        it.placeWithLayer(0, -title.hidden.roundToInt()) {
            alpha = 1f - title.hidden / it.height
        }
    }
}

@Composable
private fun TitleBar(sync: SyncState, modifier: Modifier, onPick: (() -> Unit)?, onSettings: () -> Unit) =
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Space.x4, end = Space.x1, top = Space.x1)
    ) {
        WindowMark(30.dp)
        Text(
            text = stringResource(R.string.app_name),
            style = OrielTokens.Typography.heading.toTextStyle(),
            modifier = Modifier
                .padding(start = Space.x3)
                .weight(1f)
                .semantics { heading() }
        )
        AnimatedVisibility(sync == SyncState.Syncing, enter = fadeIn(), exit = fadeOut()) { Syncing() }
        onPick?.let { IconAction(R.drawable.select_items, stringResource(R.string.select_items), it) }
        IconAction(D.drawable.oriel_ic_action_settings, stringResource(R.string.settings), onSettings)
    }

/** Instead of the title while the user selects. */
@Composable
private fun PickBar(count: Int, onStop: () -> Unit, onAll: () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Space.x1)
        .padding(top = Space.x1)
) {
    IconAction(D.drawable.oriel_ic_action_close, stringResource(D.string.oriel_action_cancel), onStop)
    Text(
        text = stringResource(R.string.selected_items, count),
        style = OrielTokens.Typography.heading.toTextStyle(),
        modifier = Modifier
            .padding(start = Space.x2)
            .weight(1f)
            .semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            }
    )
    TextButton(onClick = onAll) { Text(stringResource(R.string.select_all)) }
}

/** What can be done with the selected items. */
@Composable
private fun PickActions(
    picks: Picks,
    organizer: OrganizeViewModel,
    onChange: () -> Unit,
    modifier: Modifier
) {
    var asksToTrash by remember { mutableStateOf(false) }
    Surface(
        color = Oriel.colors.surfaceRaised,
        contentColor = Oriel.colors.textDefault,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.x3, Alignment.CenterHorizontally),
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(BOTTOM_AND_SIDES))
                .padding(horizontal = Space.x4, vertical = Space.x3)
        ) {
            val hasAny = picks.ids.isNotEmpty()
            if (picks.isTrash) {
                PickAction(R.string.restore, isMain = true, hasAny, organizer::restore)
            } else {
                PickAction(R.string.move_to_trash, isMain = false, hasAny) { asksToTrash = true }
                PickAction(R.string.change, isMain = true, hasAny, onChange)
            }
        }
    }
    if (asksToTrash) {
        val names = organizer.pickedNames()
        val more = names.size - MOST_NAMES
        AskDialog(
            question = stringResource(R.string.trash_items_confirm),
            detail = stringResource(R.string.selected_items, names.size) + "\n\n" +
                names.take(MOST_NAMES).joinToString("\n") + if (more > 0) "\n+$more" else "",
            action = stringResource(R.string.move_to_trash),
            onCancel = { asksToTrash = false }
        ) {
            asksToTrash = false
            organizer.moveToTrash()
        }
    }
}

@Composable
private fun RowScope.PickAction(
    @StringRes text: Int,
    isMain: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(OrielTokens.Radius.md)
    val size = Modifier
        .weight(1f)
        .widthIn(max = 320.dp)
        .heightIn(min = 48.dp)
    val label = @Composable { Text(stringResource(text), textAlign = TextAlign.Center) }
    if (isMain) {
        Button(onClick, size, enabled, shape) { label() }
    } else {
        OutlinedButton(onClick, size, enabled, shape) { label() }
    }
}

private val BOTTOM_AND_SIDES = WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal

val PICK_BAR_HEIGHT = 72.dp

/** In the question before they go to the trash. */
private const val MOST_NAMES = 8

@Composable
private fun Syncing() {
    val turning = rememberInfiniteTransition(label = "sync")
    val angle by turning.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "angle"
    )
    Icon(
        painterResource(D.drawable.oriel_ic_state_syncing),
        contentDescription = stringResource(D.string.oriel_vault_syncing),
        tint = Oriel.colors.textMuted,
        modifier = Modifier
            .padding(Space.x2)
            .size(20.dp)
            .graphicsLayer { rotationZ = angle }
    )
}

@Composable
fun SearchBar(query: String, onSearch: (String) -> Unit) = TextField(
    value = query,
    onValueChange = onSearch,
    placeholder = { Text(stringResource(R.string.search)) },
    leadingIcon = { Icon(painterResource(D.drawable.oriel_ic_action_search), null, Modifier.size(20.dp)) },
    trailingIcon = if (query.isEmpty()) {
        null
    } else {
        { IconAction(D.drawable.oriel_ic_action_close, stringResource(R.string.clear)) { onSearch("") } }
    },
    singleLine = true,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
    shape = RoundedCornerShape(OrielTokens.Radius.xl),
    colors = TextFieldDefaults.colors(
        focusedContainerColor = Oriel.colors.surfaceSubtle,
        unfocusedContainerColor = Oriel.colors.surfaceSubtle,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        cursorColor = Oriel.colors.textDefault
    ),
    modifier = Modifier
        .fillMaxWidth()
        .padding(start = Space.x4, end = Space.x4, top = Space.x2, bottom = Space.x4)
)

@Composable
private fun SyncLine(sync: SyncState, onSignIn: () -> Unit) {
    val text = when (sync) {
        SyncState.Idle, SyncState.Syncing -> null
        SyncState.Offline -> D.string.oriel_vault_offline
        SyncState.Failed -> R.string.error_server
        SyncState.SignInNeeded -> D.string.oriel_error_session_expired
    }
    // Still says it while it leaves.
    var last by remember { mutableStateOf(text) }
    if (text != null) last = text
    AnimatedVisibility(
        visible = text != null,
        enter = expandVertically(Motion.small()) + fadeIn(Motion.small()),
        exit = shrinkVertically(Motion.small()) + fadeOut(Motion.leave())
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.x2),
            modifier = Modifier
                .fillMaxWidth()
                .background(Oriel.colors.surfaceSubtle)
                .heightIn(min = 40.dp)
                .padding(horizontal = Space.x4)
        ) {
            val isOffline = last == D.string.oriel_vault_offline
            val color = if (isOffline) Oriel.colors.textMuted else Oriel.colors.statusWarningFg
            Icon(
                painterResource(
                    if (isOffline) D.drawable.oriel_ic_state_offline else D.drawable.oriel_ic_state_warning
                ),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = last?.let { stringResource(it) }.orEmpty(),
                color = color,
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
}

@Composable
private fun Filters(
    filters: List<Pair<Filter, Int>>,
    current: Filter,
    onChoose: (Filter) -> Unit,
    onOrganize: (() -> Unit)?
) {
    val scroll = rememberLazyListState()
    // The next one is in reach, and the current one never out of sight.
    LaunchedEffect(current) {
        scroll.animateScrollToItem((filters.indexOfFirst { it.first == current } - 1).coerceAtLeast(0))
    }
    LazyRow(
        state = scroll,
        horizontalArrangement = Arrangement.spacedBy(Space.x2),
        contentPadding = PaddingValues(horizontal = Space.x4)
    ) {
        items(filters, key = { (filter) -> filter.toString() }) { (filter, count) ->
            val isCurrent = filter == current
            FilterChip(
                selected = isCurrent,
                onClick = { onChoose(if (isCurrent) Filter.All else filter) },
                label = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(filter.label(), maxLines = 1)
                        Text(
                            text = count.toString(),
                            color = if (isCurrent) Oriel.colors.actionPrimaryFg else Oriel.colors.textMuted,
                            fontWeight = OrielTokens.Typography.body.fontWeight
                        )
                    }
                },
                leadingIcon = filter.icon?.let { { Icon(painterResource(it), null, Modifier.size(16.dp)) } },
                shape = RoundedCornerShape(OrielTokens.Radius.full),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Oriel.colors.surfaceRaised,
                    labelColor = Oriel.colors.textDefault,
                    iconColor = Oriel.colors.textMuted,
                    selectedContainerColor = Oriel.colors.actionPrimaryBg,
                    selectedLabelColor = Oriel.colors.actionPrimaryFg,
                    selectedLeadingIconColor = Oriel.colors.actionPrimaryFg
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isCurrent,
                    borderColor = Oriel.colors.borderDivider
                ),
                modifier = Modifier.animateItem()
            )
        }
        if (onOrganize != null) {
            item(key = "organize") {
                AssistChip(
                    onClick = onOrganize,
                    label = { Text(stringResource(R.string.organize)) },
                    leadingIcon = {
                        Icon(painterResource(D.drawable.oriel_ic_action_edit), null, Modifier.size(16.dp))
                    },
                    shape = RoundedCornerShape(OrielTokens.Radius.full),
                    colors = AssistChipDefaults.assistChipColors(
                        labelColor = Oriel.colors.textBrand,
                        leadingIconContentColor = Oriel.colors.textBrand
                    ),
                    border = null,
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}

private val Filter.icon
    get() = when (this) {
        Filter.All -> null
        Filter.Trash -> D.drawable.oriel_ic_vault_trash
        Filter.Favorites -> D.drawable.oriel_ic_vault_favorites
        is Filter.Kind -> kind.icon
        is Filter.NoFolder, is Filter.InFolder -> D.drawable.oriel_ic_item_folder
        is Filter.Tagged -> D.drawable.oriel_ic_vault_tags
    }

@Composable
private fun Filter.label() = when (this) {
    Filter.All -> stringResource(R.string.all_items)
    Filter.Trash -> stringResource(R.string.trash)
    Filter.Favorites -> stringResource(R.string.favorites)
    is Filter.Kind -> stringResource(kind.pluralName)
    is Filter.NoFolder -> stringResource(R.string.no_folder)
    is Filter.InFolder -> name
    is Filter.Tagged -> tag
}

val ItemKind.pluralName
    get() = when (this) {
        ItemKind.LOGIN -> R.string.kind_logins
        ItemKind.API_KEY -> R.string.kind_api_keys
        ItemKind.PAYMENT_CARD -> R.string.kind_cards
        ItemKind.IDENTITY -> R.string.kind_identities
        ItemKind.SECURE_NOTE -> R.string.kind_notes
        ItemKind.SSH_KEY -> R.string.kind_ssh_keys
        ItemKind.OTHER -> R.string.item
    }

@Composable
private fun Nothing(query: String, onImport: () -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(Space.x5),
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Space.x8, vertical = Space.x16)
) {
    Icon(
        painter = painterResource(
            if (query.isEmpty()) R.drawable.logo_panes_mono else D.drawable.oriel_ic_action_search
        ),
        contentDescription = null,
        tint = Oriel.colors.borderDivider,
        modifier = Modifier.size(if (query.isEmpty()) 120.dp else 56.dp)
    )
    Text(
        text = if (query.isEmpty()) {
            stringResource(R.string.empty_vault)
        } else {
            stringResource(R.string.nothing_found, query)
        },
        color = Oriel.colors.textMuted,
        textAlign = TextAlign.Center
    )
    if (query.isEmpty()) {
        OutlinedButton(onClick = onImport, shape = RoundedCornerShape(OrielTokens.Radius.md)) {
            Text(stringResource(R.string.import_title))
        }
    }
}

@Composable
fun ListTitle(text: String) = Text(
    text = text,
    color = Oriel.colors.textMuted,
    style = OrielTokens.Typography.label.toTextStyle(),
    modifier = Modifier
        .padding(start = Space.x4, end = Space.x4, top = Space.x5, bottom = Space.x2)
        .semantics { heading() }
)

const val IN_LIST = "list "
private const val IN_FAVORITES = "favorites "

/** The things that are needed most, where a thumb finds them without reading. */
@Composable
private fun Favorites(items: List<ListedItem>, sharing: Sharing, onOpen: OnOpen, modifier: Modifier) =
    Column(modifier) {
        ListTitle(stringResource(R.string.favorites))
        LazyRow(contentPadding = PaddingValues(horizontal = Space.x2)) {
            items(items, key = { it.id }) { item ->
                val key = IN_FAVORITES + item.id
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.x2),
                    modifier = with(sharing) { Modifier.place(key) }
                        .clip(RoundedCornerShape(ROW_CORNER.dp))
                        .clickable { onOpen(item, IN_FAVORITES) }
                        .width(84.dp * LocalDensity.current.fontScale.coerceIn(1f, LARGEST))
                        .padding(vertical = Space.x2, horizontal = Space.x1)
                ) {
                    ItemMark(item, 56.dp, with(sharing) { Modifier.same("mark $key") })
                    Text(
                        text = item.name,
                        style = OrielTokens.Typography.caption.toTextStyle(),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        ListTitle(stringResource(R.string.all_items))
    }

const val ROW_CORNER = 14
private const val LARGEST = 1.6f

@Composable
private fun ItemRow(
    item: ListedItem,
    folder: String?,
    model: VaultViewModel,
    sharing: Sharing,
    modifier: Modifier,
    /** `null` while the user is not selecting. */
    isPicked: Boolean?,
    onPick: () -> Unit,
    onClick: () -> Unit
) {
    val copied by model.copied.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val key = IN_LIST + item.id
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = with(sharing) { modifier.place(key) }
            .fillMaxWidth()
            .background(if (isPicked == true) Oriel.colors.surfaceSelected else Color.Transparent)
            .then(
                when {
                    isPicked != null -> Modifier.toggleable(isPicked, role = Role.Checkbox) { onPick() }

                    // Nothing in the trash can be read.
                    item.deletedAt != null -> Modifier.pointerInput(item.id) {
                        detectTapGestures(onLongPress = { onPick() })
                    }

                    else -> Modifier.combinedClickable(
                        onLongClickLabel = stringResource(R.string.select_items),
                        onLongClick = onPick,
                        onClick = onClick
                    )
                }
            )
            .heightIn(min = 68.dp)
            .padding(start = Space.x4, end = Space.x1, top = Space.x2, bottom = Space.x2)
    ) {
        ItemMark(item, 44.dp, with(sharing) { Modifier.same("mark $key") })
        Spacer(Modifier.width(Space.x3))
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
            Labels(item, folder, Modifier.padding(top = 6.dp, bottom = 2.dp))
        }
        if (isPicked != null) {
            Checkbox(isPicked, onCheckedChange = null, modifier = Modifier.padding(horizontal = Space.x3))
        } else if (item.deletedAt != null) {
            TextButton(onClick = { model.restore(item) }) { Text(stringResource(R.string.restore)) }
        } else if (item.kind.mainPath != null) {
            CopyAction(
                isCopied = copied == item.id,
                label = stringResource(item.kind.copyLabel),
                onClick = { model.copyMain(item) { resources.getString(item.kind.mainName) } }
            )
        }
    }
}

/** The user name. The site, if there is none. */
val ListedItem.secondLine: String?
    get() = subtitle?.takeIf { it.isNotEmpty() && it != name }?.replace("*", "•• ")
        ?: addresses.firstNotNullOfOrNull(Logos::hostOf)?.removePrefix("www.")?.takeIf { it != name }

val ItemKind.mainName
    get() = when (this) {
        ItemKind.PAYMENT_CARD -> R.string.field_card_number
        ItemKind.API_KEY -> R.string.field_key
        ItemKind.SSH_KEY -> R.string.field_public_key
        else -> R.string.field_password
    }

val ItemKind.copyLabel
    get() = when (this) {
        ItemKind.PAYMENT_CARD -> R.string.copy_card_number
        ItemKind.API_KEY -> R.string.copy_key
        ItemKind.SSH_KEY -> R.string.copy_public_key
        else -> R.string.copy_password
    }

/** What else there is about an item, small. */
@Composable
fun Signs(item: ListedItem) {
    val signs = listOfNotNull(
        (R.drawable.star to R.string.favorites).takeIf { item.isFavorite },
        (D.drawable.oriel_ic_action_one_time_code to D.string.oriel_totp_code).takeIf { item.hasTotp },
        (D.drawable.oriel_ic_item_passkey to D.string.oriel_item_type_passkey).takeIf { item.hasPasskey },
        (D.drawable.oriel_ic_state_locked to R.string.protected_item).takeIf { item.needsConfirmation }
    )
    for ((icon, name) in signs) {
        Icon(painterResource(icon), stringResource(name), Modifier.size(15.dp), tint = Oriel.colors.textMuted)
    }
}

/** Its folder and its tags. */
@Composable
fun Labels(item: ListedItem, folder: String?, modifier: Modifier = Modifier, most: Int = 2) {
    if (folder == null && item.tags.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
    ) {
        if (folder != null) Pill(folder, D.drawable.oriel_ic_item_folder, Modifier.widthIn(max = 160.dp))
        for (tag in item.tags.take(
            most
        )) {
            Pill(tag, D.drawable.oriel_ic_vault_tags, Modifier.widthIn(max = 160.dp))
        }
        val more = item.tags.size - most
        if (more >
            0
        ) {
            Text(
                "+$more",
                color = Oriel.colors.textMuted,
                style = OrielTokens.Typography.caption.toTextStyle()
            )
        }
    }
}
