package com.example.firebase

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "FirebaseBootstrap"

/**
 * Initializes Firebase when google-services resources are present and reports a clear
 * unavailable state when CI/dev builds omit app/google-services.json.
 */
object FirebaseBootstrap {
    fun ensureInitialized(context: Context): Boolean {
        return try {
            val appContext = context.applicationContext
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            FirebaseApp.getApps(appContext).isNotEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "Firebase is unavailable. Place a real app/google-services.json and rebuild.", e)
            false
        }
    }

    fun isReady(context: Context): Boolean =
        try {
            FirebaseApp.getApps(context.applicationContext).isNotEmpty()
        } catch (_: Exception) {
            false
        }

    @SuppressLint("DiscouragedApi")
    fun googleWebClientId(context: Context): String? {
        val resId = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName,
        )
        if (resId == 0) return null
        return runCatching { context.getString(resId).trim() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }
}
