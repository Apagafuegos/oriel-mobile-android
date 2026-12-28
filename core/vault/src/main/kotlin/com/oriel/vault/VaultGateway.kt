package com.oriel.vault

import java.io.File
import kotlinx.coroutines.flow.StateFlow

// Data from the core. Only this module uses its objects.
typealias ListedItem = com.oriel.core.ListedItem
typealias ItemKind = com.oriel.core.ItemKind
typealias ItemDetail = com.oriel.core.ItemDetail
typealias DetailField = com.oriel.core.DetailField
typealias FieldKind = com.oriel.core.FieldKind
typealias TotpCode = com.oriel.core.TotpCode
typealias Folder = com.oriel.core.Folder
typealias SiteMatch = com.oriel.core.SiteMatch
typealias ListedPasskey = com.oriel.core.ListedPasskey
typealias Arrange = com.oriel.core.Arrange

/** What is in the file of another password manager. */
data class Found(
    /** The new items, the most common kind first. */
    val kinds: List<Pair<ItemKind, Int>>,
    /** How many are in the vault already. */
    val known: Int,
    /** The names of what cannot be imported. */
    val lost: List<String>
)

sealed interface VaultState {
    /** With the last account, if there was one. */
    data class SignedOut(val server: String?, val email: String?) : VaultState

    data class Locked(val server: String, val email: String) : VaultState

    data class Unlocked(val server: String, val email: String) : VaultState
}

enum class SyncState { Idle, Syncing, Offline, Failed, SignInNeeded }

enum class SignInResult { Done, SecondFactor }

/** What the ways to open the vault without the password need. */
interface KeyVault {
    /** Everything in here is deleted when the account leaves this device. */
    val unlockDirectory: File

    /** The key of the open vault. Encrypt it with a key of the hardware at once, and wipe it. */
    suspend fun exportKey(): ByteArray

    /** With a key from [exportKey]. */
    suspend fun unlockWithKey(key: ByteArray)
}

/**
 * The account and its vault on this device. Everything that fails throws a [VaultException].
 * Passwords and keys that are given to it are wiped.
 */
interface VaultGateway :
    KeyVault,
    AgentGateway {
    val state: StateFlow<VaultState>
    val sync: StateFlow<SyncState>

    /** Without those in the trash. Empty while the vault is locked. */
    val items: StateFlow<List<ListedItem>>

    /** Those in the trash. Only their names can be read until they are restored. */
    val trash: StateFlow<List<ListedItem>>

    /** Empty while the vault is locked. */
    val folders: StateFlow<List<Folder>>

    /** Creates an account and signs in. */
    suspend fun register(server: String, email: String, password: ByteArray)

    suspend fun signIn(server: String, email: String, password: ByteArray): SignInResult

    /** After [SignInResult.SecondFactor]. Can be tried again after a wrong code. */
    suspend fun secondFactor(code: String, isRecoveryCode: Boolean)

    /** Works without the server. */
    suspend fun unlock(password: ByteArray)

    /** Milliseconds since 1970. The password is refused until then. */
    val retryAt: Long

    /** Checks the password again while the vault is open. */
    suspend fun confirm(password: ByteArray)

    /** Closes the vault and wipes its keys. */
    fun lock()

    /** How many changes the server does not have yet. */
    suspend fun pendingCount(): Int

    /** Also works without the server. */
    suspend fun signOut()

    /** Sends and fetches changes. How it went is in [sync]. */
    suspend fun sync()

    suspend fun detail(id: String): ItemDetail

    /** Gives one field to `block` and wipes it afterwards. */
    suspend fun <R> withSecret(id: String, path: String, isConfirmed: Boolean, block: (ByteArray) -> R): R

    suspend fun totp(id: String, isConfirmed: Boolean): TotpCode

    /** Logins for an address such as `https://mail.example` or `androidapp://com.example`, best first. */
    suspend fun matches(address: String): List<SiteMatch>

    /** Those that a site accepts. If it names none in `allowed`, all that it has. */
    suspend fun passkeys(rpId: String, allowed: List<String>): List<ListedPasskey>

    /** Makes a passkey in a login, or in a new one, and returns the answer for the site. */
    suspend fun createPasskey(itemId: String?, origin: String, request: String): String

    /** The answer for the site. */
    suspend fun usePasskey(itemId: String, credentialId: String, request: String): String

    /** Stores a new item and returns its ID. */
    suspend fun create(json: ByteArray): String

    /** An item to edit. */
    suspend fun draft(id: String, isConfirmed: Boolean): Draft

    /**
     * Stores a new or edited item and returns its ID. The next [sync] sends it. If somebody else has
     * changed the item since the draft was made, that keeps both.
     */
    suspend fun save(draft: Draft, isConfirmed: Boolean): String

    suspend fun moveToTrash(id: String)

    /** Returns how many there were. */
    suspend fun moveToTrash(ids: Collection<String>): Int

    suspend fun restore(id: String)

    suspend fun restore(ids: Collection<String>)

    /** Sorts many items at once, or none if it fails. Returns how many it has changed. */
    suspend fun arrange(ids: Collection<String>, change: Arrange): Int

    /** Returns the ID of the folder. One that is called so already is used. */
    suspend fun createFolder(name: String): String

    /** If another folder is called so already, everything moves there. */
    suspend fun renameFolder(id: String, name: String)

    /** The items in it stay, without a folder. */
    suspend fun deleteFolder(id: String)

    /** If there is a tag with that name already, the two become one. */
    suspend fun renameTag(tag: String, name: String)

    /** The items stay. */
    suspend fun deleteTag(tag: String)

    /** Reads an export of another password manager. Changes nothing until [importRead]. */
    suspend fun readImport(file: ByteArray, password: ByteArray?): Found

    /** Stores what [readImport] has found, all or nothing, and returns how much that is. */
    suspend fun importRead(): Int

    /** Forgets what [readImport] has found. Locking does too. */
    fun forgetImport()
}
