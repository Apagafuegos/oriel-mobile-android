package com.oriel.vault

import com.oriel.core.ItemKind
import java.security.MessageDigest
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** One value that every item of a kind has. The user may leave it empty. */
enum class Input(internal val key: String, val isSecret: Boolean = false, val hasLines: Boolean = false) {
    Username("username"),
    Password("password", isSecret = true),
    AuthenticatorKey("totp", isSecret = true),

    CardNumber("number", isSecret = true),
    ExpiryMonth("exp_month"),
    ExpiryYear("exp_year"),
    SecurityCode("security_code", isSecret = true),
    NameOnCard("cardholder_name"),
    Brand("brand"),

    Title("title"),
    FirstName("first_name"),
    MiddleName("middle_name"),
    LastName("last_name"),
    Company("company"),
    Email("email"),
    Phone("phone"),
    Address1("address1"),
    Address2("address2"),
    Address3("address3"),
    City("city"),
    State("state"),
    PostalCode("postal_code"),
    Country("country"),
    Ssn("ssn", isSecret = true),
    PassportNumber("passport_number", isSecret = true),
    LicenseNumber("license_number", isSecret = true),

    Service("service"),
    Key("key", isSecret = true),
    Secret("secret", isSecret = true),
    Endpoint("endpoint"),
    AllowedSites("bound_domains", hasLines = true),

    PrivateKey("private_key", isSecret = true, hasLines = true),
    Passphrase("passphrase", isSecret = true),
    PublicKey("public_key", hasLines = true)
}

/** An address that a login is for. How it is compared with a site stays as it is. */
class Site internal constructor(val address: String, internal val json: JSONObject) {
    constructor(address: String) : this(address, JSONObject())

    fun with(address: String) = Site(address, json)
}

enum class CustomKind(internal val key: String) { Text("text"), Hidden("hidden"), YesOrNo("boolean") }

/** A field that the user has added. */
class CustomField internal constructor(
    val name: String,
    /** `null` for one that this app does not know, which stays as it is. */
    val kind: CustomKind?,
    val value: String,
    internal val json: JSONObject
) {
    constructor(name: String, kind: CustomKind, value: String) : this(name, kind, value, JSONObject())

    fun with(name: String, kind: CustomKind, value: String) = CustomField(name, kind, value, json)
}

/**
 * An item while the user edits it, with all its secrets. What this app does not know about the item
 * stays in it.
 */
class Draft private constructor(
    /** `null` for a new item. */
    val id: String?,
    internal val revision: ULong,
    private val item: JSONObject
) {
    /** Changes with every edit, on every device. */
    internal val version = item.optLong("item_version") to item.optLong("updated_at")

    private val dataKey = item.getJSONObject("data").keys().next()
    private val data get() = item.getJSONObject("data").getJSONObject(dataKey)

    val kind = KINDS.entries.find { it.value == dataKey }?.key ?: ItemKind.OTHER

    /** In the order in which people enter them. */
    val inputs = INPUTS[kind].orEmpty()

    var name: String
        get() = item.text("name")
        set(value) {
            item.put("name", value)
        }

    var notes: String
        get() = item.text("notes")
        set(value) = item.putText("notes", value)

    var folderId: String?
        get() = item.text("folder_id").ifEmpty { null }
        set(value) = item.putText("folder_id", value.orEmpty())

    var isFavorite: Boolean
        get() = item.optBoolean("favorite")
        set(value) {
            item.put("favorite", value)
        }

    var tags: List<String>
        get() = item.strings("tags")
        set(value) = item.putList("tags", value)

    /** Asks for the master password before it shows a secret. */
    var isProtected: Boolean
        get() = item.optBoolean("reprompt")
        set(value) {
            item.put("reprompt", value)
        }

    operator fun get(input: Input): String = if (input == Input.AllowedSites) {
        data.strings(input.key).joinToString("\n")
    } else {
        data.text(input.key)
    }

    operator fun set(input: Input, value: String) {
        if (this[input] == value) return
        when (input) {
            Input.AllowedSites ->
                data.putList(input.key, value.lines().map(String::trim).filter(String::isNotEmpty))

            // These two are never missing, only empty.
            Input.PrivateKey -> data.put(input.key, value)

            Input.PublicKey -> {
                data.put(input.key, value)
                SshPublicKey.read(value)?.let {
                    data.put("algorithm", it.algorithm).put("fingerprint", it.fingerprint)
                }
            }

            else -> data.putText(input.key, value)
        }
    }

    /** Only logins have them. */
    var sites: List<Site>
        get() = data.objects("uris").map { Site(it.text("uri"), it) }
        set(value) = data.putList("uris", value.map { it.json.copy().put("uri", it.address) })

    var fields: List<CustomField>
        get() = item.objects("fields").map { field ->
            val kind = CustomKind.entries.find { it.key == field.text("kind") }
            CustomField(field.text("name"), kind, field.text("value"), field)
        }
        set(value) = item.putList(
            "fields",
            value.map { field ->
                field.json.copy().apply {
                    if (field.kind == null) return@apply
                    putText("name", field.name)
                    put("kind", field.kind.key)
                    putText("value", field.value)
                }
            }
        )

    fun copy() = Draft(id, revision, item.copy())

    fun hasSameContentAs(other: Draft) = isSame(item, other.item)

    internal fun toBytes() = item.toString().toByteArray()

    companion object {
        /** `kind` is not [ItemKind.OTHER]. */
        fun new(kind: ItemKind): Draft {
            val data = JSONObject()
            if (kind == ItemKind.SSH_KEY) {
                data.put("algorithm", "ed25519").put("private_key", "")
                    .put("public_key", "").put("fingerprint", "")
            }
            val item = JSONObject()
                .put("schema_version", 1)
                .put("item_version", 1)
                // The vault sets these when it stores the item.
                .put("created_at", 0)
                .put("updated_at", 0)
                .put("name", "")
                .put("data", JSONObject().put(checkNotNull(KINDS[kind]), data))
            return Draft(null, 0UL, item)
        }

        internal fun of(id: String, revision: ULong, json: ByteArray): Draft = try {
            Draft(id, revision, JSONObject(json.decodeToString()))
        } finally {
            json.fill(0)
        }

        private val KINDS = mapOf(
            ItemKind.LOGIN to "login",
            ItemKind.PAYMENT_CARD to "payment_card",
            ItemKind.IDENTITY to "identity",
            ItemKind.SECURE_NOTE to "secure_note",
            ItemKind.SSH_KEY to "ssh_key",
            ItemKind.API_KEY to "api_key"
        )

        private val INPUTS = mapOf(
            ItemKind.LOGIN to listOf(Input.Username, Input.Password, Input.AuthenticatorKey),
            ItemKind.PAYMENT_CARD to listOf(
                Input.CardNumber,
                Input.ExpiryMonth,
                Input.ExpiryYear,
                Input.SecurityCode,
                Input.NameOnCard,
                Input.Brand
            ),
            ItemKind.IDENTITY to listOf(
                Input.Title,
                Input.FirstName,
                Input.MiddleName,
                Input.LastName,
                Input.Username,
                Input.Company,
                Input.Email,
                Input.Phone,
                Input.Address1,
                Input.Address2,
                Input.Address3,
                Input.City,
                Input.State,
                Input.PostalCode,
                Input.Country,
                Input.Ssn,
                Input.PassportNumber,
                Input.LicenseNumber
            ),
            ItemKind.API_KEY to listOf(
                Input.Service,
                Input.Key,
                Input.Secret,
                Input.Endpoint,
                Input.AllowedSites
            ),
            ItemKind.SSH_KEY to listOf(Input.PrivateKey, Input.Passphrase, Input.PublicKey)
        )
    }
}

