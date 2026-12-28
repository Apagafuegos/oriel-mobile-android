package com.oriel.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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

/** A page in front of the vault: the logo, a title and a form, on the slate of the wall around them. */
@Composable
fun FrontPage(title: String, note: String? = null, content: @Composable ColumnScope.() -> Unit) = OnRail {
    Box(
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
                .padding(top = 72.dp, bottom = Space.x6)
                .animateContentSize(Motion.small()),
            verticalArrangement = Arrangement.spacedBy(Space.x4)
        ) {
            WindowMark(88.dp, Modifier.align(Alignment.CenterHorizontally), isDoor = true)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Space.x3, bottom = Space.x4)
            ) {
                Text(
                    text = title,
                    style = OrielTokens.Typography.display.toTextStyle(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }
                )
                if (note != null) Text(note, color = Oriel.colors.textMuted, textAlign = TextAlign.Center)
            }
            content()
        }
    }
}

/** A screen of the open vault: a slate top, and a sheet with everything else. */
@Composable
fun Sheet(
    top: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) = Column(
    modifier
        .fillMaxSize()
        .background(Oriel.colors.railBase)
) {
    OnRail {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(TOP_AND_SIDES)),
            content = top
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .clip(SHEET)
            .background(Oriel.colors.surfaceBase)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        content = content
    )
}

private val TOP_AND_SIDES = WindowInsetsSides.Top + WindowInsetsSides.Horizontal
private val SHEET = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

/** Room at the end of a list for the bar of the system. */
@Composable
fun bottomSpace() = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + Space.x6

