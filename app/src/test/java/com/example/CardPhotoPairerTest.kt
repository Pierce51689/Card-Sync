package com.example

import com.example.listing.CardPhotoPairer
import com.example.listing.NamedPhotoRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardPhotoPairerTest {

    @Test
    fun pairByDisplayName_matchesUnderscoreFrontAndBack() {
        val pairs = CardPhotoPairer.pairByDisplayName(
            listOf(
                NamedPhotoRef("file:///tmp/1.jpg", "charizard_front.jpg"),
                NamedPhotoRef("file:///tmp/2.jpg", "charizard_back.jpg"),
            )
        )

        assertEquals(1, pairs.size)
        assertTrue(pairs[0].hasBack)
        assertEquals("file:///tmp/1.jpg", pairs[0].frontUriString)
        assertEquals("charizard_front.jpg", pairs[0].frontDisplayName)
        assertEquals("file:///tmp/2.jpg", pairs[0].backUriString)
        assertEquals("charizard_back.jpg", pairs[0].backDisplayName)
    }

    @Test
    fun pairByDisplayName_matchesHyphenSpaceAndShortSuffixesCaseInsensitive() {
        val pairs = CardPhotoPairer.pairByDisplayName(
            listOf(
                NamedPhotoRef("file:///a1.png", "Pikachu-Front.PNG"),
                NamedPhotoRef("file:///a2.png", "pikachu-back.png"),
                NamedPhotoRef("file:///b1.jpg", "Mewtwo Front.jpg"),
                NamedPhotoRef("file:///b2.jpg", "mewtwo back.jpg"),
                NamedPhotoRef("file:///c1.webp", "card001_F.webp"),
                NamedPhotoRef("file:///c2.webp", "card001_b.webp"),
            )
        )

        assertEquals(3, pairs.size)
        assertTrue(pairs.all { it.hasBack })
        assertEquals("file:///a2.png", pairs[0].backUriString)
        assertEquals("file:///b2.jpg", pairs[1].backUriString)
        assertEquals("file:///c2.webp", pairs[2].backUriString)
    }

    @Test
    fun pairByDisplayName_handlesBackBeforeFrontOrdering() {
        val pairs = CardPhotoPairer.pairByDisplayName(
            listOf(
                NamedPhotoRef("file:///back.jpg", "luka_back.jpg"),
                NamedPhotoRef("file:///front.jpg", "luka_front.jpg"),
            )
        )

        assertEquals(1, pairs.size)
        assertTrue(pairs[0].hasBack)
        assertEquals("file:///front.jpg", pairs[0].frontUriString)
        assertEquals("file:///back.jpg", pairs[0].backUriString)
    }

    @Test
    fun pairByDisplayName_preservesOrphanBackAndUnpairedFront() {
        val pairs = CardPhotoPairer.pairByDisplayName(
            listOf(
                NamedPhotoRef("file:///orphan_back.jpg", "mystery_back.jpg"),
                NamedPhotoRef("file:///solo_front.jpg", "solo_front.jpg"),
                NamedPhotoRef("file:///plain.jpg", "IMG_4021.jpg"),
            )
        )

        assertEquals(3, pairs.size)
        assertFalse(pairs[0].hasBack)
        assertEquals("file:///orphan_back.jpg", pairs[0].frontUriString)
        assertFalse(pairs[1].hasBack)
        assertEquals("file:///solo_front.jpg", pairs[1].frontUriString)
        assertFalse(pairs[2].hasBack)
        assertEquals("file:///plain.jpg", pairs[2].frontUriString)
    }

    @Test
    fun pairByDisplayName_skipsBlankUrisAndEmptyInput() {
        assertTrue(CardPhotoPairer.pairByDisplayName(emptyList()).isEmpty())

        val pairs = CardPhotoPairer.pairByDisplayName(
            listOf(
                NamedPhotoRef("", "blank_front.jpg"),
                NamedPhotoRef("file:///real.jpg", "real_front.jpg"),
            )
        )

        assertEquals(1, pairs.size)
        assertEquals("file:///real.jpg", pairs[0].frontUriString)
        assertFalse(pairs[0].hasBack)
    }
}
