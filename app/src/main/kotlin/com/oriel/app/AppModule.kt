package com.oriel.app

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.oriel.agents.AgentHolder
import com.oriel.agents.CoreEngine
import com.oriel.agents.HolderEngine
import com.oriel.agents.MachinePairing
import com.oriel.agents.PhoneKeys
import com.oriel.agents.Times
import com.oriel.app.autofill.LinkedApps
import com.oriel.security.BiometricProof
import com.oriel.security.BiometricUnlock
import com.oriel.security.DeviceSealer
import com.oriel.security.PinUnlock
import com.oriel.security.SecretClipboard
import com.oriel.vault.OrielVault
import com.oriel.vault.VaultGateway
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** Emulators have no secure hardware, and only developers use them. */
    private val needsHardware = !BuildConfig.DEBUG

    @Provides
    @Singleton
    fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Provides
    @Singleton
    fun vault(@ApplicationContext context: Context): VaultGateway = OrielVault(
        directory = File(context.noBackupFilesDir, "oriel"),
        sealer = DeviceSealer(),
        deviceName = Build.MODEL
    )

    @Provides
    @Singleton
    fun biometrics(@ApplicationContext context: Context, vault: VaultGateway) =
        BiometricUnlock(context, vault, needsHardware)

    @Provides
    @Singleton
    fun pin(vault: VaultGateway) = PinUnlock(vault, needsHardware)

    @Provides
    @Singleton
    fun proof(@ApplicationContext context: Context) = BiometricProof(context, needsHardware)

    @Provides
    @Singleton
    fun phoneKeys(vault: VaultGateway) =
        PhoneKeys(File(vault.unlockDirectory, "agents/identity"), DeviceSealer())

    @Provides
    @Singleton
    fun engine(vault: VaultGateway, keys: PhoneKeys, scope: CoroutineScope): HolderEngine =
        CoreEngine(vault, keys, scope)

    @Provides
    @Singleton
    fun pairing(vault: VaultGateway, keys: PhoneKeys) = MachinePairing(vault, keys)

    @Provides
    @Singleton
    fun agents(vault: VaultGateway, engine: HolderEngine, scope: CoroutineScope) = AgentHolder(
        vault = vault,
        engine = engine,
        directory = vault.unlockDirectory,
        sealer = DeviceSealer(),
        scope = scope,
        times = Times(elapsed = SystemClock::elapsedRealtime)
    )

    @Provides
    @Singleton
    fun linkedApps(vault: VaultGateway) = LinkedApps(vault.unlockDirectory, DeviceSealer())

    @Provides
    @Singleton
    fun clipboard(@ApplicationContext context: Context) = SecretClipboard(context)
}
