package com.vscodroid

import android.app.Application
import com.vscodroid.util.Logger

class VSCodroidApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Logger.init(this)
    }
}
