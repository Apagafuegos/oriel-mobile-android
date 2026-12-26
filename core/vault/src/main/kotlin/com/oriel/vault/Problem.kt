package com.oriel.vault

import com.oriel.core.OrielException

/** What the user has to know about something that did not work. */
enum class Problem {
    Offline,
    Server,
    InvalidServer,
    InsecureServer,
    WrongPassword,
    WrongCode,
    WeakPassword,
    AccountExists,
    RegistrationClosed,
    TooManyAttempts,
    SignInNeeded,
    ConfirmationNeeded,
    Locked,
    FilePasswordNeeded,
    WrongFilePassword,
    FileOfOtherAccount,
    UnknownFile,
    Storage
}

class VaultException(val problem: Problem) : Exception(problem.name)

internal fun OrielException.toVaultException() = VaultException(
    when (this) {
        is OrielException.Server -> if (status.toInt() == 0) Problem.Offline else Problem.Server

        is OrielException.InvalidServer -> Problem.InvalidServer

        is OrielException.InsecureServer -> Problem.InsecureServer

        is OrielException.WrongPassword -> Problem.WrongPassword

        is OrielException.WrongCode -> Problem.WrongCode

        is OrielException.WeakPassword -> Problem.WeakPassword

        is OrielException.AccountExists -> Problem.AccountExists

        is OrielException.RegistrationClosed -> Problem.RegistrationClosed

        is OrielException.TooManyAttempts -> Problem.TooManyAttempts

        is OrielException.ConfirmationNeeded -> Problem.ConfirmationNeeded

        is OrielException.Locked -> Problem.Locked

        is OrielException.FilePasswordNeeded -> Problem.FilePasswordNeeded

        is OrielException.WrongFilePassword -> Problem.WrongFilePassword

        is OrielException.FileOfOtherAccount -> Problem.FileOfOtherAccount

        is OrielException.UnknownFile -> Problem.UnknownFile

        is OrielException.NotFound,
        is OrielException.Malformed,
        is OrielException.Passkey,
        is OrielException.Storage,
        is OrielException.Used
        -> Problem.Storage
    }
)

internal inline fun <T> explained(run: () -> T): T = try {
    run()
} catch (error: OrielException) {
    throw error.toVaultException()
}
