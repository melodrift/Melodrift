package app.aether.sources.apple

import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppleArtCacheTest {

    private fun fakeGenreJson(genre: String) =
        """{"results":[{"artistName":"Artist","primaryGenreName":"$genre"}]}"""

    @Test
    fun `disk cache evicts oldest entries past limit and clearCache removes everything`() = runTest {
        val dir = createTempDirectory("apple-art-cache").toFile()
        try {
            var calls = 0
            val art = AppleArt(
                http = ArtHttp {
                    calls++
                    fakeGenreJson("Electronic")
                },
                cacheDir = dir,
                maxDiskEntries = 2,
            )

            assertEquals("Electronic", art.genreOf("Artist One"))
            Thread.sleep(20)
            assertEquals("Electronic", art.genreOf("Artist Two"))
            Thread.sleep(20)
            assertEquals("Electronic", art.genreOf("Artist Three"))

            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            assertTrue(files.size <= 2, "Expected <= 2 files after pruning, found ${files.size}")

            art.clearCache()

            val afterClear = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            assertEquals(0, afterClear.size)

            // Subsequent lookup cannot hit cleared memory/disk cache; asks network again.
            val beforeCalls = calls
            assertEquals("Electronic", art.genreOf("Artist Three"))
            assertEquals(beforeCalls + 1, calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `expired cache files are dropped during prune`() = runTest {
        val dir = createTempDirectory("apple-art-expired").toFile()
        try {
            val expired = File(dir, "expired.json").apply {
                writeText("""{"at":0,"genre":"Pop"}""")
                setLastModified(1_000L)
            }
            val art = AppleArt(
                http = ArtHttp { fakeGenreJson("Ambient") },
                cacheDir = dir,
                maxDiskEntries = 10,
            )

            assertEquals("Ambient", art.genreOf("Fresh Artist"))
            assertTrue(!expired.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
