package com.oriel.app.ui

import android.content.ActivityNotFoundException
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.R
import com.oriel.app.ui.VaultViewModel.Companion.mainPath
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.design.R as D
import com.oriel.vault.DetailField
import com.oriel.vault.FieldKind
import com.oriel.vault.ItemDetail
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.TotpCode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun BackBar(onBack: () -> Unit, actions: @Composable () -> Unit = {}) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Space.x1)
        .padding(top = Space.x1)
) {
    IconAction(D.drawable.oriel_ic_action_back, stringResource(R.string.back), onBack)
    Spacer(Modifier.weight(1f))
    actions()
}

/** `origin` is the place in the list that the item grows out of. */
@Composable
fun DetailScreen(shown: VaultViewModel.Shown, model: VaultViewModel, sharing: Sharing, origin: String) {
    val copied by model.copied.collectAsStateWithLifecycle()
    val listing by model.listing.collectAsStateWithLifecycle()
    val item = shown.detail.item
    var asksToDelete by remember { mutableStateOf(false) }
    if (asksToDelete) {
        AskDialog(
            question = stringResource(R.string.delete_confirm, item.name),
            action = stringResource(R.string.move_to_trash),
            onCancel = { asksToDelete = false },
            onConfirm = {
                asksToDelete = false
                model.moveToTrash(item)
            }
        )
    }
    Sheet(
        modifier = with(sharing) { Modifier.screen(origin) },
        top = {
            BackBar(model::back) {
                IconAction(D.drawable.oriel_ic_action_edit, stringResource(R.string.edit), model::edit)
                IconAction(D.drawable.oriel_ic_vault_trash, stringResource(R.string.move_to_trash)) {
                    asksToDelete = true
                }
            }
            Title(item, listing?.folders?.get(item.folderId)) {
                ItemMark(item, 64.dp, with(sharing) { Modifier.same("mark $origin") })
            }
        }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .padding(horizontal = Space.x4)
                    .padding(top = Space.x4, bottom = bottomSpace())
            ) {
                if (item.kind == ItemKind.PAYMENT_CARD) BankCard(shown)
                MainActions(shown.detail, copied, model)
                Fields(shown, copied, model)
                Text(
                    text = stringResource(R.string.changed_on, date(item.updatedAt)),
                    color = Oriel.colors.textMuted,
                    style = OrielTokens.Typography.caption.toTextStyle(),
                    modifier = Modifier.padding(horizontal = Space.x4, vertical = Space.x2)
                )
            }
        }
    }
}

@Composable
private fun Title(item: ListedItem, folder: String?, mark: @Composable () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Space.x4),
    modifier = Modifier.padding(start = Space.x5, end = Space.x5, top = Space.x1, bottom = Space.x5)
) {
    mark()
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.x2)
        ) {
            Text(
                text = item.name,
                style = OrielTokens.Typography.heading.toTextStyle(),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() }
            )
            Signs(item)
        }
        item.addresses.firstNotNullOfOrNull(Logos::hostOf)?.let {
            Text(it.removePrefix("www."), color = Oriel.colors.textMuted, maxLines = 1)
        }
        Labels(item, folder, Modifier.padding(top = Space.x2), most = Int.MAX_VALUE)
    }
}

/** What nearly everybody opens an item for. */
@Composable
private fun MainActions(detail: ItemDetail, copied: String?, model: VaultViewModel) {
    val kind = detail.item.kind
    val main = detail.fields.find { it.path == kind.mainPath }
    val address = detail.fields.find { it.kind == FieldKind.ADDRESS && it.isWeb }?.value
    if (main == null && address == null) return
    val label = stringResource(kind.mainName)
    val open = rememberOpener()
    Row(horizontalArrangement = Arrangement.spacedBy(Space.x2)) {
        if (main != null) {
            Button(
                onClick = { model.copy(main, label) },
                shape = RoundedCornerShape(OrielTokens.Radius.xl),
                contentPadding = PaddingValues(horizontal = Space.x4),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
            ) {
                CopyIcon(copied == main.path, tint = Oriel.colors.actionPrimaryFg)
                Spacer(Modifier.width(Space.x2))
                Text(stringResource(kind.copyLabel))
            }
        }
        if (address != null) {
            OutlinedButton(
                onClick = { open(address) },
                shape = RoundedCornerShape(OrielTokens.Radius.xl),
                contentPadding = PaddingValues(horizontal = Space.x4),
                modifier = Modifier.heightIn(min = 52.dp)
            ) {
                Icon(painterResource(D.drawable.oriel_ic_action_open_external), null, Modifier.size(20.dp))
                Spacer(Modifier.width(Space.x2))
                Text(stringResource(R.string.open))
            }
        }
    }
}

