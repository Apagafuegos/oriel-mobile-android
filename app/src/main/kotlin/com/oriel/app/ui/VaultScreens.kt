package com.oriel.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.ExperimentalTransitionApi
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.ui.VaultViewModel.Filter
import com.oriel.app.ui.VaultViewModel.Place
import com.oriel.vault.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalTransitionApi::class)
@Composable
fun VaultScreens(
    vault: VaultState.Unlocked,
    import: ImportViewModel,
    onChooseFile: () -> Unit,
    model: VaultViewModel = hiltViewModel(),
    organizer: OrganizeViewModel = hiltViewModel()
) {
    val place by model.place.collectAsStateWithLifecycle()
    val shown by model.shown.collectAsStateWithLifecycle()
    val form by model.form.collectAsStateWithLifecycle()
    val listing by model.listing.collectAsStateWithLifecycle()
    val confirmation by model.confirmation.collectAsStateWithLifecycle()
    val picks by organizer.picks.collectAsStateWithLifecycle()
    val isPicking = picks != null && place == Place.List
    val notes = remember { SnackbarHostState() }
    LaunchedEffect(model, organizer) {
        merge(model.notes, organizer.notes).collect {
            notes.currentSnackbarData?.dismiss()
            notes.showSnackbar(it)
        }
    }
    // The vault may have been locked while the user was looking for the file.
    val hasFile by import.hasFile.collectAsStateWithLifecycle()
    LaunchedEffect(hasFile) {
        if (hasFile) {
            if (model.place.value != Place.Import) model.go(Place.Import)
            import.open()
        }
    }
    val moving = remember { SeekableTransitionState(place) }
    LaunchedEffect(place) { moving.animateTo(place, Motion.screen()) }
    val scope = rememberCoroutineScope()
    // The screen follows the finger back to the list.
    PredictiveBackHandler(enabled = place == Place.Item || place == Place.Settings) { progress ->
        try {
            progress.collect { moving.seekTo(it.progress * SEEN, Place.List) }
            model.back()
        } catch (cancelled: CancellationException) {
            scope.launch { moving.animateTo(place, Motion.screen()) }
            throw cancelled
        }
    }
    BackHandler(enabled = place == Place.SignIn, onBack = model::back)
    BackHandler(enabled = place == Place.Agents) { model.go(Place.Settings) }

    /** Which of the places of an item in the list it was opened from. */
    var origin by remember { mutableStateOf("") }
    // Something has to be there while the item goes back into the list. Its secrets do not.
    var last by remember { mutableStateOf<VaultViewModel.Shown?>(null) }
    var lastForm by remember { mutableStateOf<ItemForm?>(null) }
    SideEffect {
        form?.let { lastForm = it }
        // A new item goes back to its place too.
        shown?.detail?.item?.id?.let { if (!origin.endsWith(it)) origin = IN_LIST + it }
    }
    // Its secrets are gone as soon as it is out of sight.
    LaunchedEffect(form, moving.currentState) {
        if (form == null && moving.currentState != Place.Edit) lastForm = null
    }
    SideEffect { shown?.let { last = it.copy(revealed = emptyMap(), code = null) } }

    Box(Modifier.fillMaxSize()) {
        SharedTransitionLayout {
            rememberTransition(moving, "place").AnimatedContent(
                transitionSpec = { change() },
                modifier = Modifier.background(Oriel.colors.railBase)
            ) { at ->
                val sharing = Sharing(this@SharedTransitionLayout, this)
                when (at) {
                    Place.List -> VaultList(model, organizer, sharing) { item, from ->
                        origin = from + item.id
                        model.open(item.id)
                    }

                    Place.Item -> (shown ?: last)?.let { DetailScreen(it, model, sharing, origin) }

                    Place.Edit -> (form ?: lastForm)?.let {
                        val tags = listing?.filters.orEmpty().map { it.first }
                            .filterIsInstance<VaultViewModel.Filter.Tagged>().map { it.tag }
                        EditScreen(it, listing?.folders.orEmpty(), tags, model)
                    }

                    // Still there while it leaves.
                    Place.Arrange -> remember { organizer.form.value }?.let {
                        ArrangeScreen(
                            form = it,
                            onLeave = {
                                organizer.leaveForm()
                                model.back()
                            },
                            onSave = { organizer.save(onDone = model::back) }
                        )
                    }

                    Place.Settings -> SettingsScreen(
                        vault = vault,
                        onBack = model::back,
                        onAgents = { model.go(Place.Agents) },
                        onOrganize = { model.go(Place.Organize) },
                        onImport = { model.go(Place.Import) }
                    )

                    Place.Agents -> AgentsScreen(onBack = { model.go(Place.Settings) })

                    Place.Organize -> OrganizeScreen(organizer, model::leave) {
                        val isFolder = it.kind == OrganizeViewModel.LabelKind.Folder
                        model.search("")
                        model.narrow(if (isFolder) Filter.InFolder(it.id, it.name) else Filter.Tagged(it.id))
                        model.back()
                    }

                    Place.Import -> ImportScreen(
                        model = import,
                        onChooseFile = onChooseFile,
                        onBack = model::leave,
                        onDone = model::back
                    )

                    Place.SignIn -> SignInScreen(vault.server, vault.email, onBack = model::back)
                }
            }
        }
        SnackbarHost(
            notes,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                // Not over what can be done with the selected items.
                .padding(bottom = if (isPicking) PICK_BAR_HEIGHT else 0.dp)
        )
    }
    confirmation?.let {
        ConfirmDialog(it, model::confirm, model::clearError, model::cancelConfirmation)
    }
}

