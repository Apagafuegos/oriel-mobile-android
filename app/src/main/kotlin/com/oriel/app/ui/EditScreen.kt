package com.oriel.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oriel.app.R
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.CustomKind
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import kotlinx.coroutines.delay

/** Asks what the new item is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KindSheet(onClose: () -> Unit, onChoose: (ItemKind) -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose,
    containerColor = Oriel.colors.surfaceBase
) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = Space.x4)
    ) {
        Text(
            text = stringResource(R.string.new_item),
            style = OrielTokens.Typography.heading.toTextStyle(),
            modifier = Modifier
                .padding(horizontal = Space.x5)
                .padding(bottom = Space.x3)
                .semantics { heading() }
        )
        for (kind in NEW_KINDS) KindRow(kind) { onChoose(kind) }
    }
}

@Composable
private fun KindRow(kind: ItemKind, onClick: () -> Unit) = TextButton(
    onClick = onClick,
    shape = RoundedCornerShape(OrielTokens.Radius.md),
    modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .padding(horizontal = Space.x2)
) {
    Icon(
        painterResource(kind.icon),
        contentDescription = null,
        tint = Oriel.colors.textBrand,
        modifier = Modifier.size(24.dp)
    )
    Text(
        text = stringResource(kind.label),
        color = Oriel.colors.textDefault,
        style = OrielTokens.Typography.body.toTextStyle(),
        modifier = Modifier
            .padding(start = Space.x4)
            .weight(1f)
    )
}

private val NEW_KINDS = listOf(
    ItemKind.LOGIN,
    ItemKind.PAYMENT_CARD,
    ItemKind.IDENTITY,
    ItemKind.SECURE_NOTE,
    ItemKind.SSH_KEY,
    ItemKind.API_KEY
)

/** Adds an item, or changes one. `folders` has their names by ID. */
@Composable
fun EditScreen(form: ItemForm, folders: Map<String, String>, tags: List<String>, model: VaultViewModel) {
    var asksToDiscard by remember(form) { mutableStateOf(false) }
    val leave = {
        when {
            form.isBusy -> Unit
            form.isChanged -> asksToDiscard = true
            else -> model.leaveForm()
        }
    }
    BackHandler(onBack = leave)
    Sheet(top = {
        FormBar(
            title = stringResource(if (form.id == null) form.kind.label else R.string.edit),
            canSave = !form.isBusy,
            onClose = leave,
            onSave = model::save
        )
    }) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .padding(horizontal = Space.x4)
                    .padding(top = Space.x4, bottom = bottomSpace())
            ) { Entries(form, folders, tags) }
        }
    }
    if (asksToDiscard) {
        AskDialog(
            question = stringResource(R.string.discard_confirm),
            action = stringResource(R.string.discard),
            otherwise = stringResource(R.string.keep_editing),
            onCancel = { asksToDiscard = false },
            onConfirm = model::leaveForm
        )
    }
}

