package com.oriel.agents

import com.oriel.vault.AgentTransport
import com.oriel.vault.Draft
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import com.oriel.vault.OrielVault
import com.oriel.vault.Site
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * With `oriel` from oriel-agent, whose path is in `ORIEL_AGENT`, through the relay of the server in
 * `ORIEL_SERVER`.
 */
class RealAgentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = System.getenv("ORIEL_SERVER").orEmpty()
    private val program = System.getenv("ORIEL_AGENT").orEmpty()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vault by lazy { OrielVault(folder.newFolder(), Xor, "Test phone") }
    private val keys by lazy { PhoneKeys(File(folder.root, "phone/agents/identity"), Xor) }
    private val pairing by lazy { MachinePairing(vault, keys) }
    private val secrets = CopyOnWriteArrayList<String?>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        secrets += request.header("Authorization")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(
                "${request.url.encodedPath} for ${secrets.last()}".toResponseBody("text/plain".toMediaType())
            )
            .build()
    }.build()
    private val holder by lazy {
        AgentHolder(
            vault = vault,
            engine = CoreEngine(vault, keys, scope, newTransport = { AgentTransport(client) }),
            directory = File(folder.root, "phone"),
            sealer = Xor,
            scope = scope,
            times = Times { System.nanoTime() / 1_000_000 }
        )
    }
    private val machine by lazy { folder.newFolder("machine") }

    @Before
    fun fillTheVault() = runBlocking {
        assumeTrue("ORIEL_SERVER or ORIEL_AGENT is not set", server.isNotEmpty() && program.isNotEmpty())
        vault.register(
            server,
            "test-${UUID.randomUUID()}@example.com",
            "crumpled-otter-violin-77".toByteArray()
        )
        val draft = Draft.new(ItemKind.LOGIN)
        draft.name = "Token"
        draft[Input.Password] = SECRET
        draft.sites = listOf(Site("https://api.github.com"))
        vault.save(draft, isConfirmed = false)
        holder.onUnlocked()
        vault.agentLogins().forEach(holder::share)
    }

    @After
    fun stop() = scope.cancel()

    /** On the machine. Ends with its output. */
    private fun oriel(vararg arguments: String, relay: String? = null): Pair<Process, StringBuffer> {
        val process = ProcessBuilder(program, *arguments).directory(machine).redirectErrorStream(true).apply {
            environment()["XDG_CONFIG_HOME"] = File(machine, "config").path
            environment()["HOME"] = machine.path
            relay?.let { environment()["ORIEL_RELAY_WS"] = it }
        }.start()
        val output = StringBuffer()
        thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine { output.appendLine(it) } }
        return process to output
    }

    private suspend fun link(isSame: Boolean): Triple<MachinePairing.Result, List<String>, String> {
        val code = MachinePairing.newCode()
        val ticket = vault.relayTicket()
        var words = emptyList<String>()
        val phone = scope.async {
            pairing.pair(code, "build-server", 1, {
                words = it
                isSame
            }, holder::add)
        }
        val (process, output) = oriel("link", "--server", server, "--code", code, "--ticket", ticket)
        val result = withTimeout(30_000) { phone.await() }
        assertTrue(output.toString(), process.waitFor(30, TimeUnit.SECONDS))
        // The last lines come right after the end.
        Thread.sleep(200)
        assertEquals(output.toString(), isSame, process.exitValue() == 0)
        return Triple(result, words, output.toString())
    }

    private suspend fun run(): Pair<Process, StringBuffer> {
        val relay = "${server.replace("http", "ws")}/api/v1/relay/ws?role=agent&ticket=${vault.relayTicket()}"
        val command = "curl -sS https://api.github.com/repos -H \"Authorization: Bearer \$GH_TOKEN\";" +
            " echo \" \$GH_TOKEN\""
        return oriel("run", "--", "sh", "-c", command, relay = relay)
    }

    @Test
    fun linksAndRunsACommandWithoutTheSecret() = runBlocking {
        // Somebody in between would show other words.
        val (refused, _, _) = link(isSame = false)
        assertEquals(MachinePairing.Result.Refused, refused)
        assertTrue(holder.state.value.machines.isEmpty())

        val (paired, words, output) = link(isSame = true)
        val known = (paired as MachinePairing.Result.Paired).machine
        assertEquals(listOf(known), holder.state.value.machines)
        assertEquals(5, words.size)
        assertTrue(output, words.joinToString(" ") in output)

        holder.onNetwork("wifi")
        holder.turnOn()
        withTimeout(10_000) { holder.state.first { it.link is Link.Online } }
        oriel("use", "Token").first.waitFor()
        val (process, heard) = run()
        val asked = withTimeout(20_000) { holder.state.first { it.asks.isNotEmpty() } }.asks.single()
        assertEquals(known, asked.machine)
        val approval = Approval(asked)
        assertTrue(holder.approve(approval, checkNotNull(holder.draw(approval))))
        assertTrue(heard.toString(), process.waitFor(30, TimeUnit.SECONDS))
        Thread.sleep(200)
        assertEquals(heard.toString(), listOf("Bearer $SECRET"), secrets)
        assertTrue(heard.toString(), "/repos for Bearer" in heard)
        assertFalse(heard.toString(), SECRET in heard)

        // The next run needs no question, also from another connection. After a stop, nothing works.
        withTimeout(20_000) { holder.state.first { it.link is Link.Online } }
        val (again, _) = run()
        assertTrue(again.waitFor(30, TimeUnit.SECONDS))
        assertEquals(2, secrets.size)
        holder.stopAgents()
        val (late, _) = run()
        assertTrue(late.waitFor(60, TimeUnit.SECONDS))
        assertEquals(2, secrets.size)
    }

    private companion object {
        const val SECRET = "tidal-otter-4711"
    }
}
