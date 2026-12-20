package com.example.peachbrowser

import android.app.Application
import com.example.peachbrowser.db.PeachDatabase
import com.example.peachbrowser.di.initKoin
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.clearWebViewFilesPreInit
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger

class PeachApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        AndroidContextHolder.context = this

        val koinApp = initKoin {
            androidLogger()
            androidContext(this@PeachApplication)
        }

        val shouldClearSession = try {
            val database = koinApp.koin.getOrNull<PeachDatabase>()
            val clearOnExit = database?.settingsQueries
                ?.getSetting("clear_session_on_exit")
                ?.executeAsOneOrNull()
                ?.toBooleanStrictOrNull() ?: true
            val privateMode = database?.settingsQueries
                ?.getSetting("private_mode")
                ?.executeAsOneOrNull()
                ?.toBooleanStrictOrNull() ?: false
            clearOnExit || privateMode
        } catch (e: Exception) {
            e.printStackTrace()
            true
        }

        if (shouldClearSession) {
            clearWebViewFilesPreInit(this)
        }
    }
}
