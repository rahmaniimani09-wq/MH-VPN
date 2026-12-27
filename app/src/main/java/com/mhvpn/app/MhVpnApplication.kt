package com.mhvpn.app

import android.app.Application
import android.os.Process
import kotlin.system.exitProcess

class MhVpnApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { DiagnosticsReporter.recordCrash(applicationContext) }
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
        DiagnosticsReporter.initialize(this)
    }
}
