package com.oriel.app.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.R
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.DetailField
import com.oriel.vault.FieldKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun BackBar(onBack: () -> Unit) = Row(Modifier.padding(start = Space.x1, top = Space.x1)) {
    IconAction(D.drawable.oriel_ic_action_back, stringResource(R.string.back), onBack)
}

@Composable
fun DetailScreen(shown: VaultViewModel.Shown, insets: PaddingValues, model: VaultViewModel) {
    val confirmation by model.confirmation.collectAsStateWithLifecycle()
    val item = shown.detail.item
    Column(
        Modifier
            .fillMaxSize()
            .padding(insets)
    ) {
        BackBar(model::back)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.x4),
                modifier = Modifier.padding(
                    start = Space.x4,
                    end = Space.x4,
                    top = Space.x2,
                    bottom = Space.x4
                )
            ) {
                KindIcon(item.kind)
                Text(
                    text = item.name,
                    style = OrielTokens.Typography.heading.toTextStyle(),
                    modifier = Modifier.semantics { heading() }
                )
            }
            for (field in shown.detail.fields.withOneExpiry()) FieldRow(field, shown, model)
            for (site in shown.detail.passkeySites) {
                LabelledRow(stringResource(D.string.oriel_item_type_passkey)) { Text(site) }
            }
            for (file in shown.detail.attachments) {
                LabelledRow(stringResource(D.string.oriel_item_type_attachment)) { Text(file) }
            }
        }
    }
    confirmation?.let { ConfirmDialog(it, model) }
}

/** The name on the left, the value on the right. Touching it copies. */
@Composable
private fun FieldRow(field: DetailField, shown: VaultViewModel.Shown, model: VaultViewModel) {
    val label = field.label?.takeIf(String::isNotEmpty) ?: stringResource(field.name)
    val links = LocalUriHandler.current
    val copy = { model.copy(field, label) }
    when (field.kind) {
        FieldKind.TEXT -> LabelledRow(label, copy) { Text(field.value.orEmpty()) }

        FieldKind.TIME -> LabelledRow(label) { Text(date(field.value)) }

        FieldKind.ADDRESS -> {
            val address = field.value.orEmpty()
            val isWeb = address.startsWith("https://") || address.startsWith("http://")
            LabelledRow(
                label = label,
                onCopy = copy,
                action = if (!isWeb) {
                    null
                } else {
                    {
                        IconAction(D.drawable.oriel_ic_action_open_external, stringResource(R.string.open)) {
                            try {
                                links.openUri(address)
                            } catch (_: ActivityNotFoundException) {
                                // A phone without a browser.
                            } catch (_: IllegalArgumentException) {
                                // The same, as this function reports it.
                            }
                        }
                    }
                }
            ) { Text(address.removePrefix("https://").removeSuffix("/")) }
        }

        FieldKind.SECRET -> SecretRow(label, field, shown.revealed[field.path], copy) { model.toggle(field) }

        FieldKind.TOTP -> CodeRow(label, shown, copy, model)
    }
}

@Composable
private fun SecretRow(
    label: String,
    field: DetailField,
    value: String?,
    onCopy: () -> Unit,
    onToggle: () -> Unit
) {
    val hidden = stringResource(R.string.hidden)
    LabelledRow(
        label = label,
        onCopy = onCopy,
        isWide = field.path == VaultViewModel.NOTES && value != null,
        action = {
            if (value == null) {
                IconAction(
                    D.drawable.oriel_ic_action_reveal,
                    stringResource(D.string.oriel_action_reveal),
                    onToggle
                )
            } else {
                IconAction(
                    D.drawable.oriel_ic_action_conceal,
                    stringResource(D.string.oriel_action_conceal),
                    onToggle
                )
            }
        }
    ) {
        if (value == null) {
            // Always as long, because the length tells something too.
            Text("••••••••", Modifier.semantics { contentDescription = hidden }, fontFamily = Oriel.mono)
        } else {
            // Notes are meant to be read.
            Text(value, fontFamily = if (field.path == VaultViewModel.NOTES) null else Oriel.mono)
        }
    }
}

@Composable
private fun CodeRow(label: String, shown: VaultViewModel.Shown, onCopy: () -> Unit, model: VaultViewModel) {
    val code = shown.code
    if (code == null) {
        val hidden = stringResource(R.string.hidden)
        LabelledRow(
            label = label,
            onCopy = onCopy,
            action = {
                IconAction(
                    D.drawable.oriel_ic_action_reveal,
                    stringResource(D.string.oriel_action_reveal),
                    model::showCode
                )
            }
        ) { Text("••••••", Modifier.semantics { contentDescription = hidden }, fontFamily = Oriel.mono) }
        return
    }
    val left = code.remainingSecs.toInt()
    val isEnding = left <= 5
    val expires = pluralStringResource(D.plurals.oriel_totp_expires_in, left, left)
    LabelledRow(label, onCopy) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.x3)
        ) {
            val half = (code.code.length + 1) / 2
            Text(
                text = code.code.chunked(half).joinToString(" "),
                style = OrielTokens.Typography.secretLarge.toTextStyle().copy(fontFamily = Oriel.mono)
            )
            CircularProgressIndicator(
                progress = { left / code.periodSecs.toFloat() },
                color = if (isEnding) Oriel.colors.statusWarningFg else Oriel.colors.textBrand,
                trackColor = Oriel.colors.surfaceSubtle,
                strokeWidth = 3.dp,
                gapSize = 0.dp,
                modifier = Modifier
                    .size(24.dp)
                    .semantics { contentDescription = expires }
            )
        }
    }
}

