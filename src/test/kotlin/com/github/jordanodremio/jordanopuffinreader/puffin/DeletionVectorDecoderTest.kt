package com.github.jordanodremio.jordanopuffinreader.puffin

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tests for DeletionVectorDecoder using:
 * - A real .puffin file (test-deletion-vector.puffin, cardinality=4, positions=[0,1,2,3])
 * - Synthetic blobs built via PuffinTestHelper
 */
class DeletionVectorDecoderTest {

    private val decoder = DeletionVectorDecoder()

    private fun getTestBlobData(): ByteArray {
        val url = javaClass.classLoader.getResource("test-deletion-vector.puffin")
            ?: throw IllegalStateException("Test puffin file not found in resources")
        val file = File(url.toURI())
        val reader = PuffinFileReader(file)
        val metadata = reader.read()
        return reader.readBlobData(metadata.blobs[0])
    }

    // ── Real file: basic properties ─────────────────────────────────────

    @Test
    fun `real file - should decode exactly 4 positions`() {
        assertEquals(4, decoder.decode(getTestBlobData()).size)
    }

    @Test
    fun `real file - should decode positions 0 1 2 3`() {
        assertEquals(listOf(0L, 1L, 2L, 3L), decoder.decode(getTestBlobData()))
    }

    @Test
    fun `real file - positions should be sorted ascending`() {
        val positions = decoder.decode(getTestBlobData())
        assertEquals(positions.sorted(), positions)
    }

    @Test
    fun `real file - positions should have no duplicates`() {
        val positions = decoder.decode(getTestBlobData())
        assertEquals(positions.size, positions.toSet().size)
    }

    @Test
    fun `real file - positions should all be non-negative`() {
        assertTrue(decoder.decode(getTestBlobData()).all { it >= 0 })
    }

    // ── Real file: end-to-end with PuffinFileReader ─────────────────────

    @Test
    fun `real file - end-to-end produces 4 entries for correct parquet file`() {
        val url = javaClass.classLoader.getResource("test-deletion-vector.puffin")!!
        val file = File(url.toURI())
        val reader = PuffinFileReader(file)
        val metadata = reader.read()

        val entries = mutableListOf<DeletionVectorEntry>()
        for (blob in metadata.blobs.filter { it.type == "deletion-vector-v1" }) {
            val dataFile = blob.properties["referenced-data-file"] ?: "unknown"
            decoder.decode(reader.readBlobData(blob)).forEach { pos ->
                entries.add(DeletionVectorEntry(dataFile, pos))
            }
        }

        assertEquals(4, entries.size)
        assertTrue(entries.all { it.referencedDataFile.endsWith("0_0_0.parquet") })
        assertTrue(entries.all { it.referencedDataFile.startsWith("file:///") })
        assertEquals(listOf(0L, 1L, 2L, 3L), entries.map { it.rowIndex })
    }

    // ── Synthetic blob: single position ─────────────────────────────────

    @Test
    fun `synthetic - single position 0`() {
        val blob = PuffinTestHelper.buildDeletionVectorBlob(listOf(0L))
        assertEquals(listOf(0L), decoder.decode(blob))
    }

    @Test
    fun `synthetic - single position 42`() {
        val blob = PuffinTestHelper.buildDeletionVectorBlob(listOf(42L))
        assertEquals(listOf(42L), decoder.decode(blob))
    }

    // ── Synthetic blob: multiple positions ──────────────────────────────

    @Test
    fun `synthetic - consecutive positions`() {
        val expected = listOf(10L, 11L, 12L, 13L, 14L)
        val blob = PuffinTestHelper.buildDeletionVectorBlob(expected)
        assertEquals(expected, decoder.decode(blob))
    }

    @Test
    fun `synthetic - sparse positions`() {
        val expected = listOf(0L, 100L, 5000L, 65535L)
        val blob = PuffinTestHelper.buildDeletionVectorBlob(expected)
        assertEquals(expected, decoder.decode(blob))
    }

    @Test
    fun `synthetic - large position values within 32 bits`() {
        val expected = listOf(0L, 1L, 2147483647L, 4294967295L) // max int, max uint
        val blob = PuffinTestHelper.buildDeletionVectorBlob(expected)
        assertEquals(expected, decoder.decode(blob))
    }

    @Test
    fun `synthetic - positions provided out of order should be returned sorted`() {
        val input = listOf(300L, 100L, 500L, 200L, 400L)
        val blob = PuffinTestHelper.buildDeletionVectorBlob(input)
        assertEquals(input.sorted(), decoder.decode(blob))
    }

    @Test
    fun `synthetic - many positions`() {
        val expected = (0L until 1000L).toList()
        val blob = PuffinTestHelper.buildDeletionVectorBlob(expected)
        val decoded = decoder.decode(blob)
        assertEquals(expected.size, decoded.size)
        assertEquals(expected, decoded)
    }