/**
 * What a line such as `ssh-ed25519 AAAA… jane@laptop` says about its key, so that nobody has to
 * type it.
 */
class SshPublicKey private constructor(
    val algorithm: String,
    /** `SHA256:…`, as `ssh-keygen -l` writes it. */
    val fingerprint: String
) {
    companion object {
        /** Four bytes with the length of the kind, which is in the key again. */
        private const val PREFIX = 4

        fun read(line: String): SshPublicKey? {
            val (kind, encoded) = line.trim().split(Regex("\\s+")).takeIf { it.size >= 2 } ?: return null
            val algorithm = when {
                kind.removePrefix("sk-").substringBefore('@') == "ssh-ed25519" -> "ed25519"
                kind == "ssh-rsa" -> "rsa"
                kind.removePrefix("sk-").startsWith("ecdsa-sha2-") -> "ecdsa"
                else -> return null
            }
            val key = try {
                Base64.getDecoder().decode(encoded)
            } catch (_: IllegalArgumentException) {
                return null
            }
            val inside = key.drop(PREFIX).take(kind.length).toByteArray()
            if (!inside.contentEquals(kind.toByteArray())) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(key)
            return SshPublicKey(
                algorithm,
                "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
            )
        }
    }
}

private fun JSONObject.text(key: String) = if (isNull(key)) "" else getString(key)

private fun JSONObject.putText(key: String, value: String) {
    if (value == text(key)) return
    if (value.isEmpty()) remove(key) else put(key, value)
}

private fun JSONObject.strings(key: String): List<String> {
    val all = optJSONArray(key) ?: return emptyList()
    return (0 until all.length()).map(all::getString)
}

private fun JSONObject.objects(key: String): List<JSONObject> {
    val all = optJSONArray(key) ?: return emptyList()
    return (0 until all.length()).map(all::getJSONObject)
}

private fun JSONObject.putList(key: String, values: List<Any>) {
    if (values.isEmpty()) remove(key) else put(key, JSONArray(values))
}

private fun JSONObject.copy() = JSONObject(toString())

private fun isSame(one: Any?, other: Any?): Boolean = when (one) {
    is JSONObject ->
        other is JSONObject && one.length() == other.length() &&
            one.keys().asSequence().all { isSame(one.get(it), other.opt(it)) }

    is JSONArray ->
        other is JSONArray && one.length() == other.length() &&
            (0 until one.length()).all { isSame(one.get(it), other.get(it)) }

    is Number -> other is Number && one.toString() == other.toString()

    else -> one == other
}
