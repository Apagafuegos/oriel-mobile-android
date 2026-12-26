package com.oriel.autofill

/** One field of a form, and what belongs into it. */
class FormField(
    val node: ScreenNode,
    /** `null` for fields that get nothing. */
    val kind: FieldKind?,
    val isAmbiguous: Boolean,
    /** Its place in a code that has one box for every digit. */
    val codeIndex: Int? = null
)

/** The kinds of items that a form can be filled from. */
enum class Purpose { Login, NewPassword, Card, Identity }

/** Where one part of an item goes. */
class Slot(val field: FormField, val part: FieldKind)

/** The form that the user is in. */
class Form(
    val fields: List<FormField>,
    val focused: FormField?,
    val action: FormAction?,
    /** The site that the form belongs to, as the app reports it. Only a trusted browser is believed. */
    val webDomain: String?,
    val webScheme: String?
) {
    private fun has(vararg kinds: FieldKind) = fields.any { it.kind in kinds }

    /** `null` where the user needs nothing from the vault, such as in a search. */
    val purpose: Purpose? = when (val kind = (focused ?: fields.firstOrNull { it.kind != null })?.kind) {
        null -> null

        FieldKind.Username, FieldKind.CurrentPassword, FieldKind.Totp -> Purpose.Login

        FieldKind.NewPassword, FieldKind.ConfirmPassword -> Purpose.NewPassword

        FieldKind.Email, FieldKind.Phone -> when {
            has(FieldKind.CurrentPassword) -> Purpose.Login
            action == FormAction.SignUp || has(FieldKind.NewPassword) -> Purpose.Identity
            fields.count { it.kind != null } == 1 -> Purpose.Login
            action == FormAction.SignIn || action == FormAction.Next -> Purpose.Login
            else -> Purpose.Identity
        }

        in CARD -> Purpose.Card

        FieldKind.NationalId, FieldKind.ApiKey, FieldKind.ApiSecret -> null

        else -> if (has(FieldKind.CardNumber)) Purpose.Card else Purpose.Identity
    }

    /**
     * What there is to offer in all fields, first for the one that the user is in. Android asks only once
     * for the fields that an answer names, also if it only names them for saving.
     */
    val purposes: List<Purpose> = when (purpose) {
        null -> emptyList()

        Purpose.Card -> listOf(purpose)

        else -> buildList {
            add(purpose)
            val isSignIn = purpose == Purpose.Login || has(FieldKind.CurrentPassword)
            add(if (isSignIn) Purpose.Login else Purpose.Identity)
            if (has(FieldKind.NewPassword)) add(Purpose.NewPassword)
        }.distinct()
    }

    /** Which field gets which part. Uncertain fields stay empty, unless the user is in them. */
    fun slots(purpose: Purpose): List<Slot> {
        val known = fields.filter { it.kind != null && (!it.isAmbiguous || it === focused) }
        // Many apps sign in with an email address or a phone number, and call it that.
        return when (purpose) {
            Purpose.Login -> known.first(FieldKind.Username, Classifier.IDENTIFIERS) +
                known.first(FieldKind.CurrentPassword) + known.first(FieldKind.Totp)

            Purpose.NewPassword ->
                known.filter { it.kind == FieldKind.NewPassword || it.kind == FieldKind.ConfirmPassword }
                    .map { Slot(it, FieldKind.NewPassword) }

            Purpose.Card -> CARD.flatMap { known.first(it) }

            // "User name" in a form for a new account.
            Purpose.Identity -> IDENTITY.flatMap { known.first(it) } +
                if (has(FieldKind.Email)) emptyList() else known.first(FieldKind.Username)
        }
    }

    /** The field for a part, or the boxes that take it together. The one that the user is in goes first. */
    private fun List<FormField>.first(part: FieldKind, kinds: List<FieldKind> = listOf(part)): List<Slot> {
        val found = kinds.firstNotNullOfOrNull { kind ->
            val all = filter { it.kind == kind }
            all.find { it === focused } ?: all.firstOrNull()
        } ?: return emptyList()
        val boxes = if (found.codeIndex == null) {
            listOf(found)
        } else {
            filter { it.codeIndex != null }.distinctBy { it.codeIndex }
        }
        return boxes.map { Slot(it, part) }
    }

    companion object {
        val CARD = listOf(
            FieldKind.Cardholder,
            FieldKind.CardNumber,
            FieldKind.CardExpMonth,
            FieldKind.CardExpYear,
            FieldKind.CardExpCombined,
            FieldKind.CardCvv
        )
        val IDENTITY = listOf(
            FieldKind.Email,
            FieldKind.Phone,
            FieldKind.GivenName,
            FieldKind.FamilyName,
            FieldKind.FullName,
            FieldKind.Company,
            FieldKind.AddressLine1,
            FieldKind.AddressLine2,
            FieldKind.City,
            FieldKind.Region,
            FieldKind.PostalCode,
            FieldKind.Country
        )
    }
}

