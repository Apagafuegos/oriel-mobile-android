package com.oriel.autofill

/** What a field and the form around it say. Never what the user has typed. */
data class FieldInput(
    val type: String? = null,
    val inputMode: String? = null,
    val autocomplete: String? = null,
    val label: String? = null,
    val ariaLabel: String? = null,
    val placeholder: String? = null,
    val name: String? = null,
    val id: String? = null,
    val nearbyText: String? = null,
    val maxLength: Int? = null,
    val isReadOnly: Boolean = false,
    val isDisabled: Boolean = false,
    val hasListOptions: Boolean = false,
    val isVisible: Boolean = true,
    val quirkKind: FieldKind? = null,
    val form: FormInput = FormInput()
)

data class FormInput(
    /** Headings and other text that describe the form. */
    val text: String? = null,
    /** The button that sends it. */
    val submit: String? = null,
    val passwordFieldCount: Int = 0,
    /** Among the password fields of the form, from 0. */
    val passwordIndex: Int? = null,
    /** The next field is a password. */
    val precedesPassword: Boolean = false
)

data class Classification(
    /** `null` when nothing is certain enough. */
    val kind: FieldKind?,
    /** Of the best kind, also when it was not accepted. 0 after a veto. */
    val score: Int,
    val veto: Veto?,
    /** Another kind is close. */
    val isAmbiguous: Boolean
)

