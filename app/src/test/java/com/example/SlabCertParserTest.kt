package com.example

import com.example.vision.SlabCertParser
import com.example.vision.SlabGrader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SlabCertParserTest {

    @Test
    fun parsesPsaCertUrlAndPrefixedString() {
        val fromUrl = SlabCertParser.parse("https://www.psacard.com/cert/12345678/psa")
        assertNotNull(fromUrl)
        assertEquals(SlabGrader.PSA, fromUrl?.grader)
        assertEquals("12345678", fromUrl?.certNumber)
        assertEquals("https://www.psacard.com/cert/12345678", fromUrl?.verifyUrl)
        assertEquals("PSA-12345678", fromUrl?.suggestedSku)
        assertEquals(listOf("graded", "slab", "psa", "cert-12345678"), fromUrl?.suggestedTags)

        val fromNoScheme = SlabCertParser.parse("psacard.com/cert/87654321")
        assertEquals(SlabGrader.PSA, fromNoScheme?.grader)
        assertEquals("87654321", fromNoScheme?.certNumber)

        val fromPrefix = SlabCertParser.parse("PSA #55667788")
        assertEquals(SlabGrader.PSA, fromPrefix?.grader)
        assertEquals("55667788", fromPrefix?.certNumber)
    }

    @Test
    fun parsesBeckettBgsUrlAndPrefix() {
        val fromUrl = SlabCertParser.parse("https://www.beckett.com/grading/card-lookup?item_id=0012345678&item_type=BGS")
        assertNotNull(fromUrl)
        assertEquals(SlabGrader.BGS, fromUrl?.grader)
        assertEquals("0012345678", fromUrl?.certNumber)
        assertEquals("BGS-0012345678", fromUrl?.suggestedSku)
        assertEquals(
            "https://www.beckett.com/grading/card-lookup?item_id=0012345678&item_type=BGS",
            fromUrl?.verifyUrl,
        )

        val fromPrefix = SlabCertParser.parse("Beckett-99887766")
        assertEquals(SlabGrader.BGS, fromPrefix?.grader)
        assertEquals("99887766", fromPrefix?.certNumber)
    }

    @Test
    fun parsesCgcCardsAndComicsUrls() {
        val fromCards = SlabCertParser.parse("https://www.cgccards.com/certlookup/4123456001/")
        assertNotNull(fromCards)
        assertEquals(SlabGrader.CGC, fromCards?.grader)
        assertEquals("4123456001", fromCards?.certNumber)
        assertEquals("https://www.cgccards.com/certlookup/4123456001/", fromCards?.verifyUrl)

        val fromComics = SlabCertParser.parse("https://cgccomics.com/certlookup/1234567890")
        assertEquals(SlabGrader.CGC, fromComics?.grader)
        assertEquals("1234567890", fromComics?.certNumber)
    }

    @Test
    fun parsesSgcQueryAndPathUrls() {
        val fromQuery = SlabCertParser.parse("https://www.gosgc.com/cert-code-lookup?code=3456789")
        assertNotNull(fromQuery)
        assertEquals(SlabGrader.SGC, fromQuery?.grader)
        assertEquals("3456789", fromQuery?.certNumber)
        assertEquals("https://www.gosgc.com/cert-code-lookup?code=3456789", fromQuery?.verifyUrl)

        val fromPath = SlabCertParser.parse("https://gosgc.com/cert-code-lookup/9876543/")
        assertEquals(SlabGrader.SGC, fromPath?.grader)
        assertEquals("9876543", fromPath?.certNumber)
    }

    @Test
    fun rejectsDangerousSchemesAndUnknownUrls() {
        assertNull(SlabCertParser.parse("javascript:alert(1)"))
        assertNull(SlabCertParser.parse("file:///etc/passwd"))
        assertNull(SlabCertParser.parse("data:text/html,<h1>hi</h1>"))
        assertNull(SlabCertParser.parse("https://example.com/cert/12345678"))
        assertNull(SlabCertParser.parse("123"))
        assertNull(SlabCertParser.parse(""))
        // Bare digits without fallback grader should return null so we do not guess the grader.
        assertNull(SlabCertParser.parse("12345678"))
    }

    @Test
    fun manualEntryAcceptsBareDigitsAndOverridesWithUrlGrader() {
        val bare = SlabCertParser.fromManualEntry(SlabGrader.CGC, "42001234")
        assertNotNull(bare)
        assertEquals(SlabGrader.CGC, bare?.grader)
        assertEquals("42001234", bare?.certNumber)
        assertEquals("CGC-42001234", bare?.suggestedSku)

        val urlOverride = SlabCertParser.fromManualEntry(
            SlabGrader.PSA,
            "https://www.gosgc.com/cert-code-lookup?code=7654321",
        )
        assertEquals(SlabGrader.SGC, urlOverride?.grader)
        assertEquals("7654321", urlOverride?.certNumber)

        assertNull(SlabCertParser.fromManualEntry(SlabGrader.PSA, "abc"))
    }

    @Test
    fun mergeTagsDeduplicatesAndCapsAtFifteen() {
        val existing = "pokemon, graded, base set, holo"
        val merged = SlabCertParser.mergeTags(existing, listOf("graded", "slab", "psa", "cert-12345678"))
        assertEquals("pokemon, graded, base set, holo, slab, psa, cert-12345678", merged)

        val many = (1..20).joinToString(", ") { "tag$it" }
        val capped = SlabCertParser.mergeTags(many, listOf("psa", "slab"))
        assertEquals(15, capped.split(",").size)
    }
}