@Composable
fun FormBar(title: String, canSave: Boolean, onClose: () -> Unit, onSave: () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        .padding(start = Space.x1, end = Space.x4, top = Space.x1, bottom = Space.x3)
) {
    IconAction(D.drawable.oriel_ic_action_close, stringResource(D.string.oriel_action_cancel), onClose)
    Text(
        text = title,
        style = OrielTokens.Typography.heading.toTextStyle(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(horizontal = Space.x2)
            .weight(1f)
            .semantics { heading() }
    )
    Button(onClick = onSave, enabled = canSave, shape = RoundedCornerShape(OrielTokens.Radius.md)) {
        Text(stringResource(D.string.oriel_action_save))
    }
}

@Composable
private fun ColumnScope.Entries(form: ItemForm, folders: Map<String, String>, tags: List<String>) {
    ErrorText(form.error)
    val nameFocus = remember { FocusRequester() }
    val keyFocus = remember { FocusRequester() }
    LaunchedEffect(form.refusals) {
        when {
            form.needsName -> nameFocus.requestFocus()
            form.hasWrongKey -> keyFocus.requestFocus()
        }
    }
    OnTyping(form.name) { form.needsName = false }
    PlainField(
        state = form.name,
        label = stringResource(R.string.item_name),
        keyboard = KeyboardType.Text,
        isError = form.needsName,
        takesFocus = form.id == null,
        focus = nameFocus
    )
    if (form.needsName) ErrorText(stringResource(R.string.name_needed))
    Inputs(form, keyFocus)
    if (form.kind == ItemKind.LOGIN) Sites(form)
    LinesField(form.notes, stringResource(R.string.field_notes), keyboard = KeyboardType.Text)
    if (folders.isNotEmpty()) {
        Choice(stringResource(D.string.oriel_item_type_folder)) {
            ChoiceChip(stringResource(R.string.no_folder), form.folderId == null) { form.folderId = null }
            for ((id, name) in folders) ChoiceChip(name, form.folderId == id) { form.folderId = id }
        }
    }
    Tags(form, tags)
    Fields(form)
    SwitchRow(stringResource(R.string.is_favorite), form.isFavorite) { form.isFavorite = it }
    SwitchRow(stringResource(R.string.ask_before_secrets), form.isProtected) { form.isProtected = it }
}

@Composable
private fun ColumnScope.Inputs(form: ItemForm, keyFocus: FocusRequester) {
    for ((input, state) in form.inputs) {
        val label = stringResource(input.label)
        when {
            input == Input.ExpiryMonth -> Row(horizontalArrangement = Arrangement.spacedBy(Space.x3)) {
                PlainField(state, label, input.keyboard, Modifier.weight(1f))
                PlainField(
                    form.inputs.getValue(Input.ExpiryYear),
                    stringResource(Input.ExpiryYear.label),
                    Input.ExpiryYear.keyboard,
                    Modifier.weight(1f)
                )
            }

            // Next to the month.
            input == Input.ExpiryYear -> Unit

            input.hasLines -> LinesField(
                state,
                label,
                if (input == Input.PublicKey) Modifier.focusRequester(keyFocus) else Modifier,
                isSecret = input.isSecret,
                isCode = true
            )

            input == Input.Password -> Password(form, state, label)

            input.isSecret -> SecretField(
                state,
                label,
                keyboard = input.keyboard,
                imeAction = ImeAction.Next
            )

            else -> PlainField(state, label, input.keyboard)
        }
        if (input == Input.PublicKey) {
            OnTyping(state) { form.hasWrongKey = false }
            if (form.hasWrongKey) ErrorText(stringResource(R.string.not_a_public_key))
        }
    }
}

@Composable
private fun ColumnScope.Password(form: ItemForm, state: TextFieldState, label: String) {
    val focus = LocalFocusManager.current
    SecretField(
        state,
        label,
        imeAction = ImeAction.Next,
        action = {
            IconAction(D.drawable.oriel_ic_action_generate, stringResource(R.string.generator)) {
                // The keyboard would be over it.
                focus.clearFocus()
                form.toggleMaker()
            }
        }
    )
    // Still there while it closes.
    var last by remember { mutableStateOf(form.maker) }
    form.maker?.let { last = it }
    AnimatedVisibility(
        visible = form.maker != null,
        enter = expandVertically(Motion.small()) + fadeIn(Motion.small()),
        exit = shrinkVertically(Motion.small()) + fadeOut(Motion.leave())
    ) {
        last?.let {
            Making(it, stringResource(if (it.isLive) R.string.done else R.string.generator_use)) {
                it.use()
                form.maker = null
            }
        }
    }
}

/** The generator, with a button that takes what it has made. */
@Composable
fun Making(maker: Maker, action: String = stringResource(R.string.generator_use), onUse: () -> Unit) = Group {
    val options = maker.options
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(maker) {
        // Once it has its whole size.
        delay(Motion.SMALL.toLong())
        place.bringIntoView()
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.x3),
        modifier = Modifier
            .bringIntoViewRequester(place)
            .padding(horizontal = Space.x4, vertical = Space.x2)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = maker.made,
                style = OrielTokens.Typography.secret.toTextStyle(),
                fontFamily = Oriel.mono,
                modifier = Modifier.weight(1f)
            )
            IconAction(
                D.drawable.oriel_ic_state_syncing,
                stringResource(R.string.generator_again)
            ) { maker.again() }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.x2)) {
            ChoiceChip(stringResource(R.string.generator_password), !options.isPhrase) {
                maker.change(options.copy(isPhrase = false))
            }
            ChoiceChip(stringResource(R.string.generator_passphrase), options.isPhrase) {
                maker.change(options.copy(isPhrase = true))
            }
        }
        if (options.isPhrase) {
            Choice(stringResource(R.string.generator_words)) {
                for (it in Maker.WORD_COUNTS) {
                    ChoiceChip("$it", it == options.words) { maker.change(options.copy(words = it)) }
                }
            }
        } else {
            Choice(stringResource(R.string.generator_length)) {
                for (it in Maker.LENGTHS) {
                    ChoiceChip("$it", it == options.length) { maker.change(options.copy(length = it)) }
                }
            }
            Column {
                SwitchRow(stringResource(R.string.generator_capitals), options.hasCapitals) {
                    maker.change(options.copy(hasCapitals = it))
                }
                SwitchRow(stringResource(R.string.generator_digits), options.hasDigits) {
                    maker.change(options.copy(hasDigits = it))
                }
                SwitchRow(stringResource(R.string.generator_symbols), options.hasSymbols) {
                    maker.change(options.copy(hasSymbols = it))
                }
            }
        }
        OutlinedButton(
            onClick = onUse,
            shape = RoundedCornerShape(OrielTokens.Radius.md),
            border = BorderStroke(1.dp, Oriel.colors.borderControl),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Oriel.colors.textDefault),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) { Text(action) }
    }
}

