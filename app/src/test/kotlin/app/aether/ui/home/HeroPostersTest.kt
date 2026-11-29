package app.aether.ui.home

import app.aether.core.model.Artwork
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeroPostersTest {

    @Test
    fun `heroPostersForHome anchors first curated poster and interleaves deduplicated song posters`() {
        val curated = listOf(
            "https://example.com/starboy.jpg",
            "https://example.com/who-really-cares.jpg",
            "https://example.com/thriller.jpg",
        )
        val recent = listOf(
            Artwork.single("https://example.com/recent-1.jpg"),
            Artwork.None,
            Artwork.single("https://example.com/starboy.jpg"), // duplicate of curated[0]
        )
        val playlists = listOf(Artwork.single("https://example.com/playlist-1.jpg"))
        val feed = listOf(
            Artwork.single("https://example.com/feed-1.jpg"),
            Artwork.single("https://example.com/recent-1.jpg"), // duplicate
        )

        val posters = heroPostersForHome(recent, playlists, feed, curatedUrls = curated, limit = 10)
        val urls = posters.mapNotNull { it.url(1080) }

        assertEquals("https://example.com/starboy.jpg", urls.first())
        assertEquals(6, urls.size)
        assertEquals(urls.toSet().size, urls.size)
        assertTrue(urls.contains("https://example.com/recent-1.jpg"))
        assertTrue(urls.contains("https://example.com/playlist-1.jpg"))
        assertTrue(urls.contains("https://example.com/feed-1.jpg"))
    }

    @Test
    fun `default curated poster list includes verified multi-artist covers`() {
        assertEquals(20, HeroCuratedPosterUrls.size)
        assertTrue(HeroCuratedPosterUrls.all { it.startsWith("https://is1-ssl.mzstatic.com/") })
    }
}
