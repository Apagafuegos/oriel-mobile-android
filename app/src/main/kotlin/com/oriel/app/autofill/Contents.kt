package com.oriel.app.autofill

import android.content.Context
import android.os.Build
import android.widget.Toast
import com.oriel.app.Settings
import com.oriel.autofill.FieldKind
import com.oriel.design.R as D
import com.oriel.security.SecretClipboard
import com.oriel.vault.ItemDetail
import com.oriel.vault.ItemKind
import com.oriel.vault.VaultGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Reads from an item what a form asks for. */
class Contents @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val clipboard: SecretClipboard,
    private val settings: Settings
) {
    suspend fun of(itemId: String, parts: Set<FieldKind>, isConfirmed: Boolean): Map<FieldKind, String> {
        val detail = vault.detail(itemId)
        val paths = PATHS[detail.item.kind].orEmpty()
        return buildMap {
            for (part in parts + parts.flatMap { NEEDS[it].orEmpty() }) {
                val value = when {
                    part == FieldKind.Totp ->
                        if (detail.item.hasTotp) vault.totp(itemId, isConfirmed).code else null

                    part == FieldKind.FullName -> NAMES.mapNotNull { read(detail, it, isConfirmed) }
                        .joinToString(" ")

                    else -> paths[part]?.let { read(detail, it, isConfirmed) }
                }
                if (!value.isNullOrEmpty()) put(part, value)
            }
        }
    }

    private suspend fun read(detail: ItemDetail, path: String, isConfirmed: Boolean): String? {
        val field = detail.fields.find { it.path == path } ?: return null
        return field.value ?: vault.withSecret(detail.item.id, path, isConfirmed) { it.decodeToString() }
    }

    /** For the next page, which asks for it. */
    suspend fun copyCode(itemId: String, isConfirmed: Boolean) {
        val label = context.getString(D.string.oriel_totp_code)
        clipboard.copy(label, vault.totp(itemId, isConfirmed).code, settings.current.value.clearClipboard)
        // Later versions of Android show this themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val text = context.getString(D.string.oriel_clipboard_copied, label)
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val IDENTITY = "/data/identity"
        const val CARD = "/data/payment_card"

        val NAMES = listOf("$IDENTITY/first_name", "$IDENTITY/middle_name", "$IDENTITY/last_name")

        /** Both ends of a date in one field. */
        val NEEDS =
            mapOf(FieldKind.CardExpCombined to listOf(FieldKind.CardExpMonth, FieldKind.CardExpYear))

        val PATHS = mapOf(
            ItemKind.LOGIN to mapOf(
                FieldKind.Username to "/data/login/username",
                FieldKind.CurrentPassword to "/data/login/password"
            ),
            ItemKind.PAYMENT_CARD to mapOf(
                FieldKind.Cardholder to "$CARD/cardholder_name",
                FieldKind.CardNumber to "$CARD/number",
                FieldKind.CardExpMonth to "$CARD/exp_month",
                FieldKind.CardExpYear to "$CARD/exp_year",
                FieldKind.CardCvv to "$CARD/security_code"
            ),
            ItemKind.IDENTITY to mapOf(
                FieldKind.Username to "$IDENTITY/username",
                FieldKind.Email to "$IDENTITY/email",
                FieldKind.Phone to "$IDENTITY/phone",
                FieldKind.GivenName to "$IDENTITY/first_name",
                FieldKind.FamilyName to "$IDENTITY/last_name",
                FieldKind.Company to "$IDENTITY/company",
                FieldKind.AddressLine1 to "$IDENTITY/address1",
                FieldKind.AddressLine2 to "$IDENTITY/address2",
                FieldKind.City to "$IDENTITY/city",
                FieldKind.Region to "$IDENTITY/state",
                FieldKind.PostalCode to "$IDENTITY/postal_code",
                FieldKind.Country to "$IDENTITY/country"
            )
        )
    }
}
