package com.bliss.blisschat

import android.app.Application
import com.bliss.blisschat.data.FirebaseConfig
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class BlissApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // remember why the app crashed, so that the next start can show the reason
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                java.io.File(filesDir, "last_crash.txt").writeText(
                    "blisschat ${BuildConfig.VERSION_NAME}\n" + android.util.Log.getStackTraceString(e).take(6000)
                )
            }
            previous?.uncaughtException(t, e)
        }
        FirebaseConfig.init(this)
        container = AppContainer(this)
        // "Remember me" unchecked: sign out when the app is started from scratch
        runBlocking(Dispatchers.IO) {
            if (!container.settings.settings.first().rememberMe) FirebaseAuth.getInstance().signOut()
        }
    }
}
