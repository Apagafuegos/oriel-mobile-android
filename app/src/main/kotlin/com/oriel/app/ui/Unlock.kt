package com.oriel.app.ui

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.withResumed
import com.oriel.app.R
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
class UnlockViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val biometrics: BiometricUnlock,
    private val pin: PinUnlock
) : ViewModel() {
    data class State(
        val isBusy: Boolean = false,
        val error: String? = null,
        val hasBiometrics: Boolean = false,
        val hasPin: Boolean = false,
        /** Not while the system asks for a fingerprint. */
        val takesTyping: Boolean = false
    )

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    /** Again for every time that the vault gets locked. */
    fun refresh() = mutable.update {
        State(hasBiometrics = biometrics.isOn, hasPin = pin.isOn, takesTyping = !biometrics.isOn)
    }

    fun clearError() = mutable.update { it.copy(error = null) }

    fun withPassword(password: ByteArray) = run {
        vault.unlock(password)
        null
    }

    fun withPin(digits: ByteArray) = run {
        when (val result = pin.unlock(digits)) {
            PinUnlock.Result.Done -> null

            PinUnlock.Result.TurnedOff -> context.getString(R.string.pin_turned_off)

            is PinUnlock.Result.Wrong -> context.resources.getQuantityString(
                R.plurals.wrong_pin,
                result.attemptsLeft,
                result.attemptsLeft
            )
        }
    }

    /** The question ends with the activity that asks it. */
    fun withBiometrics(activity: FragmentActivity) = run(activity.lifecycleScope) {
        val title = context.getString(D.string.oriel_unlock_title)
        biometrics.unlock(activity, title, context.getString(D.string.oriel_action_cancel))
        // Cancelling needs no message, but the user has to know why it is gone.
        if (biometrics.isOn) null else context.getString(R.string.biometrics_turned_off)
    }

    fun signOut() = run {
        vault.signOut()
        null
    }

    private fun run(scope: CoroutineScope = viewModelScope, block: suspend () -> String?) {
        if (mutable.value.isBusy) return
        mutable.update { it.copy(isBusy = true, error = null) }
        scope.launch {
            var message: String? = null
            try {
                message = block()
            } catch (error: VaultException) {
                message = context.message(error, vault.retryAt)
            } finally {
                mutable.value = State(false, message, biometrics.isOn, pin.isOn, takesTyping = true)
            }
        }
    }
}

@Composable
fun UnlockScreen(
    vault: VaultState.Locked,
    canSignOut: Boolean = true,
    model: UnlockViewModel = hiltViewModel()
) {
    val state by model.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current as FragmentActivity
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        model.refresh()
        // The system refuses to ask while the app is behind another one.
        if (model.state.value.hasBiometrics) lifecycle.withResumed { model.withBiometrics(activity) }
    }
    var prefersPassword by remember { mutableStateOf(false) }
    var isLeaving by remember { mutableStateOf(false) }
    val password = remember { TextFieldState() }
    val digits = remember { TextFieldState() }
    val usesPin = state.hasPin && !prefersPassword

    val isComplete = if (usesPin) PinUnlock.isPin(digits.toBytes()) else password.text.isNotEmpty()
    OnTyping(password, digits, action = model::clearError)

    fun submit() {
        // Every try with a PIN counts.
        if (!isComplete || state.isBusy) return
        if (usesPin) model.withPin(digits.toBytes()) else model.withPassword(password.toBytes())
        digits.clearText()
    }

    FrontPage(stringResource(D.string.oriel_unlock_title), vault.email) {
        val shaking = Modifier.shakeOn(state.error)
        if (usesPin) {
            SecretField(
                state = digits,
                label = stringResource(R.string.pin),
                modifier = shaking,
                keyboard = KeyboardType.NumberPassword,
                imeAction = ImeAction.Go,
                isError = state.error != null,
                takesFocus = state.takesTyping,
                onDone = { submit() }
            )
        } else {
            SecretField(
                state = password,
                label = stringResource(D.string.oriel_unlock_master_password),
                modifier = shaking,
                imeAction = ImeAction.Go,
                isError = state.error != null,
                takesFocus = state.takesTyping,
                onDone = { submit() }
            )
        }
        ErrorText(state.error)
        MainButton(
            text = stringResource(D.string.oriel_unlock_action),
            isBusy = state.isBusy,
            enabled = isComplete || state.isBusy,
            onClick = ::submit
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (state.hasBiometrics) BiometricButton { model.withBiometrics(activity) }
            if (state.hasPin) {
                LinkButton(stringResource(if (usesPin) R.string.use_master_password else R.string.use_pin)) {
                    prefersPassword = !prefersPassword
                    model.clearError()
                }
            }
            if (canSignOut) LinkButton(stringResource(R.string.sign_out)) { isLeaving = true }
        }
    }
    if (isLeaving) SignOutDialog(0, onCancel = { isLeaving = false }, onSignOut = model::signOut)
}

@Composable
private fun BiometricButton(onClick: () -> Unit) = Surface(
    onClick = onClick,
    shape = CircleShape,
    color = Oriel.colors.surfaceSubtle,
    contentColor = Oriel.colors.textDefault,
    modifier = Modifier
        .padding(vertical = Space.x3)
        .size(80.dp)
) {
    Box(contentAlignment = Alignment.Center) {
        Icon(
            painterResource(D.drawable.oriel_ic_action_biometric_fingerprint),
            contentDescription = stringResource(D.string.oriel_unlock_with_biometrics),
            modifier = Modifier.size(40.dp)
        )
    }
}

/** `unsent` is how many changes the server does not have. */
@Composable
fun SignOutDialog(unsent: Int, onCancel: () -> Unit, onSignOut: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.sign_out_title)) },
    text = {
        Text(
            if (unsent == 0) {
                stringResource(R.string.sign_out_text)
            } else {
                pluralStringResource(R.plurals.sign_out_unsent, unsent, unsent)
            }
        )
    },
    confirmButton = {
        TextButton(
            onClick = {
                onCancel()
                onSignOut()
            }
        ) {
            Text(stringResource(R.string.sign_out), color = Oriel.colors.statusDangerFg)
        }
    },
    dismissButton = {
        TextButton(onClick = onCancel) { Text(stringResource(D.string.oriel_action_cancel)) }
    }
)
