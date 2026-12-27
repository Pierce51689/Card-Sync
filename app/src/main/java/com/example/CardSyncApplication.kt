package com.example

import android.app.Application
import com.example.firebase.FirebaseBootstrap
import com.example.ui.batch.BatchPhotoStager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CardSyncApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        FirebaseBootstrap.ensureInitialized(this)
        appScope.launch {
            BatchPhotoStager.pruneStaleCache(this@CardSyncApplication)
        }
    }
}
