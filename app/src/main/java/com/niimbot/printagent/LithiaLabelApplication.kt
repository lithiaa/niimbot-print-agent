package com.niimbot.printagent

import android.app.Application
import com.niimbot.printagent.ui.AppAppearance
import android.util.Log
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class LithiaLabelApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppAppearance.init(this)
        Log.i("LithiaLabelApp", "Application created")
    }
}
