package com.bulkcompress.app

import android.app.Application
import android.util.Log
import java.io.File
import java.util.Date

/** Saves the last crash so the next launch can show what went wrong. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                File(filesDir, "crash.txt").writeText("${Date()}\n${Log.getStackTraceString(e)}")
            } catch (_: Throwable) {
            }
            old?.uncaughtException(t, e)
        }
    }
}
