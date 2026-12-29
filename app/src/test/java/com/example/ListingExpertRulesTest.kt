package com.example

import com.example.listing.ListingExpertInput
import com.example.listing.ListingExpertRules
import com.example.listing.RecommendedChannel
import com.example.model.BatchCardItem
import com.example.model.CardCategory
import com.example.model.CardCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListingExpertRulesTest {

    @Test
    fun buildOptimizedTitle_tcgFollowsStrictOrderAndDropsHype() {
        val input = ListingExpertInput(
            name = "Charizard RARE",
            cardSet = "Base Set",
            releaseYear = 1999,
            cardNumber = "4/102",
            category = CardCategory.TCG,
            sportOrGame = "Pokemon",
            condition = CardCondition.NEAR_MINT,
            rarity = "Holo Rare",
            edition = "1st Edition",
            estimatedPriceCents = 250_000L,
        )
        val title = ListingExpertRules.buildOptimizedTitle(input)
        assertTrue(title.length <= ListingExpertRules.MAX_TITLE_LENGTH)
        assertTrue(title.startsWith("Charizard 4/102 Base Set"))
        assertTrue(title.contains("NM"))
        assertFalse(title.contains("WOW"))
        assertTrue(ListingExpertRules.needsTitleCleanup("HOT L@@K Charizard 🔥 4/102"))
    }

    @Test
    fun buildOptimizedTitle_sportsCappedAt80CharsPreservesCoreTokens() {
        val input = ListingExpertInput(
            name = "Julio Rodriguez",
            cardSet = "Topps Chrome",
            releaseYear = 2023,
            cardNumber = "150",
            category = CardCategory.SPORTS,
            sportOrGame = "Baseball",
            condition = CardCondition.MINT,
            variantOrParallel = "Superfractor Gold Wave Refractor",
            team = "Seattle Mariners",
            isRookieOrAuto = true,
            gradingCompany = "PSA",
            gradeScore = "10",
            estimatedPriceCents = 100_000L,
        )
        val title = ListingExpertRules.buildOptimizedTitle(input)
        assertTrue("Expected <=80 chars, got ${title.length}: $title", title.length <= 80)
        assertTrue(title.contains("Julio Rodriguez"))
        assertTrue(title.contains("#150"))
        assertTrue(title.contains("Topps Chrome"))
        assertTrue(title.contains("PSA 10"))
    }

    @Test
    fun recommendPlatform_routesGradedModernRawAndSportsCorrectly() {
        val gradedLow = ListingExpertInput(
            name = "Pikachu", cardSet = "Base Set", releaseYear = 1999, cardNumber = "58/102",
            category = CardCategory.TCG, sportOrGame = "Pokemon", condition = CardCondition.MINT,
            gradingCompany = "PSA", gradeScore = "9", estimatedPriceCents = 3_000L,
        )
        assertEquals(RecommendedChannel.EBAY, ListingExpertRules.recommendPlatform(gradedLow).channel)

        val modernLowTcg = gradedLow.copy(
            releaseYear = 2025, gradingCompany = "Raw", gradeScore = "", estimatedPriceCents = 2_400L,
        )
        assertEquals(RecommendedChannel.TCGPLAYER, ListingExpertRules.recommendPlatform(modernLowTcg).channel)

        val midTcg = modernLowTcg.copy(estimatedPriceCents = 9_500L)
        assertEquals(RecommendedChannel.BOTH, ListingExpertRules.recommendPlatform(midTcg).channel)

        val highRaw = modernLowTcg.copy(estimatedPriceCents = 22_000L)
        assertEquals(RecommendedChannel.EBAY, ListingExpertRules.recommendPlatform(highRaw).channel)

        val lowSports = modernLowTcg.copy(category = CardCategory.SPORTS, sportOrGame = "Baseball")
        assertEquals(RecommendedChannel.SHOPIFY, ListingExpertRules.recommendPlatform(lowSports).channel)
    }

    @Test
    fun conditionNote_neverReinterpretsGradedSlab() {
        val graded = ListingExpertInput(
            name = "Mahomes", cardSet = "Prizm", releaseYear = 2017, cardNumber = "269",
            category = CardCategory.SPORTS, sportOrGame = "Football", condition = CardCondition.MINT,
            gradingCompany = "PSA", gradeScore = "10", certNumber = "12345678",
        )
        val note = ListingExpertRules.conditionNote(graded)
        assertTrue(note.contains("PSA 10"))
        assertTrue(note.contains("12345678"))
    }

    @Test
    fun findMissingCriticalFields_flagsIncompleteAndLowConfidence() {
        val incomplete = ListingExpertInput(
            name = "Unknown Card",
            cardSet = "",
            releaseYear = null,
            cardNumber = "",
            category = CardCategory.TCG,
            sportOrGame = "Pokemon",
            condition = CardCondition.NEAR_MINT,
            gradingCompany = "PSA",
            gradeScore = "",
            estimatedPriceCents = 0L,
            priceConfidence = "Low",
        )
        val missing = ListingExpertRules.findMissingCriticalFields(incomplete)
        assertTrue(missing.contains("Card Name / Player"))
        assertTrue(missing.contains("Set"))
        assertTrue(missing.contains("Card Number"))
        assertTrue(missing.contains("Year"))
        assertTrue(missing.contains("Grade Score"))
        assertTrue(missing.contains("Price"))
        assertTrue(missing.contains("Low Price Confidence"))
    }

    @Test
    fun buildBulkReviewJson_outputsValidReportFields() {
        val item = BatchCardItem(
            id = "b1",
            sourceUriString = "file:///tmp/charizard_front.jpg",
            characterOrPlayer = "Charizard",
            cardSet = "Base Set",
            releaseYear = "1999",
            cardNumber = "4/102",
            askingPriceDollars = "180.00",
            priceConfidence = "High",
        )
        val json = ListingExpertRules.buildBulkReviewJson(listOf(item))
        assertTrue(json.contains("\"file\": \"charizard_front.jpg\""))
        assertTrue(json.contains("\"route\": \"ebay\""))
        assertTrue(json.contains("\"player\": \"Charizard\""))
    }
}
