package com.oriel.autofill

import org.json.JSONArray
import org.json.JSONObject

/** What a field asks for. The order settles ties between kinds. */
enum class FieldKind(internal val key: String) {
    Username("username"),
    Email("email"),
    Phone("phone"),
    CurrentPassword("currentPassword"),
    NewPassword("newPassword"),
    ConfirmPassword("confirmPassword"),
    Totp("totp"),
    Cardholder("cardholder"),
    CardNumber("cardNumber"),
    CardExpMonth("cardExpMonth"),
    CardExpYear("cardExpYear"),
    CardExpCombined("cardExpCombined"),
    CardCvv("cardCvv"),
    GivenName("givenName"),
    FamilyName("familyName"),
    FullName("fullName"),
    Company("company"),
    AddressLine1("addressLine1"),
    AddressLine2("addressLine2"),
    City("city"),
    Region("region"),
    PostalCode("postalCode"),
    Country("country"),
    NationalId("nationalId"),
    ApiKey("apiKey"),
    ApiSecret("apiSecret")
}

/** Why a field gets nothing, in the order in which they are looked for. */
enum class Veto(internal val key: String) {
    Decoy("decoy"),
    Search("search"),
    Captcha("captcha"),
    Coupon("coupon"),
    Newsletter("newsletter"),
    Quantity("quantity"),
    Amount("amount"),
    Comment("comment")
}

/** What a form does. When a text names several, the first one counts. */
enum class FormAction(internal val key: String) {
    ChangePassword("changePassword"),
    SignUp("signUp"),
    SignIn("signIn"),
    Next("next")
}

/** What a keyword says when it is in a text. */
internal sealed interface Meaning {
    data class Field(
        val kind: FieldKind,
        val isStrong: Boolean,
        /** Names the existing password, as in "current password", and not just any password. */
        val isExisting: Boolean
    ) : Meaning

    data class Forbids(val veto: Veto) : Meaning

    data class Does(val action: FormAction) : Meaning
}

internal class VetoRule(
    /** Also reads the text around the field, unless the form signs somebody in. */
    val isAboutForm: Boolean,
    /** Counts more than an explicit `autocomplete`. */
    val isAbsolute: Boolean
)

/** The words of `oriel_lexicon.json` in oriel-design, for all languages at once. */
class Lexicon private constructor(json: JSONObject) {
    private val scoring = json.getJSONObject("scoring")
    private val weights = scoring.getJSONObject("weights")
    private val table = HashMap<String, MutableList<Meaning>>()
    internal val rules: Map<Veto, VetoRule>

    internal val threshold = scoring.getInt("acceptThreshold")
    internal val margin = scoring.getInt("ambiguityMargin")
    internal val codeLengths = scoring.getJSONObject("totpMaxLengthRange").let {
        it.getInt("min")..it.getInt("max")
    }

    init {
        val locales = json.getJSONArray("locales")
        for (index in 0 until locales.length()) readLocale(locales.getJSONObject(index))
        val vetoes = json.getJSONObject("vetoes").getJSONObject("categories")
        rules = Veto.entries.associateWith {
            val category = vetoes.getJSONObject(it.key)
            val words = category.getJSONObject("keywords")
            for (locale in words.keys()) {
                for (word in words.getJSONArray(locale).strings()) add(word, Meaning.Forbids(it))
            }
            VetoRule(category.getString("scope") == "form", category.getBoolean("absolute"))
        }
    }

    private val longest = table.keys.maxOf(String::length)

    internal fun weight(name: String) = weights.getInt(name)

    private fun readLocale(locale: JSONObject) {
        val fields = locale.getJSONObject("fields")
        for (kind in FieldKind.entries) {
            val words = fields.getJSONObject(kind.key)
            val strong = words.getJSONArray("strong").strings()
            val keys = if (kind == FieldKind.CurrentPassword) strong.map(::keyOf).toSet() else emptySet()
            for (word in strong) add(word, Meaning.Field(kind, true, isExisting = containsOther(word, keys)))
            for (word in words.getJSONArray("weak").strings()) add(word, Meaning.Field(kind, false, false))
        }
        val actions = locale.getJSONObject("actions")
        for (action in FormAction.entries) {
            for (word in actions.getJSONArray(action.key).strings()) add(word, Meaning.Does(action))
        }
    }

    /** "Current password" contains "password", which names passwords in general. */
    private fun containsOther(word: String, keys: Set<String>): Boolean {
        if (keys.isEmpty()) return false
        val words = Words.of(word)
        return spans(words, words.sumOf(String::length)) { key -> key.takeIf(keys::contains) }.size > 1
    }

    private fun keyOf(word: String) = Words.of(word).joinToString("")

    private fun add(word: String, meaning: Meaning) {
        val meanings = table.getOrPut(keyOf(word)) { mutableListOf() }
        if (meaning !in meanings) meanings += meaning
    }

    private class Span<T>(val start: Int, val end: Int, val found: T)

    /** Keys may only start and end where a word does, unless they are in a script without spaces. */
    private fun <T : Any> spans(words: List<String>, longest: Int, find: (String) -> T?): List<Span<T>> {
        val text = words.joinToString("")
        val hasCjk = Words.hasCjk(text)
        val edges = BooleanArray(text.length + 1)
        edges[0] = true
        var length = 0
        for (word in words) {
            length += word.length
            edges[length] = true
        }
        val found = mutableListOf<Span<T>>()
        for (start in text.indices) {
            if (!edges[start] && !hasCjk) continue
            for (end in start + 1..minOf(text.length, start + longest)) {
                val isWord = edges[start] && edges[end]
                if (!isWord && !hasCjk) continue
                val key = text.substring(start, end)
                val it = find(key) ?: continue
                if (isWord || Words.hasCjk(key)) found += Span(start, end, it)
            }
        }
        return found
    }

    /**
     * What the keywords in a text say. One inside a longer one is dropped: "card number" is not a
     * "number".
     */
    internal fun search(text: String, isWanted: (Meaning) -> Boolean): List<Meaning> {
        val spans = spans(Words.of(text), longest) { key ->
            table[key]?.filter(isWanted)?.takeIf(List<Meaning>::isNotEmpty)
        }
        return spans.filter { span ->
            spans.none {
                it.start <= span.start && it.end >= span.end && it.end - it.start > span.end - span.start
            }
        }.flatMap { it.found }
    }

    companion object {
        fun read(json: String) = Lexicon(JSONObject(json))
    }
}

private fun JSONArray.strings() = (0 until length()).map(::getString)
