package com.oriel.security

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Duration
import java.util.UUID

/** Copies secrets, which the system then does not show, and removes them after a while. */
class SecretClipboard(private val context: Context) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    /** Which of our clips is still there, as far as this app can know. Has nothing of the vault. */
    private val memory = context.getSharedPreferences("clipboard", Context.MODE_PRIVATE)

    /** Notices what else is copied. The system only tells this while the app is on the screen. */
    fun watch() {
        clipboard.addPrimaryClipChangedListener {
            if (idOnClipboard() != memory.getString(ID, null)) memory.edit { remove(ID) }
        }
    }

    fun copy(label: String, secret: String, clearAfter: Duration?) {
        val id = UUID.randomUUID().toString()
        val clip = ClipData.newPlainText(label, secret)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(IS_SENSITIVE, true)
            putString(ID, id)
        }
        memory.edit(commit = true) { putString(ID, id) }
        clipboard.setPrimaryClip(clip)
        val work = WorkManager.getInstance(context)
        if (clearAfter == null) {
            work.cancelUniqueWork(WORK)
            return
        }
        // This runs even if the app is closed by then.
        val request = OneTimeWorkRequestBuilder<ClearWorker>()
            .setInitialDelay(clearAfter)
            .setInputData(workDataOf(ID to id))
            .build()
        work.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /** Leaves the clipboard alone if something else has been copied since, if the system says so. */
    fun clear(id: String) {
        if (memory.getString(ID, null) != id) return
        memory.edit { remove(ID) }
        // In the background, the system gives no description.
        if (clipboard.primaryClipDescription != null && idOnClipboard() != id) return
        clipboard.clearPrimaryClip()
    }

    private fun idOnClipboard() = clipboard.primaryClipDescription?.extras?.getString(ID)

    class ClearWorker(context: Context, parameters: WorkerParameters) :
        CoroutineWorker(context, parameters) {
        override suspend fun doWork(): Result {
            inputData.getString(ID)?.let { SecretClipboard(applicationContext).clear(it) }
            return Result.success()
        }
    }

    private companion object {
        /** `ClipDescription.EXTRA_IS_SENSITIVE`, which older versions know by this name too. */
        const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
        const val ID = "com.oriel.clip"
        const val WORK = "clear-clipboard"
    }
}
