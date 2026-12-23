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
import com.example.firebase.FirebaseBootstrap
import com.example.model.CardCategory
import com.example.model.ListingStatus
import com.example.network.ApiCredentialsConfig
import com.example.network.MarketPriceService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

private const val TAG = "DailyPriceSyncWorker"
private const val UNIQUE_WORK_NAME = "daily_card_price_sync"

class DailyPriceSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!FirebaseBootstrap.ensureInitialized(applicationContext)) {
            Log.w(TAG, "Skipping daily price sync: Firebase is not configured.")
            return Result.success()
        }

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
        val cards = try {
            repository.getActiveCardsOnce(currentUser.uid)
                .filter { it.listingStatus != ListingStatus.SOLD.name }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Daily price sync could not load inventory.", e)
            return Result.retry()
        }

        var syncedCount = 0
        var failedCount = 0
        for (card in cards) {
            try {
                val category = CardCategory.fromLabel(card.category)
                val query = "${card.characterOrPlayer} ${card.releaseYear} ${card.cardSet} ${card.cardNumber}".trim()
                val valuationResult = priceService.fetchLiveValuation(query, category, card.sportOrGame)
                valuationResult.fold(
                    onSuccess = { valuation ->
                        val update = repository.updateCardPriceAndListings(
                            card = card,
                            newValuation = valuation,
                        )
                        if (update.isSuccess) {
                            syncedCount++
                        } else {
                            failedCount++
                        }
                    },
                    onFailure = {
                        failedCount++
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failedCount++
                Log.w(TAG, "Daily price sync failed for card ${card.id}", e)
            }
        }
        Log.d(TAG, "Daily price sync finished: updated $syncedCount of ${cards.size} cards ($failedCount failed).")
        return if (syncedCount == 0 && failedCount > 0) Result.retry() else Result.success()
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
