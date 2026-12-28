package com.oriel.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.oriel.app.R
import com.oriel.app.Settings
import com.oriel.app.autofill.Callers
import com.oriel.app.autofill.LinkedApps
import com.oriel.app.autofill.Setup
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class SetupViewModel @Inject constructor(
    private val setup: Setup,
    private val settings: Settings,
    private val linked: LinkedApps,
    private val callers: Callers
) : ViewModel() {
    private val mutable = MutableStateFlow<Setup.State?>(null)

    /** `null` until it is known. */
    val state = mutable.asStateFlow()
    private val mutableRefused = MutableStateFlow(emptyMap<String, String>())

    /** Where nothing is saved, with how the user knows it. */
    val refused = mutableRefused.asStateFlow()
    val preferences = settings.current

    fun refresh() {
        viewModelScope.launch { mutable.value = setup.read() }
        mutableRefused.value = linked.refused.associateWith(callers::nameOfKey)
    }

    fun hideCard() = settings.update(settings.current.value.copy(hidesSetup = true))

    fun allow(key: String) {
        linked.allow(key)
        refresh()
    }
}

/** The next thing that the phone needs before this app can fill in logins. */
@Composable
fun SetupCard(modifier: Modifier = Modifier, model: SetupViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        model.refresh()
        onPauseOrDispose {}
    }
    val context = LocalContext.current
    val current = state
    // Still there while it leaves.
    var last by remember { mutableStateOf(current) }
    val isShown = current != null && !current.isDone && !preferences.hidesSetup
    if (isShown) last = current
    AnimatedVisibility(
        visible = isShown,
        enter = expandVertically(Motion.small()) + fadeIn(Motion.small()),
        exit = shrinkVertically(Motion.small()) + fadeOut(Motion.leave()),
        modifier = modifier
    ) {
        val shown = last ?: return@AnimatedVisibility
        val chrome = shown.closedChrome
        val (text, action, intent) = when {
            !shown.fillsLogins -> Triple(
                stringResource(R.string.setup_autofill),
                R.string.turn_on,
                Setup.autofillSettings(context)
            )

            chrome != null -> Triple(
                stringResource(R.string.setup_chrome, chrome.label),
                R.string.open_settings,
                Setup.settingsOf(chrome)
            )

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> Triple(
                stringResource(R.string.setup_passkeys),
                R.string.turn_on,
                Setup.passkeySettings(context)
            )

            else -> return@AnimatedVisibility
        }
        Group(Modifier.padding(horizontal = Space.x4, vertical = Space.x2)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier.padding(
                    start = Space.x4,
                    top = Space.x2,
                    bottom = Space.x2,
                    end = Space.x1
                )
            ) {
                Icon(
                    painterResource(D.drawable.oriel_ic_action_fill),
                    contentDescription = null,
                    tint = Oriel.colors.textBrand,
                    modifier = Modifier
                        .padding(top = Space.x3)
                        .size(22.dp)
                )
                Column(
                    Modifier
                        .weight(1f)
                        .padding(top = Space.x3)
                ) {
                    Text(text, style = OrielTokens.Typography.bodyStrong.toTextStyle())
                    Button(
                        onClick = { context.open(intent) },
                        shape = RoundedCornerShape(OrielTokens.Radius.md),
                        modifier = Modifier.padding(top = Space.x3)
                    ) { Text(stringResource(action)) }
                }
                IconAction(
                    D.drawable.oriel_ic_action_close,
                    stringResource(R.string.not_now),
                    model::hideCard
                )
            }
        }
    }
}

/** Something in the settings of the phone. */
fun Context.open(intent: Intent) = try {
    startActivity(intent)
} catch (_: ActivityNotFoundException) {
    // Some phones have no page for it, but all of them have this one.
    startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
}

/** The same in the settings, whether or not it is done. */
@Composable
fun SetupRows(model: SetupViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val refused by model.refused.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        model.refresh()
        onPauseOrDispose {}
    }
    val context = LocalContext.current
    val shown = state ?: Setup.State()
    var showsRefused by remember { mutableStateOf(false) }
    ListTitle(stringResource(R.string.autofill))
    Group {
        OnOffRow(D.drawable.oriel_ic_action_fill, stringResource(R.string.fill_logins), shown.fillsLogins) {
            context.open(Setup.autofillSettings(context))
        }
        for ((chrome, isOn) in shown.chromes) {
            OnOffRow(
                D.drawable.oriel_ic_action_open_external,
                stringResource(R.string.fill_logins_in, chrome.label),
                isOn
            ) { context.open(Setup.settingsOf(chrome)) }
        }
        val passkeys = shown.hasPasskeys
        if (passkeys != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            OnOffRow(D.drawable.oriel_ic_item_passkey, stringResource(R.string.passkeys), passkeys) {
                context.open(Setup.passkeySettings(context))
            }
        }
        if (refused.isNotEmpty()) {
            ActionRow(D.drawable.oriel_ic_action_save, stringResource(R.string.never_saved)) {
                showsRefused =
                    true
            }
        }
    }
    if (showsRefused && refused.isNotEmpty()) RefusedDialog(refused, model::allow) { showsRefused = false }
}

@Composable
private fun RefusedDialog(refused: Map<String, String>, onAllow: (String) -> Unit, onClose: () -> Unit) =
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.never_saved)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((key, name) in refused) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconAction(D.drawable.oriel_ic_action_close, stringResource(R.string.remove, name)) {
                            onAllow(key)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.done)) }
        }
    )