/** What belongs together, on a card. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    shape = RoundedCornerShape(OrielTokens.Radius.xl),
    color = Oriel.colors.surfaceRaised,
    contentColor = Oriel.colors.textDefault,
    modifier = modifier.fillMaxWidth()
) {
    Column(Modifier.padding(vertical = Space.x1), content = content)
}

/** A folder or a tag. */
@Composable
fun Pill(text: String, @DrawableRes icon: Int, modifier: Modifier = Modifier) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x1),
    modifier = modifier
        .clip(RoundedCornerShape(OrielTokens.Radius.sm))
        .background(Oriel.colors.surfaceSubtle)
        .padding(horizontal = 6.dp, vertical = 2.dp)
) {
    Icon(painterResource(icon), null, Modifier.size(12.dp), tint = Oriel.colors.textMuted)
    Text(
        text = text,
        color = Oriel.colors.textMuted,
        style = OrielTokens.Typography.caption.toTextStyle(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** Copies, and then shows for a moment that it did. */
@Composable
fun CopyAction(isCopied: Boolean, label: String, onClick: () -> Unit) {
    val done = stringResource(R.string.copied)
    IconButton(
        onClick = onClick,
        modifier = Modifier.semantics {
            contentDescription = if (isCopied) done else label
            if (isCopied) liveRegion = LiveRegionMode.Polite
        }
    ) { CopyIcon(isCopied) }
}

@Composable
fun CopyIcon(isCopied: Boolean, tint: Color = Oriel.colors.textMuted) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(isCopied) {
        if (isCopied) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    }
    AnimatedContent(
        targetState = isCopied,
        transitionSpec = {
            (scaleIn(Motion.small(), 0.4f) + fadeIn(Motion.small())) togetherWith
                (scaleOut(Motion.leave(), 0.4f) + fadeOut(Motion.leave())) using null
        },
        label = "copy"
    ) {
        Icon(
            painterResource(if (it) D.drawable.oriel_ic_action_confirm else D.drawable.oriel_ic_action_copy),
            contentDescription = null,
            tint = if (it && tint == Oriel.colors.textMuted) Oriel.colors.textBrand else tint,
            modifier = Modifier.size(if (it) 24.dp else 20.dp)
        )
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
    Crossfade(isBusy, animationSpec = Motion.small(), label = "busy") {
        if (it) {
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
    isError: Boolean = false,
    /** Opens the keyboard for it. */
    takesFocus: Boolean = false,
    focus: FocusRequester = remember { FocusRequester() },
    /** A button at its end. */
    action: (@Composable () -> Unit)? = null,
    onDone: KeyboardActionHandler? = null
) {
    LaunchedEffect(takesFocus) { if (takesFocus) focus.requestFocus() }
    OutlinedTextField(
        state = state,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        trailingIcon = action,
        isError = isError,
        lineLimits = TextFieldLineLimits.SingleLine,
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

/** A text with several lines. */
@Composable
fun LinesField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Ascii,
    isSecret: Boolean = false,
    /** Every character counts, as in a key. */
    isCode: Boolean = false
) {
    var isShown by remember { mutableStateOf(false) }
    val style = if (isCode) {
        OrielTokens.Typography.secret.toTextStyle().copy(fontFamily = Oriel.mono)
    } else {
        OrielTokens.Typography.body.toTextStyle()
    }
    OutlinedTextField(
        state = state,
        label = { Text(label) },
        textStyle = style.copy(color = Oriel.colors.textDefault),
        trailingIcon = if (isSecret) {
            { ShowAction(isShown) { isShown = !isShown } }
        } else {
            null
        },
        outputTransformation = if (isSecret && !isShown) Covered else null,
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = !isCode),
        shape = RoundedCornerShape(OrielTokens.Radius.md),
        modifier = modifier.fillMaxWidth()
    )
}

/** Dots instead of everything but the ends of the lines. */
private object Covered : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        for (at in 0 until length) if (charAt(at) != '\n') replace(at, at + 1, "•")
    }
}

@Composable
private fun ShowAction(isShown: Boolean, onClick: () -> Unit) = IconAction(
    icon = if (isShown) D.drawable.oriel_ic_action_conceal else D.drawable.oriel_ic_action_reveal,
    label = stringResource(if (isShown) D.string.oriel_action_conceal else D.string.oriel_action_reveal),
    onClick = onClick
)

/** A choice that can be on or off. */
@Composable
fun ChoiceChip(text: String, isChosen: Boolean, enabled: Boolean = true, onClick: () -> Unit) = FilterChip(
    selected = isChosen,
    onClick = onClick,
    enabled = enabled,
    label = { Text(text) },
    shape = RoundedCornerShape(OrielTokens.Radius.full),
    colors = FilterChipDefaults.filterChipColors(
        containerColor = Oriel.colors.surfaceRaised,
        labelColor = Oriel.colors.textDefault,
        selectedContainerColor = Oriel.colors.actionPrimaryBg,
        selectedLabelColor = Oriel.colors.actionPrimaryFg
    ),
    border = FilterChipDefaults.filterChipBorder(
        enabled = enabled,
        selected = isChosen,
        borderColor = Oriel.colors.borderControl
    )
)

/** Something that all, some or none of several items have. */
@Composable
fun MarkChip(
    text: String,
    mark: Mark,
    /** Only one of them can be on. */
    isOneOf: Boolean = false,
    /** Such as `2/8`, if only some have it. */
    share: String? = null,
    onClick: () -> Unit
) {
    val isRemoved = mark == Mark.Removed
    val isOn = mark == Mark.All || mark == Mark.Added
    val icon = when (mark) {
        Mark.All -> D.drawable.oriel_ic_action_confirm

        // It is chosen, not added.
        Mark.Added -> if (isOneOf) D.drawable.oriel_ic_action_confirm else D.drawable.oriel_ic_action_add

        Mark.Removed -> D.drawable.oriel_ic_action_close

        // A minus would look like something that is about to go.
        Mark.Some, Mark.None -> if (isOneOf) R.drawable.none else R.drawable.none_of_many
    }
    val state = when {
        mark == Mark.Some -> ToggleableState.Indeterminate
        else -> ToggleableState(isOn)
    }
    val removal = stringResource(R.string.remove, text)
    FilterChip(
        selected = isOn,
        onClick = onClick,
        label = {
            Text(
                text = if (mark == Mark.Some && share != null) "$text $share" else text,
                textDecoration = TextDecoration.LineThrough.takeIf { isRemoved },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        // Always there, so that nothing moves under the finger.
        leadingIcon = { Icon(painterResource(icon), null, Modifier.size(16.dp)) },
        shape = RoundedCornerShape(OrielTokens.Radius.full),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Oriel.colors.surfaceRaised,
            labelColor = if (isRemoved) Oriel.colors.statusDangerFg else Oriel.colors.textDefault,
            iconColor = if (isRemoved) Oriel.colors.statusDangerFg else Oriel.colors.textMuted,
            selectedContainerColor = Oriel.colors.actionPrimaryBg,
            selectedLabelColor = Oriel.colors.actionPrimaryFg,
            selectedLeadingIconColor = Oriel.colors.actionPrimaryFg
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = isOn,
            borderColor = if (isRemoved) Oriel.colors.statusDangerFg else Oriel.colors.borderControl
        ),
        modifier = Modifier.semantics {
            toggleableState = state
            if (isRemoved) stateDescription = removal
        }
    )
}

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
    /** One more button at its end. */
    action: (@Composable () -> Unit)? = null,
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
            Row {
                action?.invoke()
                ShowAction(isShown) { isShown = !isShown }
            }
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

@Composable
fun LinkButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = TextButton(
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = Space.x3),
    modifier = modifier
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
