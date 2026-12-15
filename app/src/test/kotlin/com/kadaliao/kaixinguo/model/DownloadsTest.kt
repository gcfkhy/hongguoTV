package com.kadaliao.kaixinguo.model

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsTest {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private fun episode() = SavedEpisode("123", "测试剧集", "", 12, "456", 3, bytes = 100)

    @Test fun encryptedCacheSupportsRangeReads() {
        val source = ByteArray(ChunkReader.BLOCK * 2 + 37) { (it * 73).toByte() }
        val f = File(tempDir(), "video")
        ChunkReader.write(f, key, "123", source.size.toLong(), source.inputStream()::read) {}
        assertEquals(ChunkReader.diskSize(source.size.toLong()), f.length())
        ChunkReader(RandomAccessFile(f, "r"), key, "123", source.size.toLong()).use { reader ->
            val dst = ByteArray(1024)
            for (at in listOf(0, 143, ChunkReader.BLOCK - 1, ChunkReader.BLOCK + 13, source.size - 4, 8)) {
                val n = reader.read(at.toLong(), dst, 0, dst.size)
                assertTrue(n > 0)
                assertArrayEquals(source.copyOfRange(at, at+n), dst.copyOf(n))
            }
            assertEquals(-1, reader.read(source.size.toLong(), dst, 0, dst.size))
        }
    }

    @Test fun damagedOrSwappedBlocksFailClosed() {
        val f = File(tempDir(), "media")
        ChunkReader.write(f, key, "abc", 100, ByteArray(100).inputStream()::read) {}
        for (id in listOf("xyz", "abc")) {
            if (id == "abc") RandomAccessFile(f, "rw").use { val b = it.read(); it.seek(0); it.write(b xor 1) }
            ChunkReader(RandomAccessFile(f, "r"), key, id, 100).use {
                assertTrue(runCatching { it.read(0, ByteArray(5), 0, 5) }.isFailure)
            }
        }
    }

    @Test fun shortDownloadNeverBecomesPlayable() {
        val f = File(tempDir(), "video")
        assertTrue(runCatching { ChunkReader.write(f, key, "abc", 12, ByteArray(7).inputStream()::read) {} }.isFailure)
        assertEquals(0L, f.length())
    }

    @Test fun offlineColdStartNeedsNoCatalogAndPreservesEpisodeNumber() = runTest {
        val dir = tempDir()
        val save = File(dir,"data/offline").apply { mkdirs() }
        val e = episode()
        File(save,e.id + ".json").writeText(e.encode())
        File(save,e.id + ".bin").writeBytes(ByteArray(128))
        val video = FakeVideo()
        val catalog = FakeCatalog()
        val model = testModel(backgroundScope, catalog, video, dir = dir)
        assertEquals(e, model.downloads.completed.single())
        model.player.playSaved(e)
        runCurrent()
        assertTrue(model.player.offline)
        assertEquals(e.uri, video.loaded?.uri)
        assertEquals(3, model.player.number)
        assertEquals(12, model.history.get("123")?.total)
        assertTrue(catalog.calls.isEmpty())
        assertFalse(model.library.snapshot().encode().contains(e.id))
        assertFalse(model.player.hasNext)
    }

    @Test fun expiryAndMissingFilesAreRejected() {
        val e = episode().copy(until = 1)
        assertTrue(e.expired)
        assertTrue(offlinePage(listOf(e), e).episodes.isEmpty())
        val dir = tempDir()
        File(dir,e.id+".json").writeText(e.encode())
        assertTrue(runCatching { SavedEpisode.read(dir, e.id) }.isFailure)
        assertTrue(runCatching { SavedEpisode.read(dir, "../invalid") }.isFailure)
    }
}
