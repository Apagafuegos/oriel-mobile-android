package com.oriel.app

import com.oriel.app.autofill.Callers
import com.oriel.vault.VaultGateway
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** What the device tests use of the app. Hilt only finds it here, not in the tests. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestParts {
    fun vault(): VaultGateway

    fun settings(): Settings

    fun callers(): Callers
}
