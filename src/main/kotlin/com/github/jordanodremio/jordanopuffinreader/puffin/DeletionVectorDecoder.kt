package com.github.jordanodremio.jordanopuffinreader.puffin

import org.roaringbitmap.RoaringBitmap
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Decodes deletion-vector-v1 blobs from Puffin files.
 *
 * The blob format:
 * - 4 bytes big-endian: combined length of vector + magic bytes
 * - 4 bytes magic: D1 D3 39 64
 * - Vector data (Roaring bitmap portable format with 64-bit key support)
 * - 4 bytes big-endian: CRC-32 checksum of magic + vector data
 */
class DeletionVectorDecoder {

    companion object {
        val DV_MAGIC = byteArrayOf(0xD1.toByte(), 0xD3.toByte(), 0x39, 0x64)
    }

    /**
     * Decodes a deletion vector blob and returns the set of deleted row positions.
     * @param blobData the raw blob bytes
     * @return sorted list of deleted row positions (64-bit)
     */
    fun decode(blobData: ByteArray): List<Long> {
        val buf = ByteBuffer.wrap(blobData)

        // 1. Read combined length (4 bytes, big-endian)
        buf.order(ByteOrder.BIG_ENDIAN)
        val combinedLength = buf.getInt()

        // 2. Read and verify magic (4 bytes)
        val magic = ByteArray(4)
        buf.get(magic)
        require(magic.contentEquals(DV_MAGIC)) {
            "Invalid deletion vector magic: ${magic.joinToString(" ") { "%02X".format(it) }}"
        }

        // 3. Read the vector data
        val vectorDataLength = combinedLength - 4 // subtract magic length
        val vectorData = ByteArray(vectorDataLength)
        buf.get(vectorData)

        // 4. Read and verify CRC-32 (4 bytes, big-endian)
        val expectedCrc = buf.getInt().toLong() and 0xFFFFFFFFL
        val crc32 = CRC32()
        crc32.update(magic)
        crc32.update(vectorData)
        val actualCrc = crc32.value
        require(actualCrc == expectedCrc) {
            "CRC-32 mismatch: expected ${expectedCrc}, got ${actualCrc}"
        }

        // 5. Parse the 64-bit position vector
        return parsePositionVector(vectorData)
    }

    /**
     * Parses the position vector format:
     * - 8 bytes LE: number of 32-bit Roaring bitmaps
     * - For each bitmap (ordered by unsigned key):
     *   - 4 bytes LE: the 32-bit key (high 32 bits of 64-bit position)
     *   - A 32-bit Roaring bitmap in portable format (for the low 32 bits)
     */
    private fun parsePositionVector(data: ByteArray): List<Long> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

        val numBitmaps = buf.getLong()
        require(numBitmaps >= 0) { "Invalid number of bitmaps: $numBitmaps" }

        val result = mutableListOf<Long>()

        for (i in 0 until numBitmaps) {
            val key = buf.getInt().toLong() and 0xFFFFFFFFL  // unsigned 32-bit key

            // Deserialize the 32-bit Roaring bitmap from portable format
            val bitmap = RoaringBitmap()
            // Create a DataInputStream from the remaining bytes for deserialization
            val remaining = ByteArray(buf.remaining())
            val posBeforeRead = buf.position()
            buf.get(remaining)

            val dis = DataInputStream(ByteArrayInputStream(remaining))
            bitmap.deserialize(dis)

            // Calculate how many bytes the bitmap consumed
            val bytesConsumed = bitmap.serializedSizeInBytes()
            // Reset buffer position to after the bitmap data
            buf.position(posBeforeRead + bytesConsumed)

            // Combine key (high 32 bits) with each sub-position (low 32 bits)
            val highBits = key shl 32
            bitmap.forEach { subPosition ->
                val position = highBits or (subPosition.toLong() and 0xFFFFFFFFL)
                result.add(position)
            }
        }

        result.sort()
        return result
    }
}

