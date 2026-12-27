package com.example.firebase

import android.util.Log
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

internal object AppCheckDebugProviderBridge {
    fun installDebugProvider(tag: String) {
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        Log.d(tag, "PlayIntegrityAppCheckProviderFactory installed.")
    }
}
