package dev.verdant.launcher

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.verdant.core.net.Http

@HiltAndroidApp
class VerdantApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Http.userAgent = "${BuildConfig.APP_IDENTIFIER}/${BuildConfig.VERSION_NAME}"
    }
}
