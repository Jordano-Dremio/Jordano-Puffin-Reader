package com.github.jordanodremio.jordanopuffinreader.puffin

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Tests using a large .puffin file with 3 deletion vectors and ~144K total deleted rows.
 *
 * Resource: test-large-deletion-vectors.puffin
 *
 * Blob layout:
 *   [0] offset=4      length=53724  cardinality=44644  → 2_8_0.parquet
 *   [1] offset=53728  length=53232  cardinality=49203  → 2_5_0.parquet
 *   [2] offset=106960 length=50858  cardinality=50178  → 2_1_0.parquet
 */
class LargeDeletionVectorTest {

    private lateinit var reader: PuffinFileReader
    private lateinit var metadata: PuffinFileMetadata
    private val decoder = DeletionVectorDecoder()

    private fun getTestFile(): File {
        val url = javaClass.classLoader.getResource("test-large-deletion-vectors.puffin")
            ?: throw IllegalStateException("Large test puffin file not found in resources")
        return File(url.toURI())
    }

    @Before
    fun setUp() {
        reader = PuffinFileReader(getTestFile())
        metadata = reader.read()
    }

    // ── File-level metadata ─────────────────────────────────────────────

    @Test
    fun `should parse file without error`() {
        assertNotNull(metadata)
    }

    @Test
    fun `should contain exactly 3 blobs`() {
        assertEquals(3, metadata.blobs.size)
    }

    @Test
    fun `all blobs should be deletion-vector-v1`() {
        assertTrue(metadata.blobs.all { it.type == "deletion-vector-v1" })
    }

    @Test
    fun `created-by should reference Apache Iceberg`() {
        val createdBy = metadata.properties["created-by"]
        assertNotNull(createdBy)
        assertTrue(createdBy!!.contains("Apache Iceberg"))
    }

    // ── Blob-level metadata ─────────────────────────────────────────────

    @Test
    fun `blob 0 should have offset 4 and length 53724`() {
        val blob = metadata.blobs[0]
        assertEquals(4L, blob.offset)
        assertEquals(53724L, blob.length)
    }

    @Test
    fun `blob 1 should have offset 53728 and length 53232`() {
        val blob = metadata.blobs[1]
        assertEquals(53728L, blob.offset)
        assertEquals(53232L, blob.length)
    }

    @Test
    fun `blob 2 should have offset 106960 and length 50858`() {
        val blob = metadata.blobs[2]
        assertEquals(106960L, blob.offset)
        assertEquals(50858L, blob.length)
    }

    @Test
    fun `blob offsets should be contiguous`() {
        for (i in 0 until metadata.blobs.size - 1) {
            val current = metadata.blobs[i]
            val next = metadata.blobs[i + 1]
            assertEquals(current.offset + current.length, next.offset)
        }
    }

    @Test
    fun `blob 0 cardinality should be 44644`() {
        assertEquals("44644", metadata.blobs[0].properties["cardinality"])
    }

    @Test
    fun `blob 1 cardinality should be 49203`() {
        assertEquals("49203", metadata.blobs[1].properties["cardinality"])
    }

    @Test
    fun `blob 2 cardinality should be 50178`() {
        assertEquals("50178", metadata.blobs[2].properties["cardinality"])
    }

    @Test
    fun `blob 0 should reference 2_8_0 parquet`() {
        assertTrue(metadata.blobs[0].properties["referenced-data-file"]!!.endsWith("2_8_0.parquet"))
    }

    @Test
    fun `blob 1 should reference 2_5_0 parquet`() {
        assertTrue(metadata.blobs[1].properties["referenced-data-file"]!!.endsWith("2_5_0.parquet"))
    }

    @Test
    fun `blob 2 should reference 2_1_0 parquet`() {
        assertTrue(metadata.blobs[2].properties["referenced-data-file"]!!.endsWith("2_1_0.parquet"))
    }

    @Test
    fun `all blobs should have no compression codec`() {
        assertTrue(metadata.blobs.all { it.compressionCodec == null })
    }

    // ── Decoding blob 0 (44644 deleted rows) ────────────────────────────