@Composable
private fun Sites(form: ItemForm) {
    val label = stringResource(R.string.field_website)
    for (site in form.sites) {
        val address = site.address.text.toString()
        PlainField(
            state = site.address,
            label = label,
            keyboard = KeyboardType.Uri,
            action = if (form.sites.size == 1 && address.isEmpty()) {
                null
            } else {
                { Remove(address.ifEmpty { label }) { form.sites.remove(site) } }
            }
        )
    }
    AddButton(R.string.add_website) { form.addSite() }
}

@Composable
private fun Fields(form: ItemForm) {
    // Others stay as they are.
    val known = form.fields.filter { it.kind != null }
    if (known.isNotEmpty()) {
        Text(
            text = stringResource(R.string.custom_fields),
            style = OrielTokens.Typography.bodyStrong.toTextStyle(),
            modifier = Modifier
                .padding(top = Space.x2)
                .semantics { heading() }
        )
    }
    for (field in known) FieldCard(field) { form.fields.remove(field) }
    AddButton(R.string.add_field) { form.addField() }
}

@Composable
private fun FieldCard(field: ItemForm.FieldEntry, onRemove: () -> Unit) = Group {
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.x3),
        modifier = Modifier.padding(horizontal = Space.x4, vertical = Space.x2)
    ) {
        val unnamed = stringResource(D.string.oriel_item_type_custom_field)
        val value = stringResource(R.string.field_value)
        PlainField(
            state = field.name,
            label = stringResource(R.string.field_name),
            keyboard = KeyboardType.Text,
            action = { Remove(field.name.text.toString().ifEmpty { unnamed }, onRemove) }
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.x2)) {
            for (kind in CustomKind.entries) {
                ChoiceChip(stringResource(kind.label), field.kind == kind) {
                    // Yes and no are not texts that somebody would want to keep.
                    if (kind == CustomKind.YesOrNo) {
                        field.value.setTextAndPlaceCursorAtEnd(false.toString())
                    } else if (field.kind == CustomKind.YesOrNo) {
                        field.value.setTextAndPlaceCursorAtEnd("")
                    }
                    field.kind = kind
                }
            }
        }
        when (field.kind) {
            CustomKind.Hidden -> SecretField(field.value, value)

            CustomKind.YesOrNo -> SwitchRow(
                stringResource(R.string.value_yes),
                field.value.text.toString().toBoolean()
            ) { field.value.setTextAndPlaceCursorAtEnd(it.toString()) }

            else -> PlainField(field.value, value, KeyboardType.Text)
        }
    }
}

@Composable
private fun Remove(what: String, onClick: () -> Unit) =
    IconAction(D.drawable.oriel_ic_action_close, stringResource(R.string.remove, what), onClick)

@Composable
private fun AddButton(@StringRes text: Int, onClick: () -> Unit) = TextButton(onClick = onClick) {
    Icon(painterResource(D.drawable.oriel_ic_action_add), null, Modifier.size(20.dp))
    Text(stringResource(text), Modifier.padding(start = Space.x2))
}

/** `known` are those of all items. */
@Composable
private fun Tags(form: ItemForm, known: List<String>) {
    val offered = (known + form.tags).distinct()
    if (offered.isNotEmpty()) {
        Choice(stringResource(R.string.tags)) {
            for (tag in offered) {
                val isChosen = tag in form.tags
                ChoiceChip(tag, isChosen) { if (isChosen) form.tags -= tag else form.tags += tag }
            }
        }
    }
    AddField(form.newTag, R.string.new_tag, R.string.add_tag, form::addTag)
}

