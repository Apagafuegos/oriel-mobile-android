package com.oriel.app

import android.app.Application
import com.oriel.security.SecretClipboard
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class OrielApp : Application() {
    @Inject lateinit var autoLock: AutoLock

    @Inject lateinit var clipboard: SecretClipboard

    override fun onCreate() {
        super.onCreate()
        autoLock.start()
        clipboard.watch()
    }
}
