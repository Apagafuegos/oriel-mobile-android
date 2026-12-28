package com.oriel.vault

import com.oriel.core.AgentBoundGrant
import com.oriel.core.AgentHolderCore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What everybody may know about a login that agents could use. */
data class AgentLogin(
    val itemId: String,
    val name: String,
    /** Where its password may go, such as `api.github.com` or `git.example.com:8443`. */
    val hosts: List<String>,
    val hasUsername: Boolean,
    /** It asks for the master password every time. */
    val isProtected: Boolean
)

/** What answering agents needs of the account. No secret comes out of it. */
interface AgentGateway : RelayGateway {
    /** Everything in the open vault that has a password and a website where that belongs. */
    suspend fun agentLogins(): List<AgentLogin>

    /** The signature of the account for a grant in its canonical form. Needs the server once. */
    suspend fun signGrant(grant: ByteArray): ByteArray

    /** Puts the password for this one approval into `holder`, and nothing else. */
    suspend fun lend(holder: AgentHolderCore, grant: AgentBoundGrant)
}

/** The websites of a login, each once. The same as in `oriel-services` on the desktop. */
internal fun websitesOf(addresses: List<String>): List<String> = addresses.mapNotNull { address ->
    val url = (if ("://" in address) address else "https://$address").toHttpUrlOrNull()
    // A star would look like more than it is, and the core sends nothing to an address in numbers.
    val host = url?.host?.takeIf { host -> host.all { it in HOST_LETTERS } && host.any { it in 'a'..'z' } }
    when {
        url == null || host == null -> null

        // What is not encrypted gets no secret, so only the encrypted website can be meant.
        url.port == HTTP || url.port == HTTPS -> host

        else -> "$host:${url.port}"
    }
}.distinct()

private val HOST_LETTERS = ('a'..'z') + ('0'..'9') + '.' + '-'
private const val HTTP = 80
private const val HTTPS = 443
