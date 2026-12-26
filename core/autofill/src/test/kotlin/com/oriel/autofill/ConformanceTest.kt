package com.oriel.autofill

import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal val lexicon: Lexicon by lazy {
    ZipFile(System.getProperty("oriel.design")).use { design ->
        val file = design.getInputStream(design.getEntry("res/raw/oriel_lexicon.json"))
        Lexicon.read(file.readBytes().decodeToString())
    }
}

/** Every client has to understand a field in the same way. */
class ConformanceTest {
    private val classifier = Classifier(lexicon)

    private fun JSONObject.text(name: String) = if (has(name)) getString(name) else null

    private fun kindOf(name: String?) = name?.let { FieldKind.entries.single { kind -> kind.key == it } }

    private fun read(input: JSONObject): FieldInput {
        val form = input.optJSONObject("form") ?: JSONObject()
        return FieldInput(
            type = input.text("type"),
            inputMode = input.text("inputmode"),
            autocomplete = input.text("autocomplete"),
            label = input.text("label"),
            ariaLabel = input.text("ariaLabel"),
            placeholder = input.text("placeholder"),
            name = input.text("name"),
            id = input.text("id"),
            nearbyText = input.text("nearbyText"),
            maxLength = if (input.has("maxlength")) input.getInt("maxlength") else null,
            isReadOnly = input.optBoolean("readonly"),
            isDisabled = input.optBoolean("disabled"),
            hasListOptions = input.optBoolean("hasListOptions"),
            isVisible = input.optBoolean("visible", true),
            quirkKind = kindOf(input.text("quirkKind")),
            form = FormInput(
                text = form.text("text"),
                submit = form.text("submit"),
                // Without the number, the field counts as the only one, but not for the vetoes.
                passwordFieldCount = form.optInt("passwordFieldCount"),
                passwordIndex = if (form.has("passwordIndex")) form.getInt("passwordIndex") else null,
                precedesPassword = form.optBoolean("precedesPassword")
            )
        )
    }

    @Test
    fun agreesWithEveryVector() {
        val files = File(checkNotNull(javaClass.getResource("/vectors")).toURI())
            .listFiles { file -> file.extension == "json" }.orEmpty()
        assertEquals(13, files.size)
        val wrong = mutableListOf<String>()
        for (file in files) {
            val vectors = JSONObject(file.readText()).getJSONArray("vectors")
            for (index in 0 until vectors.length()) {
                val vector = vectors.getJSONObject(index)
                val input = vector.getJSONObject("input")
                val expected = vector.getJSONObject("expected")
                val texts = expected.optJSONObject("tokens") ?: JSONObject()
                for (source in texts.keys()) {
                    val words = texts.getJSONArray(source)
                    assertEquals(
                        vector.getString("id"),
                        (0 until words.length()).map(words::getString),
                        Words.of(input.getString(source))
                    )
                }
                val result = classifier.classify(read(input))
                val isSame = result.kind?.key == expected.opt("kind").takeIf { it != JSONObject.NULL } &&
                    result.score == expected.getInt("score") &&
                    result.veto?.key == expected.opt("veto").takeIf { it != JSONObject.NULL } &&
                    result.isAmbiguous == expected.optBoolean("ambiguous", result.isAmbiguous)
                if (!isSame) wrong += "${vector.getString("id")}: $result instead of $expected"
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }
}