/** Finds the form that the user is in and understands its fields. */
class FormReader(private val classifier: Classifier) {
    /** A node, in the order in which the user sees them, with what is around it. */
    private class Place(
        val node: ScreenNode,
        val form: ScreenNode?,
        val webDomain: String?,
        val webScheme: String?
    ) {
        val isField = isField(node)

        fun isWith(other: Place) = form === other.form && webDomain == other.webDomain
    }

    fun read(roots: List<ScreenNode>): Form? {
        val places = mutableListOf<Place>()
        for (root in roots) walk(root, Place(root, null, null, null), places)
        val fields = places.filter { it.isField }
        val focused = fields.find { it.node.isFocused }
        val origin = focused ?: fields.find { it.node.isVisible } ?: return null
        return read(places, fields.filter(origin::isWith), origin, focused)
    }

    private fun walk(node: ScreenNode, around: Place, places: MutableList<Place>) {
        val here = Place(
            node,
            form = node.takeIf { it.tag == "form" } ?: around.form,
            webDomain = node.webDomain ?: around.webDomain,
            webScheme = if (node.webDomain != null) node.webScheme else around.webScheme
        )
        places += here
        for (child in node.children) walk(child, here, places)
    }

    private fun read(all: List<Place>, fields: List<Place>, origin: Place, focused: Place?): Form {
        // A field that the user cannot see must not change how the others are understood.
        val visible = fields.filter { it.node.isVisible }
        val passwords = visible.filter { basicInput(it.node).type == "password" }
        val group = all.filter(origin::isWith)
        val description = FormInput(
            text = openingOf(group),
            submit = submitOf(group),
            passwordFieldCount = passwords.size
        )
        val boxes = codeBoxes(visible)
        val read = fields.map { place ->
            val next = visible.getOrNull(visible.indexOf(place) + 1).takeIf { place in visible }
            val form = description.copy(
                passwordIndex = passwords.indexOf(place).takeIf { it >= 0 },
                precedesPassword = next != null && next in passwords
            )
            fieldOf(place, all, form, boxes[place])
        }.let(::withRepetitions)
        return Form(
            fields = read,
            focused = read.getOrNull(fields.indexOf(focused)),
            action = classifier.actionOf(description),
            webDomain = origin.webDomain,
            webScheme = origin.webScheme
        )
    }

    private fun fieldOf(place: Place, all: List<Place>, form: FormInput, codeIndex: Int?): FormField {
        val node = place.node
        val before = captionBefore(all, place)
        val basic = basicInput(node).copy(form = form)
        val input = if (basic.label == null && basic.placeholder == null) {
            basic.copy(label = before?.takeIf { it.length <= MAX_CAPTION })
        } else {
            basic
        }
        var result = classifier.classify(input)
        if (result.kind == null && result.veto == null && before != null) {
            result = classifier.classify(input.copy(nearbyText = before))
        }
        val isUsable = !input.isDisabled && !input.isReadOnly
        return when {
            codeIndex != null && isUsable && result.veto == null ->
                FormField(node, FieldKind.Totp, isAmbiguous = false, codeIndex)

            else -> FormField(node, result.kind.takeIf { isUsable }, result.isAmbiguous)
        }
    }