@Composable
private fun rememberOpener(): (String) -> Unit {
    val links = LocalUriHandler.current
    return { address ->
        try {
            links.openUri(address)
        } catch (_: ActivityNotFoundException) {
            // A phone without a browser.
        } catch (_: IllegalArgumentException) {
            // The same, as this function reports it.
        }
    }
}

@Composable
private fun Fields(shown: VaultViewModel.Shown, copied: String?, model: VaultViewModel) {
    val detail = shown.detail
    val groups = detail.fields.withOneExpiry().groupBy { it.group }
    for ((group, fields) in groups) {
        Group {
            for (field in fields) FieldRow(field, shown, copied, model)
            if (group == MAIN) Passkeys(detail)
        }
    }
    if (MAIN !in groups && detail.passkeySites.isNotEmpty()) Group { Passkeys(detail) }
    if (detail.attachments.isNotEmpty()) {
        Group {
            for (file in detail.attachments) {
                LabelledRow(stringResource(D.string.oriel_item_type_attachment)) { Text(file) }
            }
        }
    }
}

@Composable
private fun Passkeys(detail: ItemDetail) {
    for (site in detail.passkeySites) {
        LabelledRow(stringResource(D.string.oriel_item_type_passkey)) { Text(site) }
    }
}

/** What belongs together, by the names in the core. */
private val DetailField.group: String
    get() {
        val name = path.substringAfterLast('/')
        return when {
            path == VaultViewModel.NOTES -> VaultViewModel.NOTES
            path.startsWith("/fields") -> "fields"
            kind == FieldKind.ADDRESS -> "sites"
            name in setOf("email", "phone", "company") -> "contact"
            name.startsWith("address") || name in setOf("city", "state", "postal_code", "country") -> "home"
            name in setOf("ssn", "passport_number", "license_number") -> "papers"
            else -> MAIN
        }
    }

private const val MAIN = "main"

private val DetailField.isWeb
    get() = value.orEmpty().let { it.startsWith("https://") || it.startsWith("http://") }

/** Touching it copies. */
@Composable
private fun FieldRow(
    field: DetailField,
    shown: VaultViewModel.Shown,
    copied: String?,
    model: VaultViewModel
) {
    val label = field.label?.takeIf(String::isNotEmpty) ?: stringResource(field.name)
    val isCopied = copied == field.path
    val copy = { model.copy(field, label) }
    when (field.kind) {
        FieldKind.TEXT -> LabelledRow(label, copy, isCopied) { Text(field.value.orEmpty()) }

        FieldKind.TIME -> LabelledRow(label) { Text(field.value?.toLongOrNull()?.let(::date).orEmpty()) }

        FieldKind.ADDRESS -> {
            val address = field.value.orEmpty()
            val open = rememberOpener()
            val action: @Composable () -> Unit = {
                IconAction(D.drawable.oriel_ic_action_open_external, stringResource(R.string.open)) {
                    open(address)
                }
            }
            LabelledRow(label, copy, isCopied, action.takeIf { field.isWeb }) {
                Text(address.removePrefix("https://").removeSuffix("/"))
            }
        }

        FieldKind.SECRET -> SecretRow(label, field, shown.revealed[field.path], isCopied, copy) {
            model.toggle(field)
        }

        FieldKind.TOTP -> CodeRow(label, shown, isCopied, copy, model)
    }
}

@Composable
private fun SecretRow(
    label: String,
    field: DetailField,
    value: String?,
    isCopied: Boolean,
    onCopy: () -> Unit,
    onToggle: () -> Unit
) = LabelledRow(
    label = label,
    onCopy = onCopy,
    isCopied = isCopied,
    action = {
        IconAction(
            if (value == null) D.drawable.oriel_ic_action_reveal else D.drawable.oriel_ic_action_conceal,
            stringResource(
                if (value ==
                    null
                ) {
                    D.string.oriel_action_reveal
                } else {
                    D.string.oriel_action_conceal
                }
            ),
            onToggle
        )
    }
) {
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            // It appears from below, and is covered at once.
            if (targetState == null) {
                fadeIn(Motion.small()) togetherWith ExitTransition.None
            } else {
                (fadeIn(Motion.small()) + slideInVertically(Motion.small()) { it / 2 }) togetherWith
                    fadeOut(Motion.leave())
            }
        },
        label = "secret"
    ) {
        when {
            // Always as long, because the length tells something too.
            it == null -> Hidden("••••••••••")

            // Notes are meant to be read.
            field.path == VaultViewModel.NOTES -> Text(it)

            else -> Text(it, style = OrielTokens.Typography.secret.toTextStyle(), fontFamily = Oriel.mono)
        }
    }
}