    @Test
    fun `blob 0 should decode to exactly 44644 positions`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[0]))
        assertEquals(44644, positions.size)
    }

    @Test
    fun `blob 0 decoded positions should be sorted ascending`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[0]))
        assertEquals(positions, positions.sorted())
    }

    @Test
    fun `blob 0 decoded positions should have no duplicates`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[0]))
        assertEquals(positions.size, positions.toSet().size)
    }

    @Test
    fun `blob 0 all positions should be non-negative`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[0]))
        assertTrue(positions.all { it >= 0L })
    }

    // ── Decoding blob 1 (49203 deleted rows) ────────────────────────────

    @Test
    fun `blob 1 should decode to exactly 49203 positions`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[1]))
        assertEquals(49203, positions.size)
    }

    @Test
    fun `blob 1 decoded positions should be sorted and unique`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[1]))
        assertEquals(positions, positions.sorted())
        assertEquals(positions.size, positions.toSet().size)
    }

    // ── Decoding blob 2 (50178 deleted rows) ────────────────────────────

    @Test
    fun `blob 2 should decode to exactly 50178 positions`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[2]))
        assertEquals(50178, positions.size)
    }

    @Test
    fun `blob 2 decoded positions should be sorted and unique`() {
        val positions = decoder.decode(reader.readBlobData(metadata.blobs[2]))
        assertEquals(positions, positions.sorted())
        assertEquals(positions.size, positions.toSet().size)
    }

    // ── Cross-blob / aggregate tests ────────────────────────────────────

    @Test
    fun `total decoded positions across all blobs should be 144025`() {
        var total = 0
        for (blob in metadata.blobs) {
            total += decoder.decode(reader.readBlobData(blob)).size
        }
        assertEquals(44644 + 49203 + 50178, total)
    }

    @Test
    fun `each blob should reference a distinct data file`() {
        val files = metadata.blobs.map { it.properties["referenced-data-file"] }.toSet()
        assertEquals(3, files.size)
    }

    @Test
    fun `decoded positions from different blobs should be independent`() {
        // Each blob's positions are for a different parquet file, so they can overlap
        // But within a single blob there should be no duplicates
        for (blob in metadata.blobs) {
            val positions = decoder.decode(reader.readBlobData(blob))
            assertEquals(
                "Blob for ${blob.properties["referenced-data-file"]} has duplicate positions",
                positions.size, positions.toSet().size
            )
        }
    }

    @Test
    fun `end-to-end should produce entries grouped by datafile in blob order`() {
        val entries = mutableListOf<DeletionVectorEntry>()
        for (blob in metadata.blobs.filter { it.type == "deletion-vector-v1" }) {
            val dataFile = blob.properties["referenced-data-file"] ?: "unknown"
            decoder.decode(reader.readBlobData(blob)).forEach { pos ->
                entries.add(DeletionVectorEntry(dataFile, pos))
            }
        }

        // Check ordering: all entries for blob 0's file come before blob 1's, etc.
        val orderedFiles = entries.map { it.referencedDataFile }.distinct()
        assertEquals(3, orderedFiles.size)
        assertTrue(orderedFiles[0].endsWith("2_8_0.parquet"))
        assertTrue(orderedFiles[1].endsWith("2_5_0.parquet"))
        assertTrue(orderedFiles[2].endsWith("2_1_0.parquet"))
    }

    @Test
    fun `readBlobData should return bytes matching expected length for all blobs`() {
        assertEquals(53724, reader.readBlobData(metadata.blobs[0]).size)
        assertEquals(53232, reader.readBlobData(metadata.blobs[1]).size)
        assertEquals(50858, reader.readBlobData(metadata.blobs[2]).size)
    }

    // ── Performance sanity ──────────────────────────────────────────────

    @Test
    fun `decoding all blobs should complete within 5 seconds`() {
        val start = System.currentTimeMillis()
        for (blob in metadata.blobs) {
            decoder.decode(reader.readBlobData(blob))
        }
        val elapsed = System.currentTimeMillis() - start
        assertTrue("Decoding took ${elapsed}ms, expected < 5000ms", elapsed < 5000)
    }
}