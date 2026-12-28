package com.oriel.agents

/**
 * Letters that show nothing but change what is around them, such as the direction of the text. With
 * them, a name could look like another one. The same as in `oriel-bridge` on the desktop.
 */
private val INVISIBLE = listOf(
    0xad..0xad,
    0x34f..0x34f,
    0x61c..0x61c,
    0x115f..0x1160,
    0x17b4..0x17b5,
    0x180b..0x180f,
    0x200b..0x200f,
    0x2028..0x202e,
    0x2060..0x206f,
    0x3164..0x3164,
    0xfeff..0xfeff,
    0xffa0..0xffa0,
    0xfff0..0xfffb,
    0xe0000..0xe0fff,
    // Halves of letters, which mean nothing alone.
    0xd800..0xdfff
)

/**
 * What somebody else has written, as one line that is safe to show: without control characters and
 * without letters that nobody can see. At most `most` letters.
 */
fun plain(text: String, most: Int): String {
    val line = StringBuilder()
    var count = 0
    val shown = text.codePoints().iterator().asSequence().filter { letter ->
        INVISIBLE.none { letter in it }
    }
    for (letter in shown) {
        val isSpace = isSpace(letter)
        // One is enough, and none at the start.
        if (isSpace && (line.isEmpty() || line.endsWith(' '))) continue
        if (count == most) return line.toString().trimEnd()
        line.appendCodePoint(if (isSpace) ' '.code else letter)
        count += 1
    }
    return line.toString().trimEnd()
}

private fun isSpace(letter: Int) =
    Character.isISOControl(letter) || Character.isWhitespace(letter) || Character.isSpaceChar(letter)
