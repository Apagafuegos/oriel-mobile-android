package com.oriel.app.ui

import android.content.Context
import android.content.res.Resources
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.oriel.app.Preferences
import com.oriel.app.R
import com.oriel.app.Settings
import com.oriel.app.agents.Agents
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.security.BiometricUnlock
import com.oriel.security.PinUnlock
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val settings: Settings,
    private val biometrics: BiometricUnlock,
    private val pin: PinUnlock,
    private val agents: Agents
) : ViewModel() {
    data class State(
        val hasBiometrics: Boolean,
        val hasPin: Boolean,
        /** Why biometrics cannot be turned on. */
        val biometricsNote: Int?,
        val isBusy: Boolean = false,
        val isSettingPin: Boolean = false,
        val error: String? = null,
        /** Asks whether to sign out, with how many changes the server does not have. */
        val leaving: Int? = null
    )

    val preferences = settings.current
    private val mutable = MutableStateFlow(read())
    val state = mutable.asStateFlow()

    private fun read() = State(
        hasBiometrics = biometrics.isOn,
        hasPin = pin.isOn,
        biometricsNote = when (biometrics.availability()) {
            BiometricUnlock.Availability.Ready -> null
            BiometricUnlock.Availability.NotEnrolled -> R.string.biometrics_not_set_up
            BiometricUnlock.Availability.WeakOnly -> R.string.biometrics_weak
            BiometricUnlock.Availability.None -> R.string.biometrics_unavailable
        }
    )

    fun refresh() {
        mutable.value = read()
    }

    fun change(next: Preferences) = settings.update(next)

    fun toggleBiometrics(activity: FragmentActivity) = run(activity.lifecycleScope) {
        if (biometrics.isOn) {
            biometrics.turnOff()
        } else {
            val title = context.getString(D.string.oriel_unlock_with_biometrics)
            biometrics.turnOn(activity, title, context.getString(D.string.oriel_action_cancel))
        }
        mutable.value = read()
    }

    fun togglePin() {
        if (!pin.isOn) {
            mutable.update { it.copy(isSettingPin = true, error = null) }
            return
        }
        run {
            pin.turnOff()
            mutable.value = read()
        }
    }

    /** Asks for the password, so that nobody else can add a PIN to a phone that lies open. */
    fun setPin(password: ByteArray, digits: ByteArray, repeated: ByteArray) = run {
        val problem = when {
            !PinUnlock.isPin(digits) -> R.string.error_pin_too_short
            !digits.contentEquals(repeated) -> R.string.error_pin_not_the_same
            else -> null
        }
        repeated.fill(0)
        if (problem != null) {
            password.fill(0)
            digits.fill(0)
            mutable.update { it.copy(error = context.getString(problem)) }
            return@run
        }
        vault.confirm(password)
        val isOn = pin.turnOn(digits)
        mutable.value = read().let {
            if (isOn) {
                it
            } else {
                it.copy(
                    isSettingPin = true,
                    error = context.getString(R.string.pin_unavailable)
                )
            }
        }
    }

    fun cancelPin() = mutable.update { it.copy(isSettingPin = false, error = null) }

    fun lock() {
        // The agents first. They could still work with a vault that is locked by itself.
        agents.lockNow()
        vault.lock()
    }

    /** Whether there is a page for agents. */
    val hasAgents get() = agents.isOffered

    fun askToLeave() = run {
        val unsent = vault.pendingCount()
        mutable.update { it.copy(leaving = unsent) }
    }

    fun stay() = mutable.update { it.copy(leaving = null) }

    fun signOut() = run { vault.signOut() }

    private fun run(scope: CoroutineScope = viewModelScope, block: suspend () -> Unit) {
        if (mutable.value.isBusy) return
        mutable.update { it.copy(isBusy = true, error = null) }
        scope.launch {
            try {
                block()
            } catch (error: VaultException) {
                mutable.update { it.copy(error = context.message(error, vault.retryAt)) }
            } finally {
                mutable.update { it.copy(isBusy = false) }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    vault: VaultState.Unlocked,
    onBack: () -> Unit,
    model: SettingsViewModel = hiltViewModel(),
    onAgents: () -> Unit,
    onOrganize: () -> Unit,
    onImport: () -> Unit
) {
    val state by model.state.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val activity = LocalActivity.current as FragmentActivity
    val resources = LocalResources.current
    // The user may have come back from the settings of the phone.
    LifecycleResumeEffect(Unit) {
        if (!state.isBusy && !state.isSettingPin) model.refresh()
        onPauseOrDispose {}
    }
    Sheet(top = {
        BackBar(onBack)
        Text(
            text = stringResource(R.string.settings),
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
                .verticalScroll(rememberScrollState())
        ) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .padding(horizontal = Space.x4)
                    .padding(bottom = bottomSpace())
            ) {
                SetupRows()
                ListTitle(stringResource(R.string.unlocking))
                Group {
                    SwitchRow(
                        icon = D.drawable.oriel_ic_action_biometric_fingerprint,
                        label = stringResource(R.string.biometrics),
                        note = state.biometricsNote?.let { stringResource(it) },
                        isOn = state.hasBiometrics,
                        enabled = state.hasBiometrics || state.biometricsNote == null,
                        onChange = { model.toggleBiometrics(activity) }
                    )
                    SwitchRow(
                        icon = D.drawable.oriel_ic_state_locked,
                        label = stringResource(R.string.pin),
                        isOn = state.hasPin,
                        onChange = model::togglePin
                    )
                    ChoiceRow(
                        icon = D.drawable.oriel_ic_action_one_time_code,
                        label = stringResource(R.string.lock_after),
                        choices = Preferences.LOCK_CHOICES,
                        current = preferences.lockAfterMinutes,
                        name = resources::lockChoice,
                        onChoose = { model.change(preferences.copy(lockAfterMinutes = it)) }
                    )
                    SwitchRow(
                        icon = D.drawable.oriel_ic_action_conceal,
                        label = stringResource(R.string.lock_with_screen),
                        isOn = preferences.lockWithScreen,
                        onChange = {
                            model.change(preferences.copy(lockWithScreen = !preferences.lockWithScreen))
                        }
                    )
                }
                ListTitle(stringResource(R.string.clipboard))
                Group {
                    ChoiceRow(
                        icon = D.drawable.oriel_ic_action_copied,
                        label = stringResource(R.string.clear_after),
                        choices = Preferences.CLIPBOARD_CHOICES,
                        current = preferences.clearClipboardSeconds,
                        name = resources::clipboardChoice,
                        onChoose = { model.change(preferences.copy(clearClipboardSeconds = it)) }
                    )
                }
                ListTitle(stringResource(R.string.account))
                Group {
                    LabelledRow(stringResource(R.string.email)) { Text(vault.email) }
                    LabelledRow(stringResource(R.string.server_address)) {
                        Text(vault.server.removePrefix("https://"))
                    }
                }
                Group(Modifier.padding(top = Space.x3)) {
                    if (model.hasAgents) {
                        ActionRow(
                            D.drawable.oriel_ic_state_agent_active,
                            stringResource(R.string.agents),
                            onAgents
                        )
                    }
                    ActionRow(D.drawable.oriel_ic_vault_tags, stringResource(R.string.organize), onOrganize)
                    ActionRow(
                        D.drawable.oriel_ic_action_import,
                        stringResource(R.string.import_title),
                        onImport
                    )
                    ActionRow(
                        D.drawable.oriel_ic_action_lock,
                        stringResource(D.string.oriel_action_lock),
                        model::lock
                    )
                    ActionRow(
                        D.drawable.oriel_ic_action_sign_out,
                        stringResource(R.string.sign_out),
                        model::askToLeave
                    )
                }
            }
        }
    }
    if (state.isSettingPin) PinDialog(state, model)
    state.leaving?.let { SignOutDialog(it, model::stay, model::signOut) }
}

private fun Resources.lockChoice(minutes: Int) =
    if (minutes == 0) getString(R.string.at_once) else getQuantityString(R.plurals.minutes, minutes, minutes)

private fun Resources.clipboardChoice(seconds: Int) =
    if (seconds == 0) getString(R.string.never) else getQuantityString(R.plurals.seconds, seconds, seconds)

@Composable
private fun SettingRow(
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    value: @Composable () -> Unit
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x4),
    modifier = modifier
        .fillMaxWidth()
        .heightIn(min = 60.dp)
        .padding(horizontal = Space.x4, vertical = Space.x2)
) {
    SettingIcon(icon)
    if (LocalDensity.current.fontScale > LARGE_TEXT) {
        Column {
            Text(label)
            value()
        }
    } else {
        Text(label, Modifier.weight(1f))
        value()
    }
}

@Composable
private fun SettingIcon(@DrawableRes icon: Int) =
    Icon(painterResource(icon), null, Modifier.size(22.dp), tint = Oriel.colors.textBrand)

@Composable
fun ActionRow(@DrawableRes icon: Int, label: String, onClick: () -> Unit) =
    SettingRow(icon, label, Modifier.clickable(onClick = onClick)) {}

/** Something that is turned on and off in the settings of the phone. */
@Composable
fun OnOffRow(@DrawableRes icon: Int, label: String, isOn: Boolean, onClick: () -> Unit) =
    SettingRow(icon, label, Modifier.clickable(onClick = onClick)) {
        Text(
            text = stringResource(if (isOn) R.string.is_on else R.string.is_off),
            color = if (isOn) Oriel.colors.textBrand else Oriel.colors.textMuted
        )
    }

@Composable
fun SwitchRow(
    @DrawableRes icon: Int,
    label: String,
    isOn: Boolean,
    note: String? = null,
    enabled: Boolean = true,
    onChange: () -> Unit
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x4),
    modifier = Modifier
        .fillMaxWidth()
        .toggleable(isOn, enabled, Role.Switch) { onChange() }
        .heightIn(min = 60.dp)
        .padding(horizontal = Space.x4, vertical = Space.x2)
) {
    SettingIcon(icon)
    Column(Modifier.weight(1f)) {
        Text(label)
        if (note != null) {
            Text(note, color = Oriel.colors.textMuted, style = OrielTokens.Typography.caption.toTextStyle())
        }
    }
    Switch(checked = isOn, onCheckedChange = null, enabled = enabled)
}

