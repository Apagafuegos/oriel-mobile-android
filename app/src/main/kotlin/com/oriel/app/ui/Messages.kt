package com.oriel.app.ui

import android.content.Context
import android.content.res.Resources
import com.oriel.app.R
import com.oriel.design.R as D
import com.oriel.vault.Problem
import com.oriel.vault.VaultException

/** Texts for what went wrong. Computed when it happens, because some of them count time. */
fun Resources.message(
    error: VaultException,
    retryAt: Long = 0,
    wrongPassword: Int = D.string.oriel_unlock_wrong_password
): String = when (error.problem) {
    Problem.Offline -> getString(D.string.oriel_error_offline)
    Problem.Server, Problem.Storage -> getString(R.string.error_server)
    Problem.InvalidServer -> getString(R.string.error_invalid_server)
    Problem.InsecureServer -> getString(R.string.error_insecure_server)
    Problem.WrongPassword -> getString(wrongPassword)
    Problem.WrongCode -> getString(R.string.error_wrong_code)
    Problem.WeakPassword -> getString(R.string.error_weak_password)
    Problem.AccountExists -> getString(R.string.error_account_exists)
    Problem.RegistrationClosed -> getString(R.string.error_registration_closed)
    Problem.TooManyAttempts -> tooMany(retryAt)
    Problem.SignInNeeded -> getString(D.string.oriel_error_session_expired)
    Problem.ConfirmationNeeded -> getString(D.string.oriel_reprompt_title)
    Problem.FilePasswordNeeded -> getString(R.string.import_password)
    Problem.WrongFilePassword -> getString(R.string.import_wrong)
    Problem.FileOfOtherAccount -> getString(R.string.import_other)
    Problem.UnknownFile -> getString(R.string.import_unknown)
    Problem.Locked -> getString(D.string.oriel_error_vault_locked)
}

private fun Resources.tooMany(retryAt: Long): String {
    val seconds = (retryAt - System.currentTimeMillis() + 999) / 1000
    if (seconds <= 0) return getString(R.string.error_too_many)
    return getQuantityString(D.plurals.oriel_unlock_retry_in, seconds.toInt(), seconds.toInt())
}

fun Context.message(error: VaultException, retryAt: Long = 0) = resources.message(error, retryAt)