/** Scores a field exactly like `score.ts` of oriel-design, whose test vectors decide what is right. */
class Classifier(private val lexicon: Lexicon) {
    /** The texts of a form repeat for each of its fields. */
    private val cache = object : LinkedHashMap<Pair<Boolean, String>, List<Meaning>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<Boolean, String>, List<Meaning>>) =
            size > CACHED
    }

    @Synchronized
    private fun meanings(text: String?, isAction: Boolean): List<Meaning> {
        if (text.isNullOrEmpty()) return emptyList()
        return cache.getOrPut(isAction to text) {
            lexicon.search(text) { (it is Meaning.Does) == isAction }
        }
    }

    private fun meanings(text: String?) = meanings(text, isAction = false)

    /** What a button or a heading says that the form does. */
    fun actionIn(text: String?): FormAction? {
        val found = meanings(text, isAction = true).mapTo(HashSet()) { (it as Meaning.Does).action }
        return FormAction.entries.firstOrNull(found::contains)
    }

    /** "Continue" says nothing about the form, so its description may. */
    fun actionOf(form: FormInput): FormAction? {
        val submit = actionIn(form.submit)
        return if (submit == null || submit == FormAction.Next) actionIn(form.text) ?: submit else submit
    }

    fun classify(input: FieldInput): Classification {
        val own = with(input) { listOf(label, ariaLabel, placeholder, name, id) }.flatMap(::meanings)
        val explicit = Autocomplete.kindOf(input.autocomplete)
        val action = actionOf(input.form)
        vetoOf(input, own, explicit, action)?.let { return Classification(null, 0, it, false) }

        val scores = Scores()
        if (explicit != null) scores.add(explicit, "autocompleteToken")
        if (input.quirkKind != null) scores.add(input.quirkKind, "quirkForceField")
        val named = own.filterIsInstance<Meaning.Field>().filter { it.isStrong }
        val password = passwordKind(input, explicit, named, action)
        scoreTexts(input, password, scores)
        if (input.type == "password") {
            scores.add(concealed(explicit, named, scores) ?: password, "passwordType")
        }
        scoreBehavior(input, scores)
        val submit = actionIn(input.form.submit)
        for (kind in SENT_WITH[submit].orEmpty()) if (kind in scores) scores.add(kind, "submitActionMatch")
        if (input.isReadOnly || input.isDisabled || input.hasListOptions) {
            for (kind in scores.kinds) scores.add(kind, "readonlyDisabledOrList")
        }
        return scores.result(preferred = input.quirkKind ?: explicit)
    }

    private fun scoreTexts(input: FieldInput, password: FieldKind, scores: Scores) {
        val groups = with(input) {
            listOf(
                listOf(label) to "labelStrong",
                listOf(ariaLabel, placeholder) to "ariaLabelOrPlaceholderStrong",
                listOf(name, id) to "nameOrIdStrong",
                listOf(nearbyText) to "nearbyTextStrong"
            )
        }
        for ((texts, weight) in groups) {
            val found = texts.flatMap(::meanings).filterIsInstance<Meaning.Field>().map {
                // "Password" alone means the password that this field asks for.
                (if (it.kind == FieldKind.CurrentPassword) password else it.kind) to it.isStrong
            }
            val strong = found.filter { it.second }.mapTo(LinkedHashSet()) { it.first }
            val weak = found.mapTo(LinkedHashSet()) { it.first } - strong
            for (kind in strong) scores.add(kind, weight)
            for (kind in weak) scores.add(kind, "weakKeyword")
        }
    }

    private fun scoreBehavior(input: FieldInput, scores: Scores) {
        if (input.type == "email" || input.inputMode == "email") {
            scores.add(FieldKind.Email, "inputModeOrType")
        }
        if (input.type == "tel" || input.inputMode == "tel") scores.add(FieldKind.Phone, "inputModeOrType")
        if (input.form.precedesPassword && input.type != "password") {
            val known = IDENTIFIERS.filter { it in scores }.ifEmpty { listOf(FieldKind.Username) }
            for (kind in known) scores.add(kind, "usernamePrecedesPassword")
        }
        val isNumeric = input.inputMode == "numeric" || input.type == "number"
        if (isNumeric && (input.maxLength ?: 0) in lexicon.codeLengths) {
            scores.add(FieldKind.Totp, "totpMaxLength")
        }
    }

    /** Other secrets are typed into password fields too. */
    private fun concealed(explicit: FieldKind?, named: List<Meaning.Field>, scores: Scores): FieldKind? {
        if (explicit in PASSWORDS || named.any { it.kind in PASSWORDS }) return null
        return CONCEALED.filter { kind -> kind == explicit || named.any { it.kind == kind } }
            .maxByOrNull(scores::of)
    }

    private fun vetoOf(
        input: FieldInput,
        own: List<Meaning>,
        explicit: FieldKind?,
        action: FormAction?
    ): Veto? {
        val found = own.filterIsInstance<Meaning.Forbids>().mapTo(HashSet()) { it.veto }
        if (!input.isVisible) found += Veto.Decoy
        if (input.type == "search") found += Veto.Search
        if (input.form.passwordFieldCount == 0 && action != FormAction.SignIn) {
            listOf(input.nearbyText, input.form.text, input.form.submit).flatMap(::meanings)
                .filterIsInstance<Meaning.Forbids>().map { it.veto }
                .filterTo(found) { lexicon.rules.getValue(it).isAboutForm }
        }
        val isOverridden = explicit in CREDENTIALS
        return Veto.entries.firstOrNull {
            it in found && (!isOverridden || lexicon.rules.getValue(it).isAbsolute)
        }
    }

    /** Which password a field asks for: its own words first, then its place in the form. */
    private fun passwordKind(
        input: FieldInput,
        explicit: FieldKind?,
        named: List<Meaning.Field>,
        action: FormAction?
    ): FieldKind {
        fun names(kind: FieldKind) = named.any { it.kind == kind }
        if (explicit == FieldKind.CurrentPassword) return explicit
        if (names(FieldKind.ConfirmPassword)) return FieldKind.ConfirmPassword
        if (names(FieldKind.NewPassword)) return FieldKind.NewPassword
        if (named.any { it.isExisting }) return FieldKind.CurrentPassword

        val index = input.form.passwordIndex ?: 0
        val count = maxOf(input.form.passwordFieldCount, index + 1)
        fun at(vararg kinds: FieldKind) = kinds[minOf(index, kinds.lastIndex)]
        val isChange = action == FormAction.ChangePassword
        val isNew = explicit == FieldKind.NewPassword || action == FormAction.SignUp || isChange
        return when {
            count >= PASSWORDS.size ->
                at(FieldKind.CurrentPassword, FieldKind.NewPassword, FieldKind.ConfirmPassword)

            count == 2 && isChange -> at(FieldKind.CurrentPassword, FieldKind.NewPassword)

            isNew || (count == 2 && action != FormAction.SignIn) ->
                at(FieldKind.NewPassword, FieldKind.ConfirmPassword)

            else -> FieldKind.CurrentPassword
        }
    }

    private inner class Scores {
        private val all = LinkedHashMap<FieldKind, Int>()
        val kinds get() = all.keys.toList()

        operator fun contains(kind: FieldKind) = kind in all

        fun of(kind: FieldKind) = all[kind] ?: 0

        fun add(kind: FieldKind, weight: String) {
            all[kind] = of(kind) + lexicon.weight(weight)
        }

        fun result(preferred: FieldKind?): Classification {
            val order = all.keys.sortedWith(
                compareByDescending(::of).thenByDescending { it == preferred }.thenBy { it.ordinal }
            )
            val best = order.firstOrNull() ?: return Classification(null, 0, null, false)
            val isAccepted = of(best) >= lexicon.threshold
            val second = order.getOrNull(1)?.let(::of) ?: 0
            return Classification(
                kind = best.takeIf { isAccepted },
                score = of(best),
                veto = null,
                isAmbiguous = isAccepted && of(best) - second < lexicon.margin
            )
        }
    }

    companion object {
        private const val CACHED = 256
        val IDENTIFIERS = listOf(FieldKind.Username, FieldKind.Email, FieldKind.Phone)
        val PASSWORDS =
            setOf(FieldKind.CurrentPassword, FieldKind.NewPassword, FieldKind.ConfirmPassword)
        private val CREDENTIALS = setOf(
            FieldKind.Username,
            FieldKind.CurrentPassword,
            FieldKind.NewPassword,
            FieldKind.Totp
        )
        private val CONCEALED = listOf(
            FieldKind.Totp,
            FieldKind.CardNumber,
            FieldKind.CardCvv,
            FieldKind.NationalId,
            FieldKind.ApiKey,
            FieldKind.ApiSecret
        )
        private val SENT_WITH = mapOf(
            FormAction.SignIn to IDENTIFIERS + FieldKind.CurrentPassword + FieldKind.Totp,
            FormAction.SignUp to IDENTIFIERS + FieldKind.NewPassword + FieldKind.ConfirmPassword,
            FormAction.ChangePassword to PASSWORDS.toList(),
            FormAction.Next to IDENTIFIERS + FieldKind.Totp
        )
    }
}