/** An item grows out of its place in the list. The other screens come from the side. */
private fun AnimatedContentTransitionScope<Place>.change(): ContentTransform {
    val isItem = setOf(initialState, targetState) == setOf(Place.List, Place.Item)
    if (isItem) {
        // What is behind the item stays where it is. The item covers it, or uncovers it.
        return ContentTransform(
            targetContentEnter = EnterTransition.None,
            initialContentExit = ExitTransition.KeepUntilTransitionsFinished,
            targetContentZIndex = if (targetState == Place.Item) 1f else -1f,
            sizeTransform = null
        )
    }
    val direction = if (targetState < initialState) -1 else 1
    val comes = slideInHorizontally(Motion.screen()) { direction * it / SHIFT } + fadeIn(Motion.screen())
    val goes = slideOutHorizontally(Motion.screen()) { -direction * it / SHIFT } + fadeOut(Motion.screen())
    return comes togetherWith goes using null
}

private const val SHIFT = 5

/** How much of the way back the gesture itself shows. */
private const val SEEN = 0.35f

/** What a part needs to move between two screens. */
@OptIn(ExperimentalSharedTransitionApi::class)
class Sharing(private val scope: SharedTransitionScope, private val visibility: AnimatedVisibilityScope) {
    /** The place of an item in the list. */
    @Composable
    fun Modifier.place(key: String): Modifier = whole(key, fadeIn(AT_THE_END), fadeOut(Motion.leave()))

    /**
     * The screen of an item: a window that grows out of its place and closes over it again. What is in
     * the window keeps its size, and is gone before the window is small.
     */
    @Composable
    fun Modifier.screen(key: String): Modifier {
        val seen = with(visibility) {
            Modifier.animateEnterExit(
                enter = fadeIn(tween(Motion.SMALL, delayMillis = Motion.LEAVE / 2)),
                exit = fadeOut(tween(Motion.SMALL, delayMillis = Motion.LEAVE / 2))
            )
        }
        return whole(key, fadeIn(Motion.leave()), fadeOut(AT_THE_END))
            .background(Oriel.colors.surfaceBase)
            .then(seen)
    }

    @Composable
    private fun Modifier.whole(key: String, enter: EnterTransition, exit: ExitTransition) = with(scope) {
        sharedBounds(
            rememberSharedContentState("whole $key"),
            visibility,
            boundsTransform = { _, _ -> Motion.screen() },
            enter = enter,
            exit = exit,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                ContentScale.None,
                Alignment.TopStart
            ),
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(ROW_CORNER.dp))
        )
    }

    /** Something that is the same on both screens. It moves over everything else. */
    @Composable
    fun Modifier.same(key: String): Modifier = with(scope) {
        sharedElement(
            rememberSharedContentState(key),
            visibility,
            boundsTransform = { _, _ -> Motion.screen() },
            zIndexInOverlay = 1f,
            clipInOverlayDuringTransition = Unclipped
        )
    }

    private companion object {
        val AT_THE_END = tween<Float>(Motion.LEAVE, delayMillis = Motion.SCREEN - Motion.LEAVE)
    }

    private object Unclipped : SharedTransitionScope.OverlayClip {
        override fun getClipPath(
            sharedContentState: SharedTransitionScope.SharedContentState,
            bounds: Rect,
            layoutDirection: LayoutDirection,
            density: Density
        ): Path? = null
    }
}
