package com.example

import com.example.data.CrossListingWriteEntry
import com.example.model.AiCardAnalysis
import com.example.model.BatchItemStage
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.MarketValuationResult
import com.example.model.MarketplacePlatform
import com.example.model.TradingCard
import com.example.network.CrossListOutcome
import com.example.ui.batch.BatchAiPipeline
import com.example.ui.batch.BatchImagePipeline
import com.example.ui.batch.BatchInventoryGateway
import com.example.ui.batch.BatchPricePipeline
import com.example.ui.batch.BatchUploadCoordinator
import com.example.ui.batch.StagedStudioImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class BatchUploadCoordinatorTest {

    private class FakeImagePipeline(
        private val delayMs: Long = 0L,
        private val onProcess: suspend (String, Float) -> Result<StagedStudioImage> = { uri, _ ->
            Result.success(StagedStudioImage(localPath = "/tmp/studio_${uri.hashCode()}.png", thumbnailBase64 = "thumb"))
        },
    ) : BatchImagePipeline {
        val callCount = AtomicInteger(0)
        val inFlight = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)
        val cancelled = AtomicBoolean(false)

        override suspend fun processToStudioWhite(
            sourceUriString: String,
            paddingFraction: Float,
        ): Result<StagedStudioImage> {
            callCount.incrementAndGet()
            val active = inFlight.incrementAndGet()
            maxObservedConcurrency.accumulateAndGet(active, ::maxOf)
            return try {
                if (delayMs > 0L) delay(delayMs)
                onProcess(sourceUriString, paddingFraction)
            } catch (e: CancellationException) {
                cancelled.set(true)
                throw e
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    private class FakeAiPipeline(
        private val delayMs: Long = 0L,
        private val onIdentify: suspend (String) -> Result<AiCardAnalysis> = { path ->
            Result.success(sampleAnalysis(name = "Pikachu", category = CardCategory.TCG, set = "Jungle"))
        },
    ) : BatchAiPipeline {
        val callCount = AtomicInteger(0)
        val inFlight = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        override suspend fun identifyStudioCard(
            localStudioPath: String,
            thumbnailBase64: String,
            backLocalStudioPath: String,
            backThumbnailBase64: String,
        ): Result<AiCardAnalysis> {
            callCount.incrementAndGet()
            val active = inFlight.incrementAndGet()
            maxObservedConcurrency.accumulateAndGet(active, ::maxOf)
            return try {
                if (delayMs > 0L) delay(delayMs)
                onIdentify(localStudioPath)
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    private class FakePricePipeline(
        private val credentialsConfigured: Boolean = false,
        private val medianCents: Long = 4950L,
    ) : BatchPricePipeline {
        val callCount = AtomicInteger(0)

        override fun hasLivePricingCredentials(): Boolean = credentialsConfigured

        override suspend fun fetchLiveValuation(
            query: String,
            category: CardCategory,
            sportOrGame: String,
        ): Result<MarketValuationResult> {
            callCount.incrementAndGet()
            return Result.success(
                MarketValuationResult(
                    medianPriceCents = medianCents,
                    ebayMedianCents = medianCents,
                    tcgPlayerMedianCents = if (category == CardCategory.TCG) medianCents else 0L,
                    ebaySalesCents = listOf(medianCents),
                    tcgPlayerSalesCents = emptyList(),
                    sourceLabel = "LIVE_API",
                    statusMessage = "Synced comps",
                )
            )
        }
    }

    private class FakeInventoryGateway(
        private val failSave: Boolean = false,
        private val failMercari: Boolean = false,
        private val saveDelayMs: Long = 0L,
    ) : BatchInventoryGateway {
        private val idSeq = AtomicInteger(1)
        val savedCards = CopyOnWriteArrayList<TradingCard>()
        val directCrossListCalls = CopyOnWriteArrayList<Pair<String, List<MarketplacePlatform>>>()
        val recordedListings = CopyOnWriteArrayList<Triple<String, String, String>>()
        val batchCallCount = AtomicInteger(0)

        override suspend fun addCard(
            card: TradingCard,
            initialValuation: MarketValuationResult?,
        ): Result<String> {
            if (saveDelayMs > 0L) delay(saveDelayMs)
            if (failSave) return Result.failure(IllegalStateException("Firestore unavailable"))
            val id = "card-${idSeq.getAndIncrement()}"
            savedCards.add(card.copy(id = id))
            return Result.success(id)
        }

        override suspend fun crossListDirect(
            card: TradingCard,
            platforms: List<MarketplacePlatform>,
        ): List<CrossListOutcome> {
            directCrossListCalls.add(card.title to platforms)
            return platforms.map { platform ->
                if (failMercari && platform == MarketplacePlatform.MERCARI) {
                    CrossListOutcome(
                        platform = platform,
                        success = false,
                        status = "ERROR",
                        message = "Mercari token missing",
                    )
                } else {
                    CrossListOutcome(
                        platform = platform,
                        success = true,
                        status = "SYNCED",
                        externalListingId = "${platform.code}-${card.id}",
                        externalUrl = "https://example.com/${platform.code}/${card.id}",
                    )
                }
            }
        }

        override suspend fun recordCrossListing(
            card: TradingCard,
            platformCode: String,
            status: String,
            externalListingId: String,
            externalUrl: String,
        ): Result<Unit> {
            recordedListings.add(Triple(card.id, platformCode, status))
            return Result.success(Unit)
        }

        override suspend fun recordCrossListingsBatch(
            card: TradingCard,
            entries: List<CrossListingWriteEntry>,
        ): Result<Unit> {
            batchCallCount.incrementAndGet()
            entries.forEach { entry ->
                recordedListings.add(Triple(card.id, entry.platformCode, entry.status))
            }
            return Result.success(Unit)
        }
    }

    @Test
    fun `enqueued photos process in parallel respecting concurrency limits`() = runTest {
        val imagePipeline = FakeImagePipeline(delayMs = 100L)
        val aiPipeline = FakeAiPipeline(delayMs = 150L)
        val pricePipeline = FakePricePipeline(credentialsConfigured = false)
        val gateway = FakeInventoryGateway()

        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = imagePipeline,
            aiPipeline = aiPipeline,
            pricePipeline = pricePipeline,
            inventoryGateway = gateway,
            imageConcurrency = 2,
            aiConcurrency = 3,
        )

        val uris = (1..6).map { "file:///cache/card_$it.jpg" }
        coordinator.enqueuePhotos(uris)
        advanceUntilIdle()

        val state = coordinator.uiState.value
        assertEquals(6, state.totalCount)
        assertEquals(6, state.readyCount)
        assertEquals(6, state.selectedReadyCount)
        assertEquals(0, pricePipeline.callCount.get())
        assertEquals(2, imagePipeline.maxObservedConcurrency.get())
        assertTrue(aiPipeline.maxObservedConcurrency.get() in 2..3)
        assertTrue(state.items.all { it.aiCompleted && it.isImageProcessed && it.isSelected })
    }

    @Test
    fun `live pricing populates asking price when credentials are configured`() = runTest {
        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = FakeImagePipeline(),
            aiPipeline = FakeAiPipeline(),
            pricePipeline = FakePricePipeline(credentialsConfigured = true, medianCents = 7250L),
            inventoryGateway = FakeInventoryGateway(),
        )

        coordinator.enqueuePhotos(listOf("file:///cache/one.jpg"))
        advanceUntilIdle()

        val item = coordinator.uiState.value.items.single()
        assertEquals(BatchItemStage.READY, item.stage)
        assertEquals("72.50", item.askingPriceDollars)
        assertEquals(7250L, item.parsedAskingCents())
    }

    @Test
    fun `retry after AI failure reuses studio image without reprocessing background`() = runTest {
        val imagePipeline = FakeImagePipeline()
        val attempts = AtomicInteger(0)
        val aiPipeline = FakeAiPipeline(onIdentify = {
            if (attempts.getAndIncrement() == 0) {
                Result.failure(IllegalStateException("Temporary network blip"))
            } else {
                Result.success(sampleAnalysis("Charizard", CardCategory.TCG, "Base Set"))
            }
        })

        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = imagePipeline,
            aiPipeline = aiPipeline,
            pricePipeline = FakePricePipeline(false),
            inventoryGateway = FakeInventoryGateway(),
        )

        coordinator.enqueuePhotos(listOf("file:///cache/char.jpg"))
        advanceUntilIdle()

        val failed = coordinator.uiState.value.items.single()
        assertEquals(BatchItemStage.FAILED, failed.stage)
        assertTrue(failed.isImageProcessed)
        assertFalse(failed.isSelected)
        assertEquals(1, imagePipeline.callCount.get())
        assertEquals(1, aiPipeline.callCount.get())

        coordinator.retryAllFailed()
        advanceUntilIdle()

        val recovered = coordinator.uiState.value.items.single()
        assertEquals(BatchItemStage.READY, recovered.stage)
        assertEquals("Charizard", recovered.characterOrPlayer)
        assertTrue(recovered.isSelected)
        assertEquals(1, imagePipeline.callCount.get())
        assertEquals(2, aiPipeline.callCount.get())
    }

    @Test
    fun `manual edit promotes failed item to ready and quick price respects overwrite flag`() = runTest {
        val aiPipeline = FakeAiPipeline(onIdentify = {
            Result.failure(IllegalStateException("Blurry image"))
        })
        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = FakeImagePipeline(),
            aiPipeline = aiPipeline,
            pricePipeline = FakePricePipeline(false),
            inventoryGateway = FakeInventoryGateway(),
        )

        coordinator.enqueuePhotos(listOf("file:///cache/a.jpg", "file:///cache/b.jpg"))
        advanceUntilIdle()

        val (first, second) = coordinator.uiState.value.items
        coordinator.updateEditingItem(first.id) {
            it.copy(characterOrPlayer = "Mewtwo", cardSet = "Base Set", askingPriceDollars = "15.00")
        }
        coordinator.updateEditingItem(second.id) {
            it.copy(characterOrPlayer = "Bulbasaur", cardSet = "Base Set")
        }

        assertEquals(2, coordinator.uiState.value.selectedReadyCount)

        coordinator.applyQuickPriceToSelected("3.50", overwriteExisting = false)
        assertEquals("15.00", coordinator.uiState.value.items[0].askingPriceDollars)
        assertEquals("3.50", coordinator.uiState.value.items[1].askingPriceDollars)

        coordinator.applyQuickPriceToSelected("5.00", overwriteExisting = true)
        assertTrue(coordinator.uiState.value.items.all { it.askingPriceDollars == "5.00" })
    }

    @Test
    fun `removing in-flight item cancels coroutine and notifies discard callback`() = runTest {
        val imagePipeline = FakeImagePipeline(delayMs = 5_000L)
        val discarded = mutableListOf<String>()
        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = imagePipeline,
            aiPipeline = FakeAiPipeline(),
            pricePipeline = FakePricePipeline(false),
            inventoryGateway = FakeInventoryGateway(),
            onSourceDiscarded = { discarded.add(it) },
        )

        coordinator.enqueuePhotos(listOf("file:///cache/slow.jpg"))
        runCurrent()

        val itemId = coordinator.uiState.value.items.single().id
        coordinator.removeItem(itemId)
        advanceUntilIdle()

        assertTrue(coordinator.uiState.value.items.isEmpty())
        assertTrue(imagePipeline.cancelled.get())
        assertEquals(listOf("file:///cache/slow.jpg"), discarded)
    }

    @Test
    fun `publish saves only selected cards skips TCGPlayer for sports and reports partial API failures`() = runTest {
        val aiPipeline = FakeAiPipeline(onIdentify = { path ->
            when {
                path.contains("sports".hashCode().toString()) ->
                    Result.success(sampleAnalysis("Michael Jordan", CardCategory.SPORTS, "Fleer"))
                else ->
                    Result.success(sampleAnalysis("Pikachu", CardCategory.TCG, "Jungle"))
            }
        })
        val gateway = FakeInventoryGateway(failMercari = true)
        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = FakeImagePipeline(),
            aiPipeline = aiPipeline,
            pricePipeline = FakePricePipeline(false),
            inventoryGateway = gateway,
        )

        coordinator.enqueuePhotos(listOf("tcg", "sports", "unselected"))
        advanceUntilIdle()

        // Deselect the third card
        val thirdId = coordinator.uiState.value.items[2].id
        coordinator.toggleItemSelected(thirdId)

        // Limit selected platforms to TCGPlayer, eBay, Mercari, and OfferUp (share)
        MarketplacePlatform.entries.forEach { platform ->
            val want = platform in setOf(
                MarketplacePlatform.TCGPLAYER,
                MarketplacePlatform.EBAY,
                MarketplacePlatform.MERCARI,
                MarketplacePlatform.OFFERUP,
            )
            val currentlySelected = platform.code in coordinator.uiState.value.selectedPlatforms
            if (want != currentlySelected) coordinator.togglePlatform(platform.code)
        }

        coordinator.publishSelected()
        advanceUntilIdle()

        assertEquals(2, gateway.savedCards.size)
        assertEquals(2, gateway.batchCallCount.get())
        val sportsCall = gateway.directCrossListCalls.first { it.first.contains("Jordan") }
        assertFalse(sportsCall.second.contains(MarketplacePlatform.TCGPLAYER))
        assertTrue(sportsCall.second.containsAll(listOf(MarketplacePlatform.EBAY, MarketplacePlatform.MERCARI)))

        val tcgCall = gateway.directCrossListCalls.first { it.first.contains("Pikachu") }
        assertTrue(tcgCall.second.contains(MarketplacePlatform.TCGPLAYER))

        val state = coordinator.uiState.value
        assertEquals(2, state.publishedCount)
        assertEquals(1, state.readyCount)
        assertEquals(BatchItemStage.READY, state.items[2].stage)
        // TCG: 2/3 synced (Mercari failed); Sports: 1/2 synced (Mercari failed) -> 3/5 total
        assertTrue(state.bannerMessage.orEmpty().contains("3/5"))
    }

    @Test
    fun `retry after save failure restores ready state without re-running image or AI`() = runTest {
        val imagePipeline = FakeImagePipeline()
        val aiPipeline = FakeAiPipeline()
        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = imagePipeline,
            aiPipeline = aiPipeline,
            pricePipeline = FakePricePipeline(false),
            inventoryGateway = FakeInventoryGateway(failSave = true),
        )

        coordinator.enqueuePhotos(listOf("file:///cache/card.jpg"))
        advanceUntilIdle()

        coordinator.publishSelected()
        advanceUntilIdle()

        val failed = coordinator.uiState.value.items.single()
        assertEquals(BatchItemStage.FAILED, failed.stage)
        assertTrue(failed.aiCompleted)

        coordinator.retryItem(failed.id)
        advanceUntilIdle()

        val restored = coordinator.uiState.value.items.single()
        assertEquals(BatchItemStage.READY, restored.stage)
        assertTrue(restored.isSelected)
        assertEquals(1, imagePipeline.callCount.get())
        assertEquals(1, aiPipeline.callCount.get())
    }

    @Test
    fun `clearing batch while publishing cancels cleanly without stale summary banner`() = runTest {
        val coordinator = BatchUploadCoordinator(
            scope = this,
            currentUserId = "user-1",
            imagePipeline = FakeImagePipeline(),
            aiPipeline = FakeAiPipeline(),
            pricePipeline = FakePricePipeline(false),
            inventoryGateway = FakeInventoryGateway(saveDelayMs = 2_000L),
        )

        coordinator.enqueuePhotos(listOf("file:///cache/one.jpg"))
        advanceUntilIdle()

        coordinator.publishSelected()
        runCurrent()
        assertTrue(coordinator.uiState.value.isPublishing)

        coordinator.clearAllItems()
        advanceUntilIdle()

        val state = coordinator.uiState.value
        assertTrue(state.items.isEmpty())
        assertFalse(state.isPublishing)
        assertNull(state.bannerMessage)
    }

    companion object {
        private fun sampleAnalysis(
            name: String,
            category: CardCategory,
            set: String,
        ) = AiCardAnalysis(
            characterOrPlayer = name,
            cardSet = set,
            releaseYear = 1999,
            cardNumber = "60/64",
            condition = CardCondition.MINT,
            category = category,
            sportOrGame = if (category == CardCategory.SPORTS) "Basketball" else "Pokemon",
            formattedDescription = "$name 1999 $set edition in Mint condition",
            tags = listOf(name.lowercase(), set.lowercase(), "1999"),
        )
    }
}