    // ── Synthetic blob: 64-bit positions (multiple Roaring bitmaps) ────

    @Test
    fun `synthetic - positions spanning multiple 32-bit keys`() {
        // Positions in different upper-32-bit buckets
        val pos1 = 5L                          // key=0, sub=5
        val pos2 = (1L shl 32) or 10L          // key=1, sub=10
        val pos3 = (2L shl 32) or 0L           // key=2, sub=0
        val expected = listOf(pos1, pos2, pos3)
        val blob = PuffinTestHelper.buildDeletionVectorBlob(expected)
        assertEquals(expected, decoder.decode(blob))
    }

    @Test
    fun `synthetic - mixed positions across keys returned sorted`() {
        val pos1 = (1L shl 32) or 100L   // key=1
        val pos2 = 50L                    // key=0
        val pos3 = (1L shl 32) or 50L    // key=1
        val pos4 = 200L                   // key=0
        val input = listOf(pos1, pos2, pos3, pos4)
        val blob = PuffinTestHelper.buildDeletionVectorBlob(input)
        assertEquals(input.sorted(), decoder.decode(blob))
    }

    // ── Synthetic: round-trip through full puffin file ──────────────────

    @Test
    fun `synthetic - full round-trip single blob`() {
        val expected = listOf(7L, 77L, 777L)
        val dvBlob = PuffinTestHelper.buildDeletionVectorBlob(expected)
        val file = PuffinTestHelper.buildPuffinFile(listOf(
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob,
                properties = mapOf("referenced-data-file" to "file:///data/f1.parquet", "cardinality" to "3")
            )
        ))

        val reader = PuffinFileReader(file)
        val metadata = reader.read()
        val decoded = decoder.decode(reader.readBlobData(metadata.blobs[0]))
        assertEquals(expected, decoded)
    }

    @Test
    fun `synthetic - full round-trip multiple blobs`() {
        val positions1 = listOf(0L, 1L, 2L)
        val positions2 = listOf(10L, 20L)
        val dvBlob1 = PuffinTestHelper.buildDeletionVectorBlob(positions1)
        val dvBlob2 = PuffinTestHelper.buildDeletionVectorBlob(positions2)

        val file = PuffinTestHelper.buildPuffinFile(listOf(
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob1,
                properties = mapOf("referenced-data-file" to "file:///f1.parquet", "cardinality" to "3")
            ),
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob2,
                properties = mapOf("referenced-data-file" to "file:///f2.parquet", "cardinality" to "2")
            )
        ))

        val reader = PuffinFileReader(file)
        val metadata = reader.read()

        val allEntries = mutableListOf<DeletionVectorEntry>()
        for (blob in metadata.blobs) {
            val dataFile = blob.properties["referenced-data-file"]!!
            decoder.decode(reader.readBlobData(blob)).forEach { pos ->
                allEntries.add(DeletionVectorEntry(dataFile, pos))
            }
        }

        assertEquals(5, allEntries.size)
        val f1Entries = allEntries.filter { it.referencedDataFile == "file:///f1.parquet" }
        val f2Entries = allEntries.filter { it.referencedDataFile == "file:///f2.parquet" }
        assertEquals(listOf(0L, 1L, 2L), f1Entries.map { it.rowIndex })
        assertEquals(listOf(10L, 20L), f2Entries.map { it.rowIndex })
    }

    // ── Error handling ──────────────────────────────────────────────────

    @Test(expected = IllegalArgumentException::class)
    fun `decode should reject blob with bad DV magic`() {
        val badBlob = ByteArray(48) { 0x00 }
        badBlob[0] = 0x00; badBlob[1] = 0x00; badBlob[2] = 0x00; badBlob[3] = 0x28
        decoder.decode(badBlob)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `decode should reject blob with corrupted CRC`() {
        // Build a valid blob, then corrupt the CRC
        val blob = PuffinTestHelper.buildDeletionVectorBlob(listOf(1L, 2L, 3L))
        // CRC is the last 4 bytes
        blob[blob.size - 1] = (blob[blob.size - 1] + 1).toByte()
        decoder.decode(blob)
    }

    @Test(expected = Exception::class)
    fun `decode should reject truncated blob`() {
        val validBlob = PuffinTestHelper.buildDeletionVectorBlob(listOf(1L, 2L))
        // Truncate: cut off the last 10 bytes
        val truncated = validBlob.copyOf(validBlob.size - 10)
        decoder.decode(truncated)
    }

    @Test(expected = Exception::class)
    fun `decode should reject blob with wrong combined length`() {
        val blob = PuffinTestHelper.buildDeletionVectorBlob(listOf(1L))
        // Corrupt the combined length (first 4 bytes, big-endian)
        val buf = ByteBuffer.wrap(blob).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0, 9999) // way too large — causes BufferUnderflowException
        decoder.decode(blob)
    }
}

