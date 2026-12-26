package com.oriel.app.autofill

import android.content.Context
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.core.os.BundleCompat
import com.oriel.app.R
import com.oriel.autofill.FieldKind
import com.oriel.autofill.Form
import com.oriel.autofill.Purpose
import com.oriel.autofill.SlotShape
import com.oriel.autofill.Takes
import com.oriel.autofill.Values

/** What a form wants. Goes from the service to the window that answers, and has nothing of the vault. */
class Ask(
    val purpose: Purpose,
    val packageName: String,
    val webDomain: String?,
    val webScheme: String?,
    val slots: List<Slot>,
    /** The form also has the password that the new one replaces. */
    val isChange: Boolean
) {
    class Slot(
        val id: AutofillId,
        val part: FieldKind,
        val shape: SlotShape,
        /** Of a list. */
        val options: List<String>?
    )

    val parts get() = slots.map { it.part }.toSet()

    /** `null` if the item has nothing for this form. */
    fun answer(context: Context, values: Map<FieldKind, String>): Dataset? {
        val filled = slots.mapNotNull { slot ->
            val value = Values.of(slot.part, values, slot.shape) ?: return@mapNotNull null
            if (slot.options == null) return@mapNotNull slot.id to AutofillValue.forText(value)
            Values.choice(slot.part, value, slot.options)?.let { slot.id to AutofillValue.forList(it) }
        }
        if (filled.isEmpty()) return null
        // It is filled in at once, so nobody ever sees this.
        val view = RemoteViews(context.packageName, R.layout.autofill_row)

        @Suppress("DEPRECATION")
        val builder = Dataset.Builder(view)
        for ((id, value) in filled) {
            @Suppress("DEPRECATION")
            builder.setValue(id, value)
        }
        return builder.build()
    }

    fun toBundle() = Bundle().apply {
        putString("purpose", purpose.name)
        putString("package", packageName)
        putString("domain", webDomain)
        putString("scheme", webScheme)
        putBoolean("change", isChange)
        putParcelableArrayList(
            "slots",
            slots.mapTo(ArrayList()) {
                Bundle().apply {
                    putParcelable("id", it.id)
                    putString("part", it.part.name)
                    putInt("length", it.shape.maxLength ?: -1)
                    putString("hint", it.shape.hint)
                    putInt("digit", it.shape.codeIndex ?: -1)
                    putStringArray("options", it.options?.toTypedArray())
                }
            }
        )
    }

    companion object {
        /** `null` if the form needs nothing from the vault. */
        fun of(form: Form, packageName: String): Ask? {
            val purpose = form.purpose ?: return null
            val slots = form.slots(purpose).map {
                Slot(
                    id = it.field.node.key as AutofillId,
                    part = it.part,
                    shape = SlotShape.of(it.field),
                    options = it.field.node.options.takeIf { _ -> it.field.node.takes == Takes.Choice }
                )
            }
            if (slots.isEmpty()) return null
            val isChange = form.fields.any { it.kind == FieldKind.CurrentPassword }
            return Ask(purpose, packageName, form.webDomain, form.webScheme, slots, isChange)
        }

        fun of(bundle: Bundle) = Ask(
            purpose = Purpose.valueOf(checkNotNull(bundle.getString("purpose"))),
            packageName = checkNotNull(bundle.getString("package")),
            webDomain = bundle.getString("domain"),
            webScheme = bundle.getString("scheme"),
            slots = BundleCompat.getParcelableArrayList(bundle, "slots", Bundle::class.java).orEmpty().map {
                Slot(
                    id = checkNotNull(BundleCompat.getParcelable(it, "id", AutofillId::class.java)),
                    part = FieldKind.valueOf(checkNotNull(it.getString("part"))),
                    shape = SlotShape(
                        maxLength = it.getInt("length").takeIf { length -> length >= 0 },
                        hint = it.getString("hint").orEmpty(),
                        codeIndex = it.getInt("digit").takeIf { digit -> digit >= 0 }
                    ),
                    options = it.getStringArray("options")?.toList()
                )
            },
            isChange = bundle.getBoolean("change")
        )
    }
}
