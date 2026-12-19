package com.jarvis.assistant.data.memory

import org.junit.Assert.*
import org.junit.Test

class FavoriteSongPolicyTest {
    @Test fun unknownFavoritesAreNotFabricated() {
        assertNull(FavoriteSongPolicy.knownFavorite("  "))
        assertNull(FavoriteSongPolicy.resolvePlayback("my favorite song", ""))
        assertNull(FavoriteSongPolicy.resolvePlayback("నా ఇష్టమైన పాట", ""))
        assertTrue(FavoriteSongPolicy.promptInstructions("").contains("No favorite song is saved"))
        assertFalse(FavoriteSongPolicy.promptInstructions("").contains("Tadipaar"))
    }

    @Test fun savedFavoriteAndExplicitSongRemainDistinct() {
        assertEquals("My Saved Title", FavoriteSongPolicy.resolvePlayback(" MY favourite song ", " My Saved Title "))
        assertEquals("తెలుగు పాట", FavoriteSongPolicy.resolvePlayback("తెలుగు పాట", "Other title"))
        assertTrue(FavoriteSongPolicy.promptInstructions("My Saved Title").contains("My Saved Title"))
    }

    @Test fun genericMusicIsARecommendationNotAFavorite() {
        assertEquals("Trending music", FavoriteSongPolicy.resolvePlayback("song", ""))
        assertEquals("My Saved Title", FavoriteSongPolicy.resolvePlayback("music", "My Saved Title"))
        assertFalse(FavoriteSongPolicy.shouldRecordRequest("my favorite song"))
        assertFalse(FavoriteSongPolicy.shouldRecordRequest("Trending music"))
        assertTrue(FavoriteSongPolicy.shouldRecordRequest("Actual song title"))
    }
    @Test fun favoriteAppNeedsAnExplicitDeclaration() {
        assertNull(FavoriteSongPolicy.declaredFavoriteApp("I use Maps"))
        assertNull(FavoriteSongPolicy.declaredFavoriteApp("My favorite app is not Maps"))
        assertNull(FavoriteSongPolicy.declaredFavoriteApp("My favorite app is Maps?"))
        assertEquals("Maps", FavoriteSongPolicy.declaredFavoriteApp("My favorite app is Maps."))
        assertEquals("మ్యాప్స్", FavoriteSongPolicy.declaredFavoriteApp("నా ఇష్టమైన యాప్ మ్యాప్స్"))
    }
    @Test fun songPreferenceRequiresExplicitAffirmativeDeclaration() {
        assertEquals("Naatu Naatu", FavoriteSongPolicy.declaredFavoriteSong("My favorite song is Naatu Naatu."))
        assertEquals("99 Luftballons", FavoriteSongPolicy.declaredFavoriteSong("My favourite song is 99 Luftballons!"))
        assertEquals("నాటు నాటు", FavoriteSongPolicy.declaredFavoriteSong("నా ఇష్టమైన పాట నాటు నాటు"))
        assertEquals("సమజవరగమన", FavoriteSongPolicy.declaredFavoriteSong("నా ఫేవరెట్ సాంగ్ సమజవరగమన"))
        assertEquals("Tum Hi Ho", FavoriteSongPolicy.declaredFavoriteSong("mera favorite gana hai Tum Hi Ho"))
        assertEquals("Kal Ho Naa Ho", FavoriteSongPolicy.declaredFavoriteSong("mera pasandida gana hai Kal Ho Naa Ho"))
        assertEquals("R&B / jazz", FavoriteSongPolicy.declaredFavoriteSong("My favorite song is R&B / jazz"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("My favorite song is not Naatu Naatu"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("What is my favorite song?"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("My favorite song is Naatu Naatu?"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("play my favorite song"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("I love the song Naatu Naatu"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("My favorite song is unknown"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("నా ఇష్టమైన పాట లేదు"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("నా ఇష్టమైన పాట నాటు నాటు కాదు"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("My favorite song is ..."))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("mera pasandida gana hai"))
        assertNull(FavoriteSongPolicy.declaredFavoriteSong("My favorite song is " + "x".repeat(201)))
    }
}
