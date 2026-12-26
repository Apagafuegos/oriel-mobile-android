package com.oriel.autofill

import java.text.Normalizer
import java.util.Locale

/**
 * Takes texts apart into words, exactly like `normalize.ts` of oriel-design. The test vectors there
 * decide what is right.
 */
internal object Words {
    private val WORD = Regex("[\\p{L}\\p{N}\\p{M}]+")
    private val MARKS = Regex("[\\u0300-\\u036f]")

    /** Letters that have no canonical decomposition. */
    private val LETTERS = mapOf(
        'ß' to "ss",
        'æ' to "ae",
        'œ' to "oe",
        'ø' to "o",
        'ł' to "l",
        'đ' to "d",
        'ı' to "i"
    )

    /** Ideographs, kana and Hangul, which are written without reliable spaces between words. */
    private val CJK = listOf(
        0x1100..0x11ff,
        0x3005..0x3007,
        0x3040..0x30ff,
        0x3130..0x318f,
        0x31f0..0x31ff,
        0x3400..0x4dbf,
        0x4e00..0x9fff,
        0xac00..0xd7af,
        0xf900..0xfaff
    )

    private enum class Kind { Upper, Lower, Digit, Cjk, Other }

    fun hasCjk(text: String) = text.any(::isCjk)

    private fun isCjk(char: Char) = CJK.any { char.code in it }

    fun of(text: String): List<String> =
        WORD.findAll(Normalizer.normalize(text, Normalizer.Form.NFKC))
            .flatMap { split(it.value) }
            .map(::fold)
            .filter(String::isNotEmpty)
            .toList()

    private fun kindOf(code: Int) = when {
        CJK.any { code in it } -> Kind.Cjk
        Character.isDigit(code) -> Kind.Digit
        Character.getType(code) == Character.UPPERCASE_LETTER.toInt() -> Kind.Upper
        Character.getType(code) == Character.LOWERCASE_LETTER.toInt() -> Kind.Lower
        else -> Kind.Other
    }

    private fun isMark(code: Int) = when (Character.getType(code)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt()
        -> true

        else -> false
    }

    /** `userName` and `APIKey` are two words, and so are `address2` and `カードnumber`. */
    private fun split(word: String): List<String> {
        val codes = word.codePoints().toArray()
        val kinds = ArrayList<Kind>(codes.size)
        for (code in codes) {
            // A mark stays with its letter.
            kinds += if (isMark(code) && kinds.isNotEmpty()) kinds.last() else kindOf(code)
        }
        val words = mutableListOf<String>()
        val current = StringBuilder()
        for ((index, code) in codes.withIndex()) {
            val before = kinds.getOrNull(index - 1)
            val here = kinds[index]
            // `Name` stays whole. In `APIKey` the last capital belongs to the next word.
            val isBoundary =
                before != null && before != here && !(before == Kind.Upper && here == Kind.Lower)
            val endsAcronym =
                before == Kind.Upper && here == Kind.Upper && kinds.getOrNull(index + 1) == Kind.Lower
            if ((isBoundary || endsAcronym) && !isMark(code)) {
                words += current.toString()
                current.clear()
            }
            current.appendCodePoint(code)
        }
        return words + current.toString()
    }

    private fun fold(word: String): String {
        val small = word.replace("İ", "i").lowercase(Locale.ROOT)
        val plain = buildString { for (char in small) append(LETTERS[char] ?: char) }
        val bare = Normalizer.normalize(plain, Normalizer.Form.NFD).replace(MARKS, "")
        return Normalizer.normalize(bare, Normalizer.Form.NFC)
    }
}