@Composable
private fun ChoiceRow(
    @DrawableRes icon: Int,
    label: String,
    choices: List<Int>,
    current: Int,
    name: (Int) -> String,
    onChoose: (Int) -> Unit
) {
    var isOpen by remember { mutableStateOf(false) }
    SettingRow(icon, label, Modifier.clickable { isOpen = true }) {
        Box {
            Text(name(current), color = Oriel.colors.textMuted)
            DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
                for (choice in choices) {
                    DropdownMenuItem(
                        text = { Text(name(choice)) },
                        onClick = {
                            isOpen = false
                            onChoose(choice)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PinDialog(state: SettingsViewModel.State, model: SettingsViewModel) {
    val password = remember { TextFieldState() }
    val digits = remember { TextFieldState() }
    val repeated = remember { TextFieldState() }
    fun submit() = model.setPin(password.toBytes(), digits.toBytes(), repeated.toBytes())
    AlertDialog(
        onDismissRequest = model::cancelPin,
        title = { Text(stringResource(R.string.set_pin)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(stringResource(R.string.pin_explained))
                SecretField(
                    state = password,
                    label = stringResource(D.string.oriel_unlock_master_password),
                    imeAction = ImeAction.Next
                )
                SecretField(
                    state = digits,
                    label = stringResource(R.string.new_pin),
                    keyboard = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Next
                )
                SecretField(
                    state = repeated,
                    label = stringResource(R.string.repeat_pin),
                    keyboard = KeyboardType.NumberPassword,
                    onDone = { submit() }
                )
                ErrorText(state.error)
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = !state.isBusy) {
                Text(stringResource(D.string.oriel_action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = model::cancelPin) { Text(stringResource(D.string.oriel_action_cancel)) }
        }
    )
}