@Composable
fun LabelledRow(
    label: String,
    onCopy: (() -> Unit)? = null,
    /** Puts the value under the label, where it has more room. */
    isWide: Boolean = false,
    action: (@Composable () -> Unit)? = null,
    value: @Composable () -> Unit
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        .then(
            if (onCopy == null) {
                Modifier
            } else {
                Modifier.clickable(
                    onClickLabel = stringResource(D.string.oriel_action_copy),
                    onClick = onCopy
                )
            }
        )
        .heightIn(min = 56.dp)
        .padding(start = Space.x4, end = Space.x1)
) {
    if (isWide || LocalDensity.current.fontScale > LARGE_TEXT) {
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = Space.x2)
        ) {
            Text(label, color = Oriel.colors.textMuted)
            value()
        }
    } else {
        Text(
            text = label,
            color = Oriel.colors.textMuted,
            modifier = Modifier
                .fillMaxWidth(LABEL_WIDTH)
                .padding(end = Space.x3, top = Space.x2, bottom = Space.x2)
        )
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = Space.x2)
        ) { value() }
    }
    action?.invoke()
    if (onCopy != null) {
        // The whole row copies, this only shows it.
        Icon(
            painterResource(D.drawable.oriel_ic_action_copy),
            contentDescription = null,
            tint = Oriel.colors.textMuted,
            modifier = Modifier
                .padding(13.dp)
                .size(22.dp)
        )
    }
}

private const val LARGE_TEXT = 1.3f
private const val LABEL_WIDTH = 0.32f

/** The month and the year of a card as one field, like on the card. */
private fun List<DetailField>.withOneExpiry(): List<DetailField> {
    val month = find { it.path.endsWith("/$EXPIRY_MONTH") }
    val year = find { it.path.endsWith("/exp_year") }
    if (month?.value == null || year?.value == null) return this
    val both = month.copy(
        path = month.path.replace(EXPIRY_MONTH, EXPIRY),
        value = "${month.value}/${year.value}"
    )
    return (this - year).map { if (it == month) both else it }
}

private const val EXPIRY_MONTH = "exp_month"
private const val EXPIRY = "expiry"

@Composable
private fun ConfirmDialog(asked: VaultViewModel.Confirmation, model: VaultViewModel) {
    val password = remember { TextFieldState() }
    OnTyping(password, action = model::clearError)

    fun submit() {
        if (password.text.isNotEmpty()) model.confirm(password.toBytes())
    }
    AlertDialog(
        onDismissRequest = model::cancelConfirmation,
        title = { Text(stringResource(D.string.oriel_reprompt_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(stringResource(R.string.item_is_protected, asked.itemName))
                SecretField(
                    state = password,
                    label = stringResource(D.string.oriel_unlock_master_password),
                    isError = asked.error != null,
                    takesFocus = true,
                    onDone = { submit() }
                )
                ErrorText(asked.error)
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = !asked.isBusy && password.text.isNotEmpty()) {
                Text(stringResource(D.string.oriel_action_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = model::cancelConfirmation) {
                Text(stringResource(D.string.oriel_action_cancel))
            }
        }
    )
}

private fun date(millis: String?): String {
    val time = millis?.toLongOrNull() ?: return ""
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
    return format.format(Instant.ofEpochMilli(time))
}

/** The name of a field that the core knows, see `detail.rs` there. */
private val DetailField.name: Int
    get() {
        val words = path.split('/').filterNot { it.toIntOrNull() != null || it == "uri" || it == "value" }
        return NAMES[words.last()] ?: D.string.oriel_item_type_custom_field
    }

private val NAMES = mapOf(
    "username" to R.string.field_username,
    "password" to R.string.field_password,
    "totp" to D.string.oriel_totp_code,
    "uris" to R.string.field_website,
    "notes" to R.string.field_notes,
    "service" to R.string.field_service,
    "key" to R.string.field_key,
    "secret" to R.string.field_secret,
    "endpoint" to R.string.field_address,
    "bound_domains" to R.string.field_allowed_site,
    "allowed_hosts" to R.string.field_allowed_site,
    "expires_at" to R.string.field_expires,
    "cardholder_name" to R.string.field_name_on_card,
    "brand" to R.string.field_brand,
    "number" to R.string.field_card_number,
    EXPIRY to R.string.field_expires,
    EXPIRY_MONTH to R.string.field_expiry_month,
    "exp_year" to R.string.field_expiry_year,
    "security_code" to R.string.field_security_code,
    "title" to R.string.field_title,
    "first_name" to R.string.field_first_name,
    "middle_name" to R.string.field_middle_name,
    "last_name" to R.string.field_last_name,
    "company" to R.string.field_company,
    "email" to R.string.email,
    "phone" to R.string.field_phone,
    "address1" to R.string.field_address,
    "address2" to R.string.field_address,
    "address3" to R.string.field_address,
    "city" to R.string.field_city,
    "state" to R.string.field_state,
    "postal_code" to R.string.field_postal_code,
    "country" to R.string.field_country,
    "ssn" to R.string.field_ssn,
    "passport_number" to R.string.field_passport,
    "license_number" to R.string.field_license,
    "public_key" to R.string.field_public_key,
    "fingerprint" to R.string.field_fingerprint,
    "private_key" to R.string.field_private_key,
    "passphrase" to R.string.field_passphrase
)
