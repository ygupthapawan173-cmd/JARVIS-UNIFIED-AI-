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
}