@Composable
fun AddField(
    state: TextFieldState,
    @StringRes label: Int,
    @StringRes add: Int,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier
) = PlainField(
    state = state,
    label = stringResource(label),
    modifier = modifier,
    keyboard = KeyboardType.Text,
    imeAction = ImeAction.Done,
    action = if (state.text.isBlank()) {
        null
    } else {
        { IconAction(D.drawable.oriel_ic_action_add, stringResource(add), onAdd) }
    },
    onDone = { onAdd() }
)

/** One or more of a few. */
@Composable
fun Choice(label: String, chips: @Composable () -> Unit) = Column {
    Text(label, color = Oriel.colors.textMuted, style = OrielTokens.Typography.caption.toTextStyle())
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.x2)) { chips() }
}

@Composable
private fun SwitchRow(text: String, isOn: Boolean, onChange: (Boolean) -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x3),
    modifier = Modifier
        .fillMaxWidth()
        .toggleable(isOn, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 48.dp)
) {
    Text(text, Modifier.weight(1f))
    Switch(isOn, onCheckedChange = null)
}

private val CustomKind.label
    get() = when (this) {
        CustomKind.Text -> R.string.value_text
        CustomKind.Hidden -> R.string.value_hidden
        CustomKind.YesOrNo -> R.string.value_yes_or_no
    }

private val Input.keyboard
    get() = when (this) {
        Input.CardNumber, Input.SecurityCode -> KeyboardType.NumberPassword
        Input.ExpiryMonth, Input.ExpiryYear -> KeyboardType.Number
        Input.Email -> KeyboardType.Email
        Input.Phone -> KeyboardType.Phone
        Input.Endpoint -> KeyboardType.Uri
        else -> if (isSecret) KeyboardType.Password else KeyboardType.Text
    }

private val Input.label
    get() = when (this) {
        Input.Username -> R.string.field_username
        Input.Password -> R.string.field_password
        Input.AuthenticatorKey -> R.string.field_authenticator_key
        Input.CardNumber -> R.string.field_card_number
        Input.ExpiryMonth -> R.string.field_expiry_month
        Input.ExpiryYear -> R.string.field_expiry_year
        Input.SecurityCode -> R.string.field_security_code
        Input.NameOnCard -> R.string.field_name_on_card
        Input.Brand -> R.string.field_brand
        Input.Title -> R.string.field_title
        Input.FirstName -> R.string.field_first_name
        Input.MiddleName -> R.string.field_middle_name
        Input.LastName -> R.string.field_last_name
        Input.Company -> R.string.field_company
        Input.Email -> R.string.email
        Input.Phone -> R.string.field_phone
        Input.Address1 -> R.string.field_address1
        Input.Address2 -> R.string.field_address2
        Input.Address3 -> R.string.field_address3
        Input.City -> R.string.field_city
        Input.State -> R.string.field_state
        Input.PostalCode -> R.string.field_postal_code
        Input.Country -> R.string.field_country
        Input.Ssn -> R.string.field_ssn
        Input.PassportNumber -> R.string.field_passport
        Input.LicenseNumber -> R.string.field_license
        Input.Service -> R.string.field_service
        Input.Key -> R.string.field_key
        Input.Secret -> R.string.field_secret
        Input.Endpoint -> R.string.field_address
        Input.AllowedSites -> R.string.field_allowed_sites
        Input.PrivateKey -> R.string.field_private_key
        Input.Passphrase -> R.string.field_passphrase
        Input.PublicKey -> R.string.field_public_key
    }

/** Before something that cannot be taken back, or that goes to somebody new. */
@Composable
fun AskDialog(
    question: String,
    action: String,
    onCancel: () -> Unit,
    otherwise: String = stringResource(D.string.oriel_action_cancel),
    detail: String? = null,
    isWarning: Boolean = true,
    onConfirm: () -> Unit
) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(question) },
    text = detail?.let { { Text(it) } },
    confirmButton = {
        if (isWarning) {
            TextButton(onClick = onConfirm) { Text(action, color = Oriel.colors.statusDangerFg) }
        } else {
            Button(onClick = onConfirm, shape = RoundedCornerShape(OrielTokens.Radius.md)) { Text(action) }
        }
    },
    dismissButton = {
        TextButton(onClick = onCancel) { Text(otherwise) }
    }
)
