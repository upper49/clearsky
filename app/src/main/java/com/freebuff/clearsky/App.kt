package com.freebuff.clearsky

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppState.init(this)
    }
}