@Composable
private fun Hidden(dots: String) {
    val hidden = stringResource(R.string.hidden)
    Text(
        text = dots,
        color = Oriel.colors.textMuted,
        fontFamily = Oriel.mono,
        modifier = Modifier.semantics { contentDescription = hidden }
    )
}

@Composable
private fun CodeRow(
    label: String,
    shown: VaultViewModel.Shown,
    isCopied: Boolean,
    onCopy: () -> Unit,
    model: VaultViewModel
) {
    val code = shown.code
    if (code == null) {
        LabelledRow(
            label = label,
            onCopy = onCopy,
            isCopied = isCopied,
            action = {
                IconAction(
                    D.drawable.oriel_ic_action_reveal,
                    stringResource(D.string.oriel_action_reveal),
                    model::showCode
                )
            }
        ) { Hidden("••••••") }
        return
    }
    LabelledRow(label, onCopy, isCopied, { TimeLeft(code) }) { RollingCode(code.code) }
}

/** Every digit that changes rolls over to the next one. */
@Composable
private fun RollingCode(code: String) {
    val spaced = code.chunked((code.length + 1) / 2).joinToString(" ")
    val style = OrielTokens.Typography.secretLarge.toTextStyle().copy(
        fontFamily = Oriel.mono,
        color = Oriel.colors.textDefault
    )
    Row(Modifier.clearAndSetSemantics { text = AnnotatedString(spaced) }) {
        for ((at, digit) in spaced.withIndex()) {
            AnimatedContent(
                targetState = digit,
                transitionSpec = {
                    val time =
                        tween<IntOffset>(Motion.SMALL, delayMillis = at * STAGGER, easing = Motion.standard)
                    val fade = tween<Float>(Motion.SMALL, delayMillis = at * STAGGER)
                    (slideInVertically(time) { it } + fadeIn(fade)) togetherWith
                        (slideOutVertically(time) { -it } + fadeOut(fade)) using null
                },
                label = "digit"
            ) { Text(it.toString(), style = style) }
        }
    }
}

private const val STAGGER = 24
private const val LARGEST_RING = 1.35f

@Composable
private fun TimeLeft(code: TotpCode) {
    val left = code.remainingSecs.toInt()
    val period = code.periodSecs.toFloat()
    val color = if (left <= 5) Oriel.colors.statusWarningFg else Oriel.colors.textBrand
    // Every second is on its way to the next one, so the ring never jumps.
    val part by animateFloatAsState((left - 1) / period, tween(1000, easing = LinearEasing), label = "time")
    val expires = pluralStringResource(D.plurals.oriel_totp_expires_in, left, left)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clearAndSetSemantics { contentDescription = expires }
    ) {
        CircularProgressIndicator(
            progress = { part },
            color = color,
            trackColor = Oriel.colors.surfaceSubtle,
            strokeWidth = 3.dp,
            gapSize = 0.dp,
            // Room for the number inside it.
            modifier = Modifier.size(34.dp * LocalDensity.current.fontScale.coerceIn(1f, LARGEST_RING))
        )
        Text(left.toString(), color = color, style = OrielTokens.Typography.caption.toTextStyle())
    }
}

@Composable
fun LabelledRow(
    label: String,
    onCopy: (() -> Unit)? = null,
    isCopied: Boolean = false,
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
        .heightIn(min = 64.dp)
        .padding(start = Space.x4, end = Space.x1)
) {
    Column(
        Modifier
            .weight(1f)
            .padding(vertical = Space.x2)
    ) {
        Text(label, color = Oriel.colors.textMuted, style = OrielTokens.Typography.caption.toTextStyle())
        value()
    }
    action?.invoke()
    if (onCopy != null) {
        // The whole row copies, this only shows it.
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CopyIcon(isCopied) }
    }
}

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
fun ConfirmDialog(
    asked: VaultViewModel.Confirmation,
    onConfirm: (password: ByteArray) -> Unit,
    onTyping: () -> Unit,
    onCancel: () -> Unit
) {
    val password = remember { TextFieldState() }
    OnTyping(password, action = onTyping)

    fun submit() {
        if (password.text.isNotEmpty()) onConfirm(password.toBytes())
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(D.string.oriel_reprompt_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.x3),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                asked.item?.let { Text(stringResource(R.string.item_is_protected, it.name)) }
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
            TextButton(onClick = onCancel) { Text(stringResource(D.string.oriel_action_cancel)) }
        }
    )
}

private fun date(millis: Long): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(millis))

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