    /** The repetition of a new password is often marked as a new password too. */
    private fun withRepetitions(fields: List<FormField>): List<FormField> {
        val first = fields.indexOfFirst { it.kind == FieldKind.NewPassword }
        return fields.mapIndexed { index, field ->
            if (first < 0 || index <= first || field.kind != FieldKind.NewPassword) return@mapIndexed field
            FormField(field.node, FieldKind.ConfirmPassword, field.isAmbiguous)
        }
    }

    private fun basicInput(node: ScreenNode): FieldInput {
        val (type, mode) = typeOf(node.inputType)
        val html = node.attributes
        return FieldInput(
            type = (html["type"] ?: type)?.lowercase(),
            inputMode = html["inputmode"]?.lowercase() ?: mode,
            autocomplete = html["autocomplete"]?.takeIf { Autocomplete.kindOf(it) != null }
                ?: Autocomplete.fromHints(node.hints),
            label = html["label"].orNull(),
            ariaLabel = html["aria-label"].orNull() ?: node.description.orNull(),
            placeholder = html["placeholder"].orNull() ?: node.hint.orNull(),
            name = html["name"].orNull(),
            id = html["id"].orNull() ?: node.idEntry.orNull(),
            maxLength = html["maxlength"]?.toIntOrNull()?.takeIf { it >= 0 } ?: node.maxLength,
            isReadOnly = "readonly" in html,
            isDisabled = !node.isEnabled || "disabled" in html,
            isVisible = node.isVisible
        )
    }

    /** The text between the field before this one and this one. */
    private fun captionBefore(all: List<Place>, place: Place): String? =
        all.subList(0, all.indexOf(place)).asReversed().asSequence()
            .takeWhile { !it.isField }
            .filter { it.node.isVisible && !it.node.isButton }
            .firstNotNullOfOrNull { it.node.text.orNull() }
            ?.takeLast(MAX_TEXT)

    /** What stands above the first field, such as "Sign in". */
    private fun openingOf(group: List<Place>): String? =
        group.takeWhile { !it.isField }.filter { it.node.isVisible && !it.node.isButton }
            .mapNotNull { it.node.text.orNull() }.joinToString(" ").take(MAX_TEXT).orNull()

    /** The button that most likely sends the form. */
    private fun submitOf(group: List<Place>): String? {
        val last = group.indexOfLast { it.isField }
        val buttons = group.withIndex()
            .filter { (_, it) -> it.node.isVisible && !it.isField && (it.node.isButton || isSubmit(it.node)) }
            .mapNotNull { (index, it) -> textOf(it.node)?.let { text -> index to text } }
        return (buttons.filter { it.first > last } + buttons)
            .firstOrNull { classifier.actionIn(it.second) != null }?.second
    }

    private fun isSubmit(node: ScreenNode) =
        node.tag == "button" || (node.tag == "input" && node.attributes["type"]?.lowercase() == "submit")

    private fun textOf(node: ScreenNode): String? = node.text.orNull() ?: node.description.orNull()
        ?: node.attributes["value"].orNull() ?: node.children.firstNotNullOfOrNull(::textOf)

    /** Four to eight neighboring fields for one character each take one code together. */
    private fun codeBoxes(fields: List<Place>): Map<Place, Int> {
        val runs = mutableListOf(mutableListOf<Place>())
        for (field in fields) {
            if (basicInput(field.node).maxLength ==
                1
            ) {
                runs.last() += field
            } else {
                runs += mutableListOf<Place>()
            }
        }
        return runs.filter { it.size in CODE_BOXES }.flatMap { run ->
            run.mapIndexed { index, place ->
                place to
                    index
            }
        }
            .toMap()
    }

    private companion object {
        const val MAX_TEXT = 200

        /** A longer text is a description of something else. */
        const val MAX_CAPTION = 60
        val CODE_BOXES = 4..8
        val FIELD_TAGS = setOf("input", "select", "textarea")
        val OTHER_INPUTS =
            "hidden submit button image reset checkbox radio file range color".split(' ').toSet()

        fun isField(node: ScreenNode): Boolean = when {
            node.key == null || node.takes == null -> false
            node.tag == null -> !node.isButton
            node.tag !in FIELD_TAGS -> false
            else -> node.attributes["type"]?.lowercase() !in OTHER_INPUTS
        }

        fun String?.orNull() = this?.trim()?.takeIf(String::isNotEmpty)
    }
}