/** The names that HTML has for fields. */
internal object Autocomplete {
    private val CONTACTS = setOf("home", "work", "mobile", "fax", "pager")
    private val KINDS = mapOf(
        "username" to FieldKind.Username,
        "email" to FieldKind.Email,
        "tel" to FieldKind.Phone,
        "tel-national" to FieldKind.Phone,
        "current-password" to FieldKind.CurrentPassword,
        "new-password" to FieldKind.NewPassword,
        "one-time-code" to FieldKind.Totp,
        "cc-name" to FieldKind.Cardholder,
        "cc-number" to FieldKind.CardNumber,
        "cc-exp-month" to FieldKind.CardExpMonth,
        "cc-exp-year" to FieldKind.CardExpYear,
        "cc-exp" to FieldKind.CardExpCombined,
        "cc-csc" to FieldKind.CardCvv,
        "given-name" to FieldKind.GivenName,
        "family-name" to FieldKind.FamilyName,
        "name" to FieldKind.FullName,
        "organization" to FieldKind.Company,
        "street-address" to FieldKind.AddressLine1,
        "address-line1" to FieldKind.AddressLine1,
        "address-line2" to FieldKind.AddressLine2,
        "address-level2" to FieldKind.City,
        "address-level1" to FieldKind.Region,
        "postal-code" to FieldKind.PostalCode,
        "country" to FieldKind.Country,
        "country-name" to FieldKind.Country
    )

    /** Reads `[section-*] [shipping|billing] [contact type] field [webauthn]`. */
    fun kindOf(value: String?): FieldKind? {
        val tokens = value.orEmpty().lowercase().split(Regex("\\s+")).filterTo(ArrayDeque()) {
            it.isNotEmpty()
        }
        if (tokens.lastOrNull() == "webauthn") tokens.removeLast()
        if (tokens.firstOrNull()?.startsWith("section-") == true) tokens.removeFirst()
        if (tokens.firstOrNull() in setOf("shipping", "billing")) tokens.removeFirst()
        val isContact = tokens.firstOrNull() in CONTACTS
        if (isContact) tokens.removeFirst()
        val kind = KINDS[tokens.singleOrNull()]
        return kind.takeIf { !isContact || it == FieldKind.Email || it == FieldKind.Phone }
    }

    /** What Android calls the same things, see `View` and `HintConstants`. */
    private val HINTS = mapOf(
        "username" to "username",
        "newUsername" to "username",
        "emailAddress" to "email",
        "password" to "current-password",
        "newPassword" to "new-password",
        "phone" to "tel",
        "phoneNumber" to "tel",
        "phoneNational" to "tel-national",
        "smsOTPCode" to "one-time-code",
        "emailOTPCode" to "one-time-code",
        "2faAppOTPCode" to "one-time-code",
        "name" to "name",
        "personName" to "name",
        "personGivenName" to "given-name",
        "personFamilyName" to "family-name",
        "postalAddress" to "street-address",
        "streetAddress" to "address-line1",
        "extendedAddress" to "address-line2",
        "addressLocality" to "address-level2",
        "addressRegion" to "address-level1",
        "addressCountry" to "country",
        "postalCode" to "postal-code",
        "creditCardNumber" to "cc-number",
        "creditCardHolderName" to "cc-name",
        "creditCardExpirationDate" to "cc-exp",
        "creditCardExpirationMonth" to "cc-exp-month",
        "creditCardExpirationYear" to "cc-exp-year",
        "creditCardSecurityCode" to "cc-csc"
    )

    /** The first one that is known. Browsers and some apps use the names of HTML here too. */
    fun fromHints(hints: List<String>): String? = hints.firstNotNullOfOrNull { hint ->
        HINTS[hint] ?: hint.takeIf { kindOf(it) != null }
    }
}
