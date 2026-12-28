package com.oriel.agents

import com.oriel.core.AgentIdentity
import com.oriel.core.OrielException
import com.oriel.vault.Sealer
import com.oriel.vault.readBytesOrNull
import com.oriel.vault.replaceBytes
import java.io.File

/** The keys by which paired machines know this phone. They go with the account. */
class PhoneKeys(private val file: File, private val sealer: Sealer) {
    /** `null` if there are none, and so no machine that knows them. */
    fun read(): AgentIdentity? {
        val seed = file.readBytesOrNull()?.let(sealer::open) ?: return null
        return try {
            AgentIdentity.fromSeedBytes(seed)
        } catch (_: OrielException) {
            null
        } finally {
            seed.fill(0)
        }
    }

    fun readOrCreate(): AgentIdentity = synchronized(this) {
        read() ?: AgentIdentity.generate().also {
            val seed = it.toSeedBytes()
            try {
                file.replaceBytes(sealer.seal(seed))
            } finally {
                seed.fill(0)
            }
        }
    }
}
