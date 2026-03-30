package com.github.jordanodremio.jordanopuffinreader.puffin

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tests for PuffinFileReader using:
 * - A real .puffin file (test-deletion-vector.puffin)
 * - Synthetic puffin files built via PuffinTestHelper
 */
class PuffinFileReaderTest {

    private fun getTestFile(): File {
        val url = javaClass.classLoader.getResource("test-deletion-vector.puffin")
            ?: throw IllegalStateException("Test puffin file not found in resources")
        return File(url.toURI())
    }

    // ── Real file tests ─────────────────────────────────────────────────

    @Test
    fun `read should parse header and footer without error`() {
        val metadata = PuffinFileReader(getTestFile()).read()
        assertNotNull(metadata)
    }

    @Test
    fun `read should return exactly one blob`() {
        val metadata = PuffinFileReader(getTestFile()).read()
        assertEquals(1, metadata.blobs.size)
    }

    @Test
    fun `blob should be deletion-vector-v1 type`() {
        val blob = PuffinFileReader(getTestFile()).read().blobs[0]
        assertEquals("deletion-vector-v1", blob.type)
    }

    @Test
    fun `blob should have correct offset and length`() {
        val blob = PuffinFileReader(getTestFile()).read().blobs[0]
        assertEquals(4L, blob.offset)
        assertEquals(48L, blob.length)
    }

    @Test
    fun `blob should have snapshot-id and sequence-number of -1`() {
        val blob = PuffinFileReader(getTestFile()).read().blobs[0]
        assertEquals(-1L, blob.snapshotId)
        assertEquals(-1L, blob.sequenceNumber)
    }

    @Test
    fun `blob should have referenced-data-file property`() {
        val blob = PuffinFileReader(getTestFile()).read().blobs[0]
        val dataFile = blob.properties["referenced-data-file"]
        assertNotNull(dataFile)
        assertTrue(dataFile!!.endsWith("0_0_0.parquet"))
        assertTrue(dataFile.startsWith("file:///"))
    }

    @Test
    fun `blob should have cardinality of 4`() {
        val blob = PuffinFileReader(getTestFile()).read().blobs[0]
        assertEquals("4", blob.properties["cardinality"])
    }

    @Test
    fun `blob should have no compression codec`() {
        assertNull(PuffinFileReader(getTestFile()).read().blobs[0].compressionCodec)
    }

    @Test
    fun `file properties should contain created-by with Apache Iceberg`() {
        val createdBy = PuffinFileReader(getTestFile()).read().properties["created-by"]
        assertNotNull(createdBy)
        assertTrue(createdBy!!.contains("Apache Iceberg"))
    }

    @Test
    fun `blob fields should contain expected field id`() {
        assertEquals(listOf(2147483645), PuffinFileReader(getTestFile()).read().blobs[0].fields)
    }

    @Test
    fun `readBlobData should return 48 bytes`() {
        val reader = PuffinFileReader(getTestFile())
        val metadata = reader.read()
        assertEquals(48, reader.readBlobData(metadata.blobs[0]).size)
    }

    // ── Error handling tests ────────────────────────────────────────────

    @Test(expected = IllegalArgumentException::class)
    fun `read should reject file with bad header magic`() {
        val tempFile = File.createTempFile("bad-puffin", ".puffin")
        tempFile.deleteOnExit()
        tempFile.writeBytes(ByteArray(100) { 0x00 })
        PuffinFileReader(tempFile).read()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `read should reject file that is too small`() {
        val tempFile = File.createTempFile("tiny-puffin", ".puffin")
        tempFile.deleteOnExit()
        // Valid header magic but file too short for footer
        tempFile.writeBytes(byteArrayOf(0x50, 0x46, 0x41, 0x31, 0x00))
        PuffinFileReader(tempFile).read()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `read should reject file with corrupted trailing magic`() {
        // Build a valid file, then corrupt the last 4 bytes
        val dvBlob = PuffinTestHelper.buildDeletionVectorBlob(listOf(0L))
        val file = PuffinTestHelper.buildPuffinFile(
            listOf(PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob,
                properties = mapOf("referenced-data-file" to "file:///test.parquet", "cardinality" to "1")
            ))
        )
        val bytes = file.readBytes()
        // Corrupt trailing magic (last 4 bytes)
        bytes[bytes.size - 1] = 0xFF.toByte()
        bytes[bytes.size - 2] = 0xFF.toByte()
        file.writeBytes(bytes)
        PuffinFileReader(file).read()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `read should reject file with corrupted leading footer magic`() {
        val dvBlob = PuffinTestHelper.buildDeletionVectorBlob(listOf(0L))
        val file = PuffinTestHelper.buildPuffinFile(
            listOf(PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob,
                properties = mapOf("referenced-data-file" to "file:///test.parquet", "cardinality" to "1")
            ))
        )
        val bytes = file.readBytes()
        // Find leading footer magic (PFA1 after blob data) and corrupt it
        // The blob data ends at offset 4 + dvBlob.size, then next 4 bytes are leading magic
        val leadingMagicOffset = 4 + dvBlob.size
        bytes[leadingMagicOffset] = 0xFF.toByte()
        file.writeBytes(bytes)
        PuffinFileReader(file).read()
    }

    // ── Synthetic file tests ────────────────────────────────────────────

    @Test
    fun `read should parse synthetic file with single blob`() {
        val dvBlob = PuffinTestHelper.buildDeletionVectorBlob(listOf(5L, 10L, 15L))
        val file = PuffinTestHelper.buildPuffinFile(
            listOf(PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob,
                properties = mapOf("referenced-data-file" to "file:///data/table/part-00000.parquet", "cardinality" to "3")
            )),
            fileProperties = mapOf("created-by" to "PuffinReaderTest")
        )
        val reader = PuffinFileReader(file)
        val metadata = reader.read()
        assertEquals(1, metadata.blobs.size)
        assertEquals("deletion-vector-v1", metadata.blobs[0].type)
        assertEquals("file:///data/table/part-00000.parquet", metadata.blobs[0].properties["referenced-data-file"])
        assertEquals("3", metadata.blobs[0].properties["cardinality"])
        assertEquals("PuffinReaderTest", metadata.properties["created-by"])
    }

