package com.oriel.app.autofill

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.credentials.CredentialManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import com.oriel.app.passkeys.OrielCredentialService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the phone and its browsers let this app do. Only the user can change it, in their settings. */
@Singleton
class Setup @Inject constructor(@param:ApplicationContext private val context: Context) {
    data class State(
        val fillsLogins: Boolean = false,
        /** `null` before Android 14, where only Google keeps passkeys. */
        val hasPasskeys: Boolean? = null,
        /** Whether each Chrome on this phone uses the autofill of the phone. */
        val chromes: Map<Chrome, Boolean> = emptyMap()
    ) {
        /** One that is left to set up. Chrome only matters once the phone itself is ready. */
        val closedChrome get() = chromes.entries.firstOrNull { fillsLogins && !it.value }?.key
        val isDone get() = fillsLogins && hasPasskeys != false && closedChrome == null
    }

    enum class Chrome(val label: String, val packageName: String) {
        Stable("Chrome", "com.android.chrome"),
        Beta("Chrome Beta", "com.chrome.beta"),
        Dev("Chrome Dev", "com.chrome.dev")
    }

    suspend fun read(): State = withContext(Dispatchers.IO) {
        State(
            fillsLogins = context.getSystemService(AutofillManager::class.java)
                ?.hasEnabledAutofillServices() == true,
            hasPasskeys = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.getSystemService(CredentialManager::class.java)?.isEnabledCredentialProviderService(
                    ComponentName(context, OrielCredentialService::class.java)
                )
            } else {
                null
            },
            chromes = Chrome.entries.mapNotNull { chrome -> stateOf(chrome)?.let { chrome to it } }.toMap()
        )
    }

    /** `null` if it is not here, or too old to say. */
    private fun stateOf(chrome: Chrome): Boolean? = try {
        val address = Uri.Builder().scheme("content")
            .authority("${chrome.packageName}.AutofillThirdPartyModeContentProvider")
            .path("autofill_third_party_mode").build()
        context.contentResolver.query(address, arrayOf(CHROME_STATE), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow(CHROME_STATE)) != 0 else null
        }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        /** Android 14 has it too, but its name only since Android 15. */
        private const val PASSKEY_SETTINGS = "android.settings.CREDENTIAL_PROVIDER"
        private const val CHROME_STATE = "autofill_third_party_state"

        fun autofillSettings(context: Context) = Intent(
            Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
            "package:${context.packageName}".toUri()
        )

        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        fun passkeySettings(context: Context) =
            Intent(PASSKEY_SETTINGS, "package:${context.packageName}".toUri())

        fun settingsOf(chrome: Chrome): Intent = Intent(Intent.ACTION_APPLICATION_PREFERENCES)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .addCategory(Intent.CATEGORY_APP_BROWSER)
            .addCategory(Intent.CATEGORY_PREFERENCE)
            .setPackage(chrome.packageName)
    }
}
