package com.example

import com.example.network.TcgPlayerCatalog
import org.junit.Assert.assertEquals
import org.junit.Test

class TcgPlayerCatalogTest {

    @Test
    fun `maps major tcgplayer games to catalog category ids`() {
        assertEquals(1, TcgPlayerCatalog.categoryIdFor("Magic: The Gathering"))
        assertEquals(1, TcgPlayerCatalog.categoryIdFor("MTG"))
        assertEquals(2, TcgPlayerCatalog.categoryIdFor("Yu-Gi-Oh!"))
        assertEquals(3, TcgPlayerCatalog.categoryIdFor("Pokemon"))
        assertEquals(71, TcgPlayerCatalog.categoryIdFor("Disney Lorcana"))
        assertEquals(68, TcgPlayerCatalog.categoryIdFor("One Piece"))
        assertEquals(3, TcgPlayerCatalog.categoryIdFor(""))
    }
}