    @Test
    fun `read should parse synthetic file with multiple blobs`() {
        val blob1 = PuffinTestHelper.buildDeletionVectorBlob(listOf(0L, 1L))
        val blob2 = PuffinTestHelper.buildDeletionVectorBlob(listOf(100L, 200L, 300L))
        val blob3 = PuffinTestHelper.buildDeletionVectorBlob(listOf(42L))

        val file = PuffinTestHelper.buildPuffinFile(listOf(
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = blob1,
                properties = mapOf("referenced-data-file" to "file:///table/file1.parquet", "cardinality" to "2")
            ),
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = blob2,
                properties = mapOf("referenced-data-file" to "file:///table/file2.parquet", "cardinality" to "3")
            ),
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = blob3,
                properties = mapOf("referenced-data-file" to "file:///table/file3.parquet", "cardinality" to "1")
            )
        ))

        val reader = PuffinFileReader(file)
        val metadata = reader.read()

        assertEquals(3, metadata.blobs.size)
        assertEquals("file:///table/file1.parquet", metadata.blobs[0].properties["referenced-data-file"])
        assertEquals("file:///table/file2.parquet", metadata.blobs[1].properties["referenced-data-file"])
        assertEquals("file:///table/file3.parquet", metadata.blobs[2].properties["referenced-data-file"])

        // Verify offsets are sequential and non-overlapping
        for (i in 0 until metadata.blobs.size - 1) {
            val current = metadata.blobs[i]
            val next = metadata.blobs[i + 1]
            assertEquals(current.offset + current.length, next.offset)
        }
    }

    @Test
    fun `read should parse synthetic file with empty blobs list`() {
        val file = PuffinTestHelper.buildPuffinFile(emptyList())
        val metadata = PuffinFileReader(file).read()
        assertEquals(0, metadata.blobs.size)
    }

    @Test
    fun `readBlobData should return correct bytes for each blob in multi-blob file`() {
        val blob1 = PuffinTestHelper.buildDeletionVectorBlob(listOf(10L))
        val blob2 = PuffinTestHelper.buildDeletionVectorBlob(listOf(20L, 30L))

        val file = PuffinTestHelper.buildPuffinFile(listOf(
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = blob1,
                properties = mapOf("referenced-data-file" to "file:///a.parquet", "cardinality" to "1")
            ),
            PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = blob2,
                properties = mapOf("referenced-data-file" to "file:///b.parquet", "cardinality" to "2")
            )
        ))

        val reader = PuffinFileReader(file)
        val metadata = reader.read()

        val data1 = reader.readBlobData(metadata.blobs[0])
        val data2 = reader.readBlobData(metadata.blobs[1])

        assertArrayEquals(blob1, data1)
        assertArrayEquals(blob2, data2)
    }

    @Test
    fun `blob offsets and lengths should allow reading correct data`() {
        val reader = PuffinFileReader(getTestFile())
        val metadata = reader.read()
        val blob = metadata.blobs[0]

        // Verify the blob starts with the DV header (combined length + magic)
        val data = reader.readBlobData(blob)
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val combinedLength = buf.getInt()
        assertEquals(40, combinedLength) // 48 total - 4 (length field) - 4 (CRC) = 40

        val magic = ByteArray(4)
        buf.get(magic)
        assertArrayEquals(DeletionVectorDecoder.DV_MAGIC, magic)
    }

    @Test
    fun `file properties should be empty map when not present`() {
        val dvBlob = PuffinTestHelper.buildDeletionVectorBlob(listOf(0L))
        val file = PuffinTestHelper.buildPuffinFile(
            listOf(PuffinTestHelper.BlobEntry(
                type = "deletion-vector-v1", data = dvBlob,
                properties = mapOf("referenced-data-file" to "file:///x.parquet", "cardinality" to "1")
            ))
        )
        val metadata = PuffinFileReader(file).read()
        assertTrue(metadata.properties.isEmpty())
    }
}

