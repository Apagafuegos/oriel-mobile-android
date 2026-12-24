package com.oriel.vault

import com.oriel.core.generateDicewarePassphrase
import com.oriel.core.generateRandomPassword

/** Makes passwords, with the random numbers of the core. */
object Generator {
    /** Always has small letters. */
    fun password(length: Int, hasCapitals: Boolean, hasDigits: Boolean, hasSymbols: Boolean): String {
        val wanted = listOfNotNull<(Char) -> Boolean>(
            Char::isLowerCase,
            Char::isUpperCase.takeIf { hasCapitals },
            Char::isDigit.takeIf { hasDigits },
            { char: Char -> !char.isLetterOrDigit() }.takeIf { hasSymbols }
        )
        while (true) {
            val password = buildString {
                // The core makes them of all characters, so the others have to go.
                while (this.length < length) {
                    append(generateRandomPassword(CHUNK).filter { char -> wanted.any { it(char) } })
                }
                setLength(length)
            }
            if (wanted.all(password::any)) return password
        }
    }

    fun passphrase(words: Int): String = generateDicewarePassphrase(words.toUInt())

    private const val CHUNK = 128u
}
