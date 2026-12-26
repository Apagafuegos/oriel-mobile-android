package com.oriel.autofill

/** Writes the parts of an item the way that a field takes them. */
object Values {
    /** `values` has the parts as they are in the vault. `null` if the item does not have this one. */
    fun of(part: FieldKind, values: Map<FieldKind, String>, slot: SlotShape): String? {
        val month = values[FieldKind.CardExpMonth]?.trim()?.toIntOrNull()?.takeIf { it in MONTHS }
        val year = values[FieldKind.CardExpYear]?.trim()?.takeLast(2)?.takeIf { it.length == 2 }
        val text = when (part) {
            FieldKind.CardExpMonth -> month?.let { twoDigits(it) }

            FieldKind.CardExpYear -> year?.let { if (slot.wantsShortYear) it else CENTURY + it }

            FieldKind.CardExpCombined ->
                if (month == null || year == null) null else expiry(twoDigits(month), year, slot)

            FieldKind.CardNumber -> values[part]?.filter(Char::isDigit)

            else -> values[part]
        }?.takeIf(String::isNotEmpty) ?: return null
        return if (slot.codeIndex == null) text else text.getOrNull(slot.codeIndex)?.toString()
    }

    private fun expiry(month: String, year: String, slot: SlotShape): String {
        val hint = slot.hint.uppercase()
        val separator = if (slot.maxLength == SHORTEST) "" else "/"
        val isLong = "YYYY" in hint || "AAAA" in hint || "JJJJ" in hint
        return month + separator + if (isLong && separator.isNotEmpty()) CENTURY + year else year
    }

    /** Which of the options of a list stands for a value, such as "April" or "04" for a month. */
    fun choice(part: FieldKind, value: String, options: List<String>): Int? {
        val exact = options.indexOfFirst { it.trim().equals(value, ignoreCase = true) }
        if (exact >= 0) return exact
        val number = value.toIntOrNull()
        if (number == null || part !in setOf(FieldKind.CardExpMonth, FieldKind.CardExpYear)) return null
        val same = options.indexOfFirst { option ->
            val digits = option.takeWhile { it.isDigit() || it == ' ' }.trim().toIntOrNull()
            digits == number || (part == FieldKind.CardExpYear && digits == number % HUNDRED)
        }
        if (same >= 0) return same
        // Names of months, with or without a first line that says "Month".
        val first = options.size - MONTHS.last
        val hasNumbers = options.any { it.any(Char::isDigit) }
        return if (part == FieldKind.CardExpMonth && !hasNumbers &&
            first in 0..1
        ) {
            first + number - 1
        } else {
            null
        }
    }

    private fun twoDigits(number: Int) = number.toString().padStart(2, '0')

    private val MONTHS = 1..12
    private const val CENTURY = "20"
    private const val HUNDRED = 100

    /** `0427` */
    private const val SHORTEST = 4
}

/** What a field says about how it wants its value. */
class SlotShape(val maxLength: Int? = null, val hint: String = "", val codeIndex: Int? = null) {
    val wantsShortYear get() = maxLength == 2

    companion object {
        fun of(field: FormField) = with(field.node) {
            SlotShape(
                attributes["maxlength"]?.toIntOrNull()?.takeIf { it >= 0 } ?: maxLength,
                listOfNotNull(attributes["placeholder"], hint, attributes["label"]).joinToString(" "),
                field.codeIndex
            )
        }
    }
}
