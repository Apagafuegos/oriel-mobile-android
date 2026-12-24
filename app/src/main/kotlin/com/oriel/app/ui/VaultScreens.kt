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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.ui.VaultViewModel.Place
import com.oriel.vault.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalTransitionApi::class)
@Composable
fun VaultScreens(vault: VaultState.Unlocked, model: VaultViewModel = hiltViewModel()) {
    val place by model.place.collectAsStateWithLifecycle()
    val shown by model.shown.collectAsStateWithLifecycle()
    val confirmation by model.confirmation.collectAsStateWithLifecycle()
    val notes = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.notes.collect {
            notes.currentSnackbarData?.dismiss()
            notes.showSnackbar(it)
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

    /** Which of the places of an item in the list it was opened from. */
    var origin by remember { mutableStateOf("") }
    // Something has to be there while the item goes back into the list. Its secrets do not.
    var last by remember { mutableStateOf<VaultViewModel.Shown?>(null) }
    SideEffect { shown?.let { last = it.copy(revealed = emptyMap(), code = null) } }

    Box(Modifier.fillMaxSize()) {
        SharedTransitionLayout {
            rememberTransition(moving, "place").AnimatedContent(
                transitionSpec = { change() },
                modifier = Modifier.background(Oriel.colors.railBase)
            ) { at ->
                val sharing = Sharing(this@SharedTransitionLayout, this)
                when (at) {
                    Place.List -> VaultList(model, sharing) { item, from ->
                        origin = from + item.id
                        model.open(item.id)
                    }

                    Place.Item -> (shown ?: last)?.let { DetailScreen(it, model, sharing, origin) }

                    Place.Settings -> SettingsScreen(vault, model::back)

                    Place.SignIn -> SignInScreen(vault.server, vault.email, onBack = model::back)
                }
            }
        }
        SnackbarHost(
            notes,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
        )
    }
    confirmation?.let { ConfirmDialog(it, model) }
}

/** An item grows out of its place in the list. The other screens come from the side. */
private fun AnimatedContentTransitionScope<Place>.change(): ContentTransform {
    val isItem = initialState == Place.Item || targetState == Place.Item
    if (isItem) {
        // What is behind the item stays where it is. The item covers it, or uncovers it.
        return ContentTransform(
            targetContentEnter = EnterTransition.None,
            initialContentExit = ExitTransition.KeepUntilTransitionsFinished,
            targetContentZIndex = if (targetState == Place.Item) 1f else -1f,
            sizeTransform = null
        )
    }
    val direction = if (targetState == Place.List) -1 else 1
    val comes = slideInHorizontally(Motion.screen()) { direction * it / SHIFT } + fadeIn(Motion.screen())
    val goes = slideOutHorizontally(Motion.screen()) { -direction * it / SHIFT } + fadeOut(Motion.screen())
    return comes togetherWith goes using null
}

private const val SHIFT = 5

/** How much of the way back the gesture itself shows. */
private const val SEEN = 0.6f

/** What a part needs to move between two screens. */
@OptIn(ExperimentalSharedTransitionApi::class)
class Sharing(private val scope: SharedTransitionScope, private val visibility: AnimatedVisibilityScope) {
    /** The whole of an item: its row in the list, or its screen. */
    @Composable
    fun Modifier.whole(key: String, corner: Int): Modifier = with(scope) {
        sharedBounds(
            rememberSharedContentState("whole $key"),
            visibility,
            boundsTransform = { _, _ -> Motion.screen() },
            enter = fadeIn(tween(Motion.SMALL)),
            exit = fadeOut(tween(Motion.SCREEN, delayMillis = Motion.LEAVE)),
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                ContentScale.FillWidth,
                Alignment.TopCenter
            ),
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(corner.dp))
        )
    }

    /** Something that is the same on both screens. */
    @Composable
    fun Modifier.same(key: String): Modifier = with(scope) {
        sharedElement(
            rememberSharedContentState(key),
            visibility,
            boundsTransform = { _, _ -> Motion.screen() }
        )
    }
}
