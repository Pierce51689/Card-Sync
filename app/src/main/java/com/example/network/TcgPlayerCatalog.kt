package com.example.network

/**
 * Maps CardSync sport/game labels onto TCGPlayer catalog category IDs.
 * Category 3 is Pokemon; Magic is 1 and Yu-Gi-Oh is 2.
 */
object TcgPlayerCatalog {
    fun categoryIdFor(sportOrGame: String?): Int {
        val key = sportOrGame.orEmpty().trim().lowercase()
        return when {
            key.contains("magic") || key == "mtg" -> 1
            key.contains("yu-gi") || key.contains("yugioh") || key.contains("yu gi") -> 2
            key.contains("pokemon") || key.contains("pokémon") -> 3
            key.contains("lorcana") -> 71
            key.contains("one piece") -> 68
            key.contains("digimon") -> 63
            key.contains("dragon ball") -> 27
            key.contains("star wars") && key.contains("unlimited") -> 79
            else -> 3
        }
    }
}
