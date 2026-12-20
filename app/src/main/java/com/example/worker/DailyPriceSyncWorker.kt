package com.example.worker

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.CardRepository
import com.example.model.CardCategory
import com.example.model.ListingStatus
import com.example.network.ApiCredentialsConfig
import com.example.network.MarketPriceService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.util.concurrent.TimeUnit

private const val TAG = "DailyPriceSyncWorker"
private const val UNIQUE_WORK_NAME = "daily_card_price_sync"

class DailyPriceSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val currentUser = Firebase.auth.currentUser
        if (currentUser == null) {
            Log.d(TAG, "Skipping daily price sync: user not signed in.")
            return Result.success()
        }

        if (!ApiCredentialsConfig.isEbayConfigured() && !ApiCredentialsConfig.isTcgPlayerConfigured()) {
            Log.d(TAG, "Skipping daily price sync: marketplace API tokens not configured.")
            return Result.success()
        }

        val repository = CardRepository(applicationContext)
        val priceService = MarketPriceService()
        val cards = repository.getActiveCardsOnce(currentUser.uid)
            .filter { it.listingStatus != ListingStatus.SOLD.name }

        var syncedCount = 0
        for (card in cards) {
            val category = CardCategory.fromLabel(card.category)
            val query = "${card.characterOrPlayer} ${card.releaseYear} ${card.cardSet} ${card.cardNumber}".trim()
            val valuationResult = priceService.fetchLiveValuation(query, category)
            valuationResult.onSuccess { valuation ->
                repository.updateCardPriceAndListings(
                    card = card,
                    newValuation = valuation,
                )
                syncedCount++
            }
        }
        Log.d(TAG, "Daily price sync finished: updated $syncedCount of ${cards.size} cards.")
        return Result.success()
    }

    companion object {
        fun scheduleDaily(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<DailyPriceSyncWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
