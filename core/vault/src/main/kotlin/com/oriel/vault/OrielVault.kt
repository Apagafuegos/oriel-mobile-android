package com.oriel.vault

import com.oriel.core.AgentBoundGrant
import com.oriel.core.AgentHolderCore
import com.oriel.core.ApiRequest
import com.oriel.core.Device
import com.oriel.core.Import
import com.oriel.core.Register
import com.oriel.core.SignIn
import com.oriel.core.SignInStep
import com.oriel.core.SignedIn
import com.oriel.core.Sync
import com.oriel.core.Vault
import com.oriel.core.VaultKey
import com.oriel.core.newUuid
import com.oriel.core.parseServerUrl
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** `directory` must not be part of backups. */
class OrielVault(
    private val directory: File,
    sealer: Sealer,
    /** How the server lists this device. */
    private val deviceName: String,
    private val now: () -> Long = System::currentTimeMillis
) : VaultGateway {
    private class Pending(val server: String, val deviceId: String, val flow: SignIn)

    private class Opened(val account: Account, val vault: Vault) {
        /** What the user may import. */
        var import: Import? = null

        /** Whether the vault has the key that signs for the account. */
        @Volatile
        var canSign = false
    }

    private class Contents(
        val items: List<ListedItem> = emptyList(),
        val trash: List<ListedItem> = emptyList(),
        val folders: List<Folder> = emptyList()
    )

    private val connection = Connection()
    private val relay = Relay(connection.client)
    private val accounts = AccountFile(File(directory, "account"))
    private val attempts = Attempts(File(directory, "attempts"), now)
    private val tokens = TokenStore(File(directory, "tokens"), sealer, connection, now)
    override val unlockDirectory = File(directory, "unlock")

    /** One password at a time, so that parallel attempts are delayed too. */
    private val entry = Mutex()
    private val syncing = Mutex()
    private var pending: Pending? = null

    /** Protects the two below, and the order of [state], [items], [trash] and [folders]. */
    private val guard = Any()
    private var opened: Opened? = null

    /** Goes up with every lock, so that a vault that is still opening then stays closed. */
    private var locks = 0

    private val mutableState = MutableStateFlow(stateOf(accounts.read()))
    override val state = mutableState.asStateFlow()
    private val mutableSync = MutableStateFlow(SyncState.Idle)
    override val sync = mutableSync.asStateFlow()
    private val mutableItems = MutableStateFlow(emptyList<ListedItem>())
    override val items = mutableItems.asStateFlow()
    private val mutableTrash = MutableStateFlow(emptyList<ListedItem>())
    override val trash = mutableTrash.asStateFlow()
    private val mutableFolders = MutableStateFlow(emptyList<Folder>())
    override val folders = mutableFolders.asStateFlow()
    override val retryAt get() = attempts.retryAt

    private fun stateOf(account: Account?) = if (account?.unlockRecord == null) {
        VaultState.SignedOut(account?.server, account?.email)
    } else {
        VaultState.Locked(account.server, account.email)
    }

    // Signing in

    override suspend fun register(server: String, email: String, password: ByteArray) {
        val again = password.copyOf()
        try {
            wiping(password) {
                val origin = explained { parseServerUrl(server) }
                Register(email.trim(), password).use { flow ->
                    var request: ApiRequest? = flow.firstRequest()
                    while (request != null) {
                        val answer = connection.send(origin, request)
                        request = flow.respond(answer.status.toUShort(), answer.body)
                    }
                }
            }
            signIn(server, email, again)
        } finally {
            again.fill(0)
        }
    }

    override suspend fun signIn(server: String, email: String, password: ByteArray) = wiping(password) {
        entry.withLock {
            pending = null
            val origin = parseServerUrl(server)
            val name = email.trim()
            val before = accounts.read()
            // The server refuses a device that already belongs to another user.
            val isSame = before?.server == origin && before.email.equals(name, ignoreCase = true)
            val deviceId = if (isSame) before.deviceId else newUuid()
            val flow = SignIn(name, password, Device(deviceId, deviceName, "android"))
            advance(Pending(origin, deviceId, flow), flow.firstRequest())
        }
    }

    override suspend fun secondFactor(code: String, isRecoveryCode: Boolean) = wiping {
        entry.withLock {
            val it = pending ?: throw VaultException(Problem.SignInNeeded)
            advance(it, if (isRecoveryCode) it.flow.recoveryCode(code) else it.flow.totp(code))
            Unit
        }
    }

    private suspend fun advance(it: Pending, first: ApiRequest): SignInResult {
        var request = first
        while (true) {
            val answer = connection.send(it.server, request)
            when (val step = it.flow.respond(answer.status.toUShort(), answer.body)) {
                is SignInStep.Send -> request = step.request

                is SignInStep.SecondFactor -> {
                    pending = it
                    return SignInResult.SecondFactor
                }

                is SignInStep.Done -> {
                    pending = null
                    finish(it, step.account)
                    return SignInResult.Done
                }
            }
        }
    }

    private suspend fun finish(it: Pending, signedIn: SignedIn) {
        // The vault may be open already, after its tokens have expired.
        lock()
        val before = accounts.read()
        if (before?.userId != signedIn.userId || before.server != it.server) {
            unlockDirectory.deleteRecursively()
        }
        val account = Account(
            server = it.server,
            email = signedIn.email,
            userId = signedIn.userId,
            deviceId = it.deviceId,
            unlockRecord = signedIn.unlockRecord
        )
        // The account comes last. Until then, the next start would still know the previous one.
        tokens.replace(signedIn.tokens)
        accounts.write(account)
        attempts.clear()
        mutableSync.value = SyncState.Idle
        mutableState.value = stateOf(account)
        signedIn.key.use { key -> open(account, key, synchronized(guard) { locks }) }
    }

    // Unlocking

    override suspend fun unlock(password: ByteArray) = wiping(password) {
        entry.withLock {
            val locksBefore = synchronized(guard) { locks }
            val account = signedIn()
            tryPassword(account, password).use { open(account, it, locksBefore) }
        }
    }

    override suspend fun unlockWithKey(key: ByteArray) = wiping(key) {
        entry.withLock {
            val locksBefore = synchronized(guard) { locks }
            val account = signedIn()
            VaultKey.fromExported(account.userId, key, nowSecs()).use { open(account, it, locksBefore) }
        }
    }

    override suspend fun confirm(password: ByteArray) = wiping(password) {
        entry.withLock { tryPassword(signedIn(), password).close() }
    }

    private fun signedIn() =
        accounts.read()?.takeIf { it.unlockRecord != null } ?: throw VaultException(Problem.SignInNeeded)

    private fun tryPassword(account: Account, password: ByteArray): VaultKey {
        attempts.begin()
        val record = checkNotNull(account.unlockRecord)
        return VaultKey.fromPassword(account.email, account.deviceId, password, record)
            .also { attempts.clear() }
    }

    private fun open(account: Account, key: VaultKey, locksBefore: Int) {
        val file = vaultFile(account)
        file.parentFile?.mkdirs()
        val vault = Vault.open(key, account.userId, file.path)
        val contents = try {
            read(vault)
        } catch (error: VaultException) {
            vault.close()
            throw error
        }
        synchronized(guard) {
            if (locks != locksBefore || opened != null) {
                vault.lock()
                vault.close()
                if (locks != locksBefore) throw VaultException(Problem.Locked)
                return
            }
            opened = Opened(account, vault)
            show(contents)
            mutableState.value = VaultState.Unlocked(account.server, account.email)
        }
    }

    private fun vaultFile(account: Account) = File(directory, "vaults/${account.userId}.db")

    override suspend fun exportKey() = withVault {
        it.exportKey(nowSecs(), nowSecs() + KEY_VALID_SECS)
    }

    override fun lock() {
        synchronized(guard) {
            locks += 1
            val it = opened ?: return
            it.import?.close()
            opened = null
            show(Contents())
            mutableState.value = VaultState.Locked(it.account.server, it.account.email)
            // Not closed as well, because another thread may still ask it something.
            it.vault.lock()
        }
    }

    // Leaving

    override suspend fun pendingCount() = withVault { it.pendingCount().toInt() }

    override suspend fun signOut() = wiping {
        val account = signedIn()
        val isSynced = synchronized(guard) { opened }?.vault?.pendingCount() == 0UL
        try {
            val path = "/api/v1/account/devices/${account.deviceId}"
            connection.send(account.server, ApiRequest("DELETE", path, null), tokens.access(account.server))
        } catch (_: VaultException) {
            // The server lists this device until the user removes it there.
        } catch (_: TokenStore.Ended) {
            // Signed out there already.
        }
        forget()
        if (isSynced) {
            val file = vaultFile(account)
            for (suffix in listOf("", "-wal", "-shm")) File(file.path + suffix).delete()
        }
    }

    /**
     * Without the record, the password no longer opens anything on this device. The encrypted vault
     * stays if it may have changes that the server does not know, until the same user is back.
     */
    private suspend fun forget() = entry.withLock {
        lock()
        val left = accounts.read()?.copy(unlockRecord = null) ?: return@withLock
        accounts.write(left)
        unlockDirectory.deleteRecursively()
        tokens.clear()
        attempts.clear()
        mutableSync.value = SyncState.Idle
        mutableState.value = stateOf(left)
    }

    // Changes

    override suspend fun sync() = syncing.withLock {
        val it = synchronized(guard) { opened } ?: return@withLock
        mutableSync.value = SyncState.Syncing
        mutableSync.value = try {
            wiping { exchange(it) }
            SyncState.Idle
        } catch (error: VaultException) {
            when (error.problem) {
                Problem.Offline -> SyncState.Offline
                Problem.Locked -> SyncState.Idle
                else -> SyncState.Failed
            }
        } catch (ended: TokenStore.Ended) {
            if (ended.isRevoked) forget()
            if (ended.isRevoked) SyncState.Idle else SyncState.SignInNeeded
        } finally {
            // Leaving the screen cancels this.
            mutableSync.compareAndSet(SyncState.Syncing, SyncState.Idle)
        }
    }

    private suspend fun exchange(it: Opened) = Sync().use { sync ->
        try {
            while (true) {
                val request = sync.next(it.vault) ?: break
                val answer = authorized(it.account.server, request)
                sync.respond(it.vault, answer.status.toUShort(), answer.body, now())
            }
        } finally {
            if (sync.hasNews()) reload(it)
        }
    }

    private suspend fun authorized(server: String, request: ApiRequest): Answer {
        val token = tokens.access(server)
        val answer = connection.send(server, request, token)
        if (answer.status != TokenStore.UNAUTHORIZED) return answer
        return connection.send(server, request, tokens.access(server, refused = token))
    }

    // Agents

    override suspend fun serveRelay(listener: RelayListener) = wiping {
        relay.serve(signedIn().server, relayTicket(), listener)
    }

    override suspend fun meetAtRelay(code: String, listener: RelayListener) = wiping {
        relay.meet(signedIn().server, relayTicket(), code, listener)
    }

    override suspend fun relayTicket() = wiping {
        val answer = asked(ApiRequest("POST", "/api/v1/relay/ticket", ""))
        ticketIn(answer) ?: throw VaultException(Problem.Server)
    }

    /** What the server says to this device, also while the vault is locked. */
    private suspend fun asked(request: ApiRequest): String {
        val answer = try {
            authorized(signedIn().server, request)
        } catch (ended: TokenStore.Ended) {
            if (ended.isRevoked) forget()
            throw VaultException(Problem.SignInNeeded)
        }
        return when (answer.status) {
            0 -> throw VaultException(Problem.Offline)
            OK -> answer.body
            TokenStore.UNAUTHORIZED -> throw VaultException(Problem.SignInNeeded)
            else -> throw VaultException(Problem.Server)
        }
    }

    override suspend fun agentLogins() = withVault { vault ->
        // Later versions of the core can use other kinds of items too.
        val logins = vault.list(now()).items.filter { it.kind == ItemKind.LOGIN && it.deletedAt == null }
        logins.mapNotNull { login ->
            val hosts = websitesOf(login.addresses).ifEmpty { return@mapNotNull null }
            val fields = vault.detail(login.id).fields.map { it.path }
            if (PASSWORD !in fields) return@mapNotNull null
            AgentLogin(login.id, login.name, hosts, USERNAME in fields, login.needsConfirmation)
        }
    }

    override suspend fun signGrant(grant: ByteArray) = wiping {
        val it = synchronized(guard) { opened } ?: throw VaultException(Problem.Locked)
        if (!it.canSign) {
            val keys = wrappedKeysIn(asked(ApiRequest("GET", "/api/v1/account", null)))
            it.vault.loadSigningKey(keys ?: throw VaultException(Problem.Server), it.account.email)
            it.canSign = true
        }
        it.vault.signAgentGrant(grant)
    }

    private fun wrappedKeysIn(body: String): ByteArray? = try {
        Base64.getDecoder().decode(JSONObject(body).getString("wrapped_keypair"))
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    override suspend fun lend(holder: AgentHolderCore, grant: AgentBoundGrant) =
        withVault { holder.keepApproved(it, listOf(grant)) }

    private fun ticketIn(body: String): String? = try {
        JSONObject(body).getString("ticket").takeIf { it.isNotEmpty() && it.all(TICKET::contains) }
    } catch (_: JSONException) {
        null
    }

    private fun reload(it: Opened) {
        synchronized(guard) {
            if (opened === it) show(read(it.vault))
        }
    }

    private fun read(vault: Vault) = explained {
        val (items, trash) = vault.list(now()).items.partition { it.deletedAt == null }
        Contents(items, trash, vault.folders())
    }

    private fun show(contents: Contents) {
        // First, so that no item is ever in a folder without a name.
        mutableFolders.value = contents.folders
        mutableItems.value = contents.items
        mutableTrash.value = contents.trash
    }

    override suspend fun create(json: ByteArray) = wiping(json) {
        changing { it.create(json, now()) }
    }

    override suspend fun draft(id: String, isConfirmed: Boolean) = withVault {
        // The revision first. If a sync comes between the two, `save` still knows what the user saw.
        val revision = it.detail(id).item.revision
        Draft.of(id, revision, it.draft(id, isConfirmed))
    }

    override suspend fun save(draft: Draft, isConfirmed: Boolean): String {
        val json = draft.toBytes()
        return wiping(json) {
            changing {
                val id = draft.id ?: return@changing it.create(json, now())
                // The server may have taken our last change meanwhile, which gives the same item
                // another revision. That is no conflict.
                val revision = it.detail(id).item.revision
                val stored = Draft.of(id, revision, it.draft(id, isConfirmed))
                val seen = if (stored.version == draft.version) revision else draft.revision
                it.update(id, seen, json, isConfirmed, now())
                id
            }
        }
    }

    override suspend fun createPasskey(itemId: String?, origin: String, request: String) = wiping {
        changing { it.createPasskey(itemId, origin, request, now()) }
    }

    override suspend fun moveToTrash(id: String) = wiping {
        changing { it.trash(id, now()) }
    }

    override suspend fun restore(id: String) = wiping {
        changing { it.restore(id, now()) }
    }

    override suspend fun moveToTrash(ids: Collection<String>) = wiping {
        changing { it.trashAll(ids.toList(), now()).toInt() }
    }

    override suspend fun restore(ids: Collection<String>) = wiping {
        changing { for (id in ids) it.restore(id, now()) }
    }

    override suspend fun arrange(ids: Collection<String>, change: Arrange) = wiping {
        changing { it.arrange(ids.toList(), change, now()).toInt() }
    }

    override suspend fun createFolder(name: String) = wiping {
        changing { it.createFolder(name, now()) }
    }

    override suspend fun renameFolder(id: String, name: String) = wiping {
        changing<Unit> { it.renameFolder(id, name, now()) }
    }

    override suspend fun deleteFolder(id: String) = wiping {
        changing { it.deleteFolder(id, now()) }
    }

    override suspend fun renameTag(tag: String, name: String) = wiping {
        changing<Unit> { it.renameTag(tag, name, now()) }
    }

    override suspend fun deleteTag(tag: String) = wiping {
        changing<Unit> { it.deleteTag(tag, now()) }
    }

    override suspend fun readImport(file: ByteArray, password: ByteArray?): Found {
        forgetImport()
        return wiping(file, password ?: ByteArray(0)) {
            val it = synchronized(guard) { opened } ?: throw VaultException(Problem.Locked)
            val import = it.vault.readImport(file, password, now())
            val kinds = import.kinds().map { (kind, count) -> kind to count.toInt() }
            val found = Found(kinds, import.known().toInt(), import.lost())
            synchronized(guard) {
                if (opened !== it) {
                    import.close()
                    throw VaultException(Problem.Locked)
                }
                it.import?.close()
                it.import = import
            }
            found
        }
    }

    override suspend fun importRead() = wiping {
        val import = synchronized(guard) { opened?.import.also { opened?.import = null } }
            ?: throw VaultException(Problem.Locked)
        import.use { changing { vault -> vault.import(it, now()).toInt() } }
    }

    override fun forgetImport() = synchronized(guard) {
        opened?.import?.close()
        opened?.import = null
    }

    private fun <R> changing(change: (Vault) -> R): R {
        val it = synchronized(guard) { opened } ?: throw VaultException(Problem.Locked)
        return change(it.vault).also { _ -> reload(it) }
    }

    // Reading

    override suspend fun detail(id: String) = withVault { it.detail(id) }

    override suspend fun <R> withSecret(
        id: String,
        path: String,
        isConfirmed: Boolean,
        block: (ByteArray) -> R
    ) = withVault {
        val secret = it.field(id, path, isConfirmed)
        try {
            block(secret)
        } finally {
            secret.fill(0)
        }
    }

    override suspend fun totp(id: String, isConfirmed: Boolean) =
        withVault { it.totp(id, nowSecs(), isConfirmed) }

    override suspend fun matches(address: String) = withVault { it.matches(address) }

    override suspend fun passkeys(rpId: String, allowed: List<String>) =
        withVault { it.passkeys(rpId, allowed) }

    override suspend fun usePasskey(itemId: String, credentialId: String, request: String) =
        withVault { it.usePasskey(itemId, credentialId, request) }

    private suspend fun <R> withVault(run: (Vault) -> R): R = wiping {
        val it = synchronized(guard) { opened } ?: throw VaultException(Problem.Locked)
        run(it.vault)
    }

    private fun nowSecs() = (now() / 1000).toULong()

    /** Runs slow work away from the screen, and wipes what it was given. */
    private suspend fun <R> wiping(vararg secrets: ByteArray, run: suspend () -> R): R = try {
        withContext(Dispatchers.IO) { explained { run() } }
    } finally {
        secrets.forEach { it.fill(0) }
    }

    private companion object {
        const val OK = 200
        const val USERNAME = "/data/login/username"
        const val PASSWORD = "/data/login/password"

        /** What can be in an address as it is. */
        val TICKET = ('a'..'z') + ('A'..'Z') + ('0'..'9') + '-' + '_'

        /** Keys of the hardware protect it, and only the account can end it. */
        const val KEY_VALID_SECS = 10UL * 365UL * 86_400UL
    }
}
