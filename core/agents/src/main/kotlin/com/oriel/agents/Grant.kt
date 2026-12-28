package com.oriel.agents

import java.io.ByteArrayOutputStream

/** The numbers here are those of `oriel-domain` in oriel-core. */
enum class Access(internal val code: Int) {
    Read(1),
    Change(2);

    fun allows(wanted: Access) = this == Change || wanted == Read
}

/** What the holder may do with a login for an agent. */
@Suppress("MagicNumber")
enum class Use(internal val code: Int) {
    Http(1),
    Browser(3),
    Create(4),
    Ssh(5),
    Token(6)
}

/** Where in a request the secret goes. */
sealed interface Place {
    data object Bearer : Place

    data object Basic : Place

    data class Header(val name: String) : Place
}

/** What an approval allows, for one login and one machine. Times are seconds since 1970. */
data class Grant(
    val id: String,
    val machineId: String,
    val itemId: String,
    val hosts: List<String>,
    val uses: List<Use>,
    val issuedAt: Long,
    /** Not any more from then on. */
    val expiresAt: Long,
    /** `null` is without a limit. */
    val mostUses: Int?,
    val access: Access,
    val place: Place
) {
    init {
        require(id.isNotEmpty() && machineId.isNotEmpty() && itemId.isNotEmpty() && hosts.isNotEmpty())
        require(issuedAt in 0..<expiresAt)
        require((place as? Place.Header)?.name?.isBlank() != true)
    }

    /**
     * What the account signs: exactly the bytes of `AgentGrant::canonical_bytes`, version 2. Every
     * holder makes them again from the grant, so nothing else of it can be changed on the way.
     */
    fun toBytes(): ByteArray = Cbor().run {
        list(FIELDS)
        number(VERSION)
        text(id)
        text(machineId)
        list(listOf(itemId), ::text)
        // Tags. An approval is for a login that the user has seen, not for whatever gets the tag.
        list(0)
        list(hosts, ::text)
        list(uses) { number(it.code.toLong()) }
        number(issuedAt)
        number(expiresAt)
        if (mostUses == null) nothing() else number(mostUses.toLong())
        // The user was there and has proven it.
        yes()
        number(access.code.toLong())
        when (place) {
            Place.Bearer -> list(listOf(1L), ::number)

            Place.Basic -> list(listOf(2L), ::number)

            is Place.Header -> {
                list(2)
                number(HEADER)
                text(place.name)
            }
        }
        bytes.toByteArray()
    }

    private companion object {
        const val FIELDS = 13
        const val VERSION = 2L
        const val HEADER = 3L
    }
}

/** With the signature of the account, which only the core can make and check. */
class SignedGrant(val grant: Grant, val signature: ByteArray)

/** The few parts of CBOR (RFC 8949) that a grant needs, each in its shortest form. */
@Suppress("MagicNumber")
private class Cbor {
    val bytes = ByteArrayOutputStream()

    fun number(value: Long) = head(0, value)

    fun text(value: String) {
        val encoded = value.toByteArray()
        head(TEXT, encoded.size.toLong())
        bytes.write(encoded)
    }

    fun list(size: Int) = head(LIST, size.toLong())

    fun <T> list(values: List<T>, write: (T) -> Unit) {
        list(values.size)
        values.forEach(write)
    }

    fun nothing() = bytes.write(0xf6)

    fun yes() = bytes.write(0xf5)

    private fun head(kind: Int, value: Long) {
        val (mark, size) = when {
            value < 24 -> value.toInt() to 0
            value < 1L shl 8 -> 24 to 1
            value < 1L shl 16 -> 25 to 2
            value < 1L shl 32 -> 26 to 4
            else -> 27 to 8
        }
        bytes.write(kind or mark)
        for (at in size - 1 downTo 0) bytes.write((value ushr (8 * at)).toInt() and 0xff)
    }

    private companion object {
        const val TEXT = 0x60
        const val LIST = 0x80
    }
}
