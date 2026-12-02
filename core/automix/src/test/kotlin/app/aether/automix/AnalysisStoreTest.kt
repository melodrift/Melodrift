package app.aether.automix

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalysisStoreTest {

    private fun sampleAnalysis(id: String) = TrackAnalysis(
        status = TrackAnalysis.STATUS_READY,
        trackId = id,
        duration = 180.0,
        bpm = 120.0,
        beatInterval = 0.5,
        beatConfidence = 0.9,
        firstBeat = 0.25,
        downbeats = listOf(0.25, 2.25),
        key = "Am",
        keyConfidence = 0.8,
        introEndTime = 8.0,
        outroStartTime = 170.0,
        contentEndTime = 179.0,
        mixInTime = 8.0,
        mixOutTime = 170.0,
    )

    @Test
    fun `max entries is bounded at 400 and oldest files are pruned`() {
        assertEquals(400, AnalysisStore.MAX_ENTRIES)
        val root = createTempDirectory("analysis-store-prune").toFile()
        try {
            val storeDir = File(root, AnalysisStore.DIRECTORY).apply { mkdirs() }
            val oldest = File(storeDir, "oldest_1.json").apply {
                writeText("{}")
                setLastModified(1_000L)
            }
            for (i in 2..AnalysisStore.MAX_ENTRIES) {
                File(storeDir, "existing_$i.json").apply {
                    writeText("{}")
                    setLastModified(100_000L + i)
                }
            }
            val store = AnalysisStore { root }
            store.save("fresh-track", sampleAnalysis("fresh-track"))

            val remaining = storeDir.listFiles().orEmpty()
            assertEquals(AnalysisStore.MAX_ENTRIES, remaining.size)
            assertTrue(!oldest.exists())
            assertNotNull(store.load("fresh-track"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `clear wipes persisted files and resets negative lookup cache`() {
        val root = createTempDirectory("analysis-store-clear").toFile()
        try {
            val store = AnalysisStore { root }
            assertNull(store.load("track-1"))
            store.save("track-1", sampleAnalysis("track-1"))
            assertNotNull(store.load("track-1"))

            store.clear()

            assertNull(store.load("track-1"))
            assertTrue(File(root, AnalysisStore.DIRECTORY).listFiles().orEmpty().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
