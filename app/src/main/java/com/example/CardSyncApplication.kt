package com.example

import android.app.Application
import com.example.firebase.FirebaseBootstrap

class CardSyncApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseBootstrap.ensureInitialized(this)
    }
}
