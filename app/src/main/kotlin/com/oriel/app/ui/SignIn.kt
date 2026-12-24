package com.oriel.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.oriel.app.R
import com.oriel.app.ui.SignInViewModel.Place
import com.oriel.design.R as D
import com.oriel.vault.Problem
import com.oriel.vault.SignInResult
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class SignInViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway
) : ViewModel() {
    data class State(
        val isBusy: Boolean = false,
        val needsCode: Boolean = false,
        val error: String? = null,
        val place: Place = Place.Form
    )

    /** What an error is about. */
    enum class Place { Form, Password, Repeated }

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private var work: Job? = null

    fun signIn(server: String, email: String, password: ByteArray) = run {
        val result = vault.signIn(server, email, password)
        mutable.update { it.copy(needsCode = result == SignInResult.SecondFactor) }
    }

    fun register(server: String, email: String, password: ByteArray) =
        run { vault.register(server, email, password) }

    fun secondFactor(code: String, isRecoveryCode: Boolean) = run {
        vault.secondFactor(code, isRecoveryCode)
        mutable.value = State()
    }

    fun failRepeated() = mutable.update {
        it.copy(error = context.getString(R.string.error_not_the_same), place = Place.Repeated)
    }

    fun clearError() = mutable.update { it.copy(error = null) }

    fun startOver() {
        work?.cancel()
        mutable.value = State()
    }

    private fun run(block: suspend () -> Unit) {
        if (mutable.value.isBusy) return
        mutable.update { it.copy(isBusy = true, error = null) }
        work = viewModelScope.launch {
            try {
                block()
            } catch (error: VaultException) {
                val message = context.resources.message(error, wrongPassword = R.string.error_wrong_password)
                val place = if (error.problem == Problem.WeakPassword) Place.Password else Place.Form
                mutable.update { it.copy(error = message, place = place) }
            } finally {
                mutable.update { it.copy(isBusy = false) }
            }
        }
    }
}

/** `server` and `email` are those of the last account. */
@Composable
fun SignInScreen(
    server: String?,
    email: String?,
    onBack: (() -> Unit)? = null,
    model: SignInViewModel = hiltViewModel()
) {
    val state by model.state.collectAsStateWithLifecycle()
    // Only in memory. What Android saves for later would reach the storage of the phone.
    val serverField = remember { TextFieldState(server.orEmpty()) }
    val emailField = remember { TextFieldState(email.orEmpty()) }
    if (state.needsCode) {
        SecondFactor(state, model)
        return
    }
    var isNew by remember { mutableStateOf(false) }
    val password = remember { TextFieldState() }
    val repeated = remember { TextFieldState() }
    BackHandler(enabled = isNew || onBack != null) {
        if (isNew) isNew = false else onBack?.invoke()
    }

    val keyboard = LocalSoftwareKeyboardController.current
    OnTyping(serverField, emailField, password, repeated, action = model::clearError)

    fun submit() {
        // The new account needs the whole screen for what may be wrong.
        if (isNew) keyboard?.hide()
        val address = serverField.text.toString()
        val name = emailField.text.toString()
        when {
            !isNew -> model.signIn(address, name, password.toBytes())
            !password.text.contentEquals(repeated.text) -> model.failRepeated()
            else -> model.register(address, name, password.toBytes())
        }
    }

    val isComplete =
        serverField.text.isNotBlank() && emailField.text.isNotBlank() && password.text.isNotEmpty()
    FrontPage(stringResource(if (isNew) R.string.create_account else R.string.sign_in)) {
        PlainField(
            state = serverField,
            label = stringResource(R.string.server_address),
            keyboard = KeyboardType.Uri,
            placeholder = "https://vault.example.com"
        )
        PlainField(emailField, stringResource(R.string.email), KeyboardType.Email)
        SecretField(
            state = password,
            label = stringResource(D.string.oriel_unlock_master_password),
            imeAction = if (isNew) ImeAction.Next else ImeAction.Go,
            isError = state.error != null && state.place == Place.Password,
            onDone = if (isNew) null else ({ if (isComplete) submit() })
        )
        if (state.place == Place.Password) ErrorText(state.error)
        if (isNew) {
            SecretField(
                state = repeated,
                label = stringResource(R.string.repeat_master_password),
                imeAction = ImeAction.Go,
                isError = state.error != null && state.place == Place.Repeated,
                onDone = { if (isComplete) submit() }
            )
            if (state.place == Place.Repeated) ErrorText(state.error)
            Text(stringResource(D.string.oriel_unlock_no_recovery), color = Oriel.colors.textMuted)
        }
        if (state.place == Place.Form) ErrorText(state.error)
        MainButton(
            text = stringResource(if (isNew) R.string.create_account else R.string.sign_in),
            isBusy = state.isBusy,
            enabled = isComplete,
            onClick = ::submit
        )
        LinkButton(
            text = stringResource(if (isNew) R.string.sign_in else R.string.create_account),
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            isNew = !isNew
            model.startOver()
        }
    }
}

@Composable
private fun SecondFactor(state: SignInViewModel.State, model: SignInViewModel) {
    var isRecovery by remember { mutableStateOf(false) }
    val code = remember(isRecovery) { TextFieldState() }
    OnTyping(code, action = model::clearError)

    fun submit() {
        if (code.text.isNotBlank()) model.secondFactor(code.text.toString(), isRecovery)
    }
    BackHandler { model.startOver() }
    FrontPage(stringResource(if (isRecovery) R.string.recovery_code else D.string.oriel_totp_code)) {
        PlainField(
            state = code,
            label = stringResource(if (isRecovery) R.string.recovery_code else R.string.code_from_app),
            keyboard = if (isRecovery) KeyboardType.Password else KeyboardType.Number,
            modifier = Modifier.shakeOn(state.error),
            imeAction = ImeAction.Go,
            onDone = { submit() }
        )
        ErrorText(state.error)
        MainButton(stringResource(R.string.sign_in), state.isBusy, code.text.isNotBlank(), ::submit)
        LinkButton(
            text = stringResource(if (isRecovery) R.string.use_code_from_app else R.string.use_recovery_code),
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            isRecovery = !isRecovery
            model.clearError()
        }
    }
}
