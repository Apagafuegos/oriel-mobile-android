package com.oriel.autofill

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId

/** How a field takes a value. */
enum class Takes { Text, Choice }

/** One view of the app that asks, or one element of the page in it. */
class ScreenNode(
    /** The `AutofillId`. Only fields have this. */
    val key: Any? = null,
    val takes: Takes? = null,
    /** Of an HTML element. */
    val tag: String? = null,
    val attributes: Map<String, String> = emptyMap(),
    val hints: List<String> = emptyList(),
    val idEntry: String? = null,
    val hint: String? = null,
    val description: String? = null,
    /** What it shows. For a field, this is what the user has typed. */
    val text: String? = null,
    val inputType: Int = 0,
    val maxLength: Int? = null,
    /** Of a list. */
    val options: List<String> = emptyList(),
    val isButton: Boolean = false,
    val isFocused: Boolean = false,
    val isEnabled: Boolean = true,
    val isVisible: Boolean = true,
    val webDomain: String? = null,
    val webScheme: String? = null,
    val children: List<ScreenNode> = emptyList()
)

/** Everything that the asking app shows. */
fun AssistStructure.toNodes(focused: AutofillId? = null): List<ScreenNode> =
    (0 until windowNodeCount).map { getWindowNodeAt(it).rootViewNode.toNode(focused, isShown = true) }

private fun AssistStructure.ViewNode.toNode(focused: AutofillId?, isShown: Boolean): ScreenNode {
    val html = htmlInfo
    val isVisible = isShown && visibility == View.VISIBLE
    val takes = when (autofillType) {
        View.AUTOFILL_TYPE_TEXT -> Takes.Text
        View.AUTOFILL_TYPE_LIST -> Takes.Choice
        else -> null
    }
    val value = autofillValue
    val options = autofillOptions?.map { it?.toString().orEmpty() }.orEmpty()
    return ScreenNode(
        key = autofillId.takeIf { takes != null },
        takes = takes,
        tag = html?.tag?.lowercase(),
        attributes = html?.attributes.orEmpty().filter { it.first != null && it.second != null }
            .associate { it.first.lowercase() to it.second },
        hints = autofillHints?.filterNotNull().orEmpty(),
        idEntry = idEntry,
        hint = hint,
        description = contentDescription?.toString(),
        text = when {
            value?.isText == true -> value.textValue.toString()
            value?.isList == true -> options.getOrNull(value.listValue)
            else -> text?.toString()
        },
        inputType = inputType,
        maxLength = maxTextLength.takeIf { it >= 0 },
        options = options,
        isButton = className?.endsWith("Button") == true || (isClickable && takes == null),
        isFocused = isFocused || (focused != null && autofillId == focused),
        isEnabled = isEnabled,
        isVisible = isVisible,
        webDomain = webDomain?.takeIf(String::isNotEmpty),
        webScheme = webScheme,
        children = (0 until childCount).map { getChildAt(it).toNode(focused, isVisible) }
    )
}

/** What HTML would call the type of a field, and its `inputmode`. */
internal fun typeOf(inputType: Int): Pair<String?, String?> {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT -> when (variation) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            -> "password" to null

            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            -> "email" to null

            // Many use the one for visible passwords just to keep the keyboard from correcting.
            else -> "text" to null
        }

        InputType.TYPE_CLASS_NUMBER ->
            (if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) "password" else "text") to "numeric"

        InputType.TYPE_CLASS_PHONE -> "tel" to null

        else -> null to null
    }
}
