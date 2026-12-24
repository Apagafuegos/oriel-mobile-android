package com.oriel.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.oriel.app.R
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import kotlinx.coroutines.flow.drop

/** From this text size on, a value goes under its label instead of next to it. */
const val LARGE_TEXT = 1.3f

/** What was typed, for something that wipes it. */
fun TextFieldState.toBytes(): ByteArray = text.toString().toByteArray()

/** A page in front of the vault: the logo, a title and a form. */
@Composable
fun FrontPage(title: String, content: @Composable ColumnScope.() -> Unit) = Box(
    modifier = Modifier
        .fillMaxSize()
        .safeDrawingPadding()
        .imePadding()
        .verticalScroll(rememberScrollState()),
    contentAlignment = Alignment.TopCenter
) {
    Column(
        modifier = Modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .padding(horizontal = Space.x6)
            .padding(top = 72.dp, bottom = Space.x6),
        verticalArrangement = Arrangement.spacedBy(Space.x4)
    ) {
        Image(painterResource(R.drawable.logo), contentDescription = null, Modifier.size(56.dp))
        Text(
            text = title,
            style = OrielTokens.Typography.heading.toTextStyle(),
            modifier = Modifier
                .padding(bottom = Space.x2)
                .semantics { heading() }
        )
        content()
    }
}

@Composable
fun MainButton(text: String, isBusy: Boolean, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick = { if (!isBusy) onClick() },
    enabled = enabled,
    shape = RoundedCornerShape(OrielTokens.Radius.md),
    modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
) {
    if (isBusy) {
        CircularProgressIndicator(
            color = Oriel.colors.actionPrimaryFg,
            strokeWidth = 2.dp,
            modifier = Modifier
                .size(20.dp)
                .semantics { contentDescription = text }
        )
    } else {
        Text(text)
    }
}

@Composable
fun ErrorText(text: String?) {
    if (text == null) return
    // The keyboard may be over it.
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(text) { place.bringIntoView() }
    Text(
        text = text,
        color = Oriel.colors.statusDangerFg,
        modifier = Modifier
            .bringIntoViewRequester(place)
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
fun PlainField(
    state: TextFieldState,
    label: String,
    keyboard: KeyboardType,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    imeAction: ImeAction = ImeAction.Next,
    onDone: KeyboardActionHandler? = null
) = OutlinedTextField(
    state = state,
    label = { Text(label) },
    placeholder = placeholder?.let { { Text(it) } },
    lineLimits = TextFieldLineLimits.SingleLine,
    keyboardOptions = KeyboardOptions(
        keyboardType = keyboard,
        autoCorrectEnabled = false,
        imeAction = imeAction
    ),
    onKeyboardAction = onDone,
    shape = RoundedCornerShape(OrielTokens.Radius.md),
    modifier = modifier.fillMaxWidth()
)

@Composable
fun SecretField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Password,
    imeAction: ImeAction = ImeAction.Done,
    isError: Boolean = false,
    /** Opens the keyboard for it. */
    takesFocus: Boolean = false,
    onDone: KeyboardActionHandler? = null
) {
    var isShown by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(takesFocus) { if (takesFocus) focus.requestFocus() }
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        textObfuscationMode = if (isShown) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        textStyle = TextStyle(
            fontFamily = Oriel.mono,
            fontSize = OrielTokens.Typography.secret.fontSize,
            color = Oriel.colors.textDefault
        ),
        isError = isError,
        trailingIcon = {
            IconAction(
                icon = if (isShown) D.drawable.oriel_ic_action_conceal else D.drawable.oriel_ic_action_reveal,
                label = stringResource(
                    if (isShown) D.string.oriel_action_conceal else D.string.oriel_action_reveal
                ),
                onClick = { isShown = !isShown }
            )
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            autoCorrectEnabled = false,
            imeAction = imeAction
        ),
        onKeyboardAction = onDone,
        shape = RoundedCornerShape(OrielTokens.Radius.md),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focus)
    )
}

/** Runs `action` when something is typed. What the app itself empties does not count. */
@Composable
fun OnTyping(vararg fields: TextFieldState, action: () -> Unit) {
    for (field in fields) {
        LaunchedEffect(field) {
            snapshotFlow { field.text.toString() }.drop(1).collect { if (it.isNotEmpty()) action() }
        }
    }
}

/** Its text starts where the fields above it do. */
@Composable
fun LinkButton(text: String, onClick: () -> Unit) = TextButton(
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = Space.x3),
    modifier = Modifier.offset(x = -Space.x3)
) {
    Text(text)
}

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = IconButton(onClick = onClick) {
    Icon(
        painterResource(icon),
        contentDescription = label,
        tint = Oriel.colors.textMuted,
        modifier = Modifier.size(22.dp)
    )
}
