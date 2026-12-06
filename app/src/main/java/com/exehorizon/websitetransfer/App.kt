package com.exehorizon.websitetransfer

import android.app.Application
import com.exehorizon.websitetransfer.core.PythonBridge
import com.exehorizon.websitetransfer.core.Sessions

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Sessions.init(this)
        PythonBridge.init(this)
    }
}
