package com.github.jordanodremio.jordanopuffinreader.puffin

import org.roaringbitmap.RoaringBitmap
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Utility for building synthetic Puffin files and deletion vector blobs in tests.
 */
object PuffinTestHelper {

    private val MAGIC = byteArrayOf(0x50, 0x46, 0x41, 0x31)

    /**
     * Builds a deletion vector blob for the given row positions.
     * Groups positions by their upper 32 bits (key) and serializes each group
     * as a 32-bit Roaring bitmap.
     */
    fun buildDeletionVectorBlob(positions: List<Long>): ByteArray {
        // Group positions by upper 32 bits
        val grouped = positions.groupBy { (it ushr 32).toInt() }
            .toSortedMap(compareBy<Int> { it.toLong() and 0xFFFFFFFFL })

        // Serialize vector data: numBitmaps(8 LE) + for each: key(4 LE) + roaring bitmap
        val vectorBaos = ByteArrayOutputStream()
        val vectorBuf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)

        // Write number of bitmaps (8 bytes LE)
        vectorBuf.putLong(grouped.size.toLong())
        vectorBaos.write(vectorBuf.array(), 0, 8)

        for ((key, positionsForKey) in grouped) {
            // Write key (4 bytes LE)
            vectorBuf.clear()
            vectorBuf.putInt(key)
            vectorBaos.write(vectorBuf.array(), 0, 4)

            // Build and serialize Roaring bitmap
            val bitmap = RoaringBitmap()
            for (pos in positionsForKey) {
                bitmap.add((pos and 0xFFFFFFFFL).toInt())
            }
            val bitmapBaos = ByteArrayOutputStream()
            bitmap.serialize(DataOutputStream(bitmapBaos))
            vectorBaos.write(bitmapBaos.toByteArray())
        }

        val vectorData = vectorBaos.toByteArray()
        val dvMagic = byteArrayOf(0xD1.toByte(), 0xD3.toByte(), 0x39, 0x64)

        // CRC-32 over magic + vector data
        val crc32 = CRC32()
        crc32.update(dvMagic)
        crc32.update(vectorData)
        val crcValue = crc32.value.toInt()

        // Assemble: combinedLength(4 BE) + magic(4) + vectorData + CRC(4 BE)
        val combinedLength = dvMagic.size + vectorData.size
        val result = ByteBuffer.allocate(4 + combinedLength + 4).order(ByteOrder.BIG_ENDIAN)
        result.putInt(combinedLength)
        result.put(dvMagic)
        result.put(vectorData)
        result.putInt(crcValue)
        return result.array()
    }

    /**
     * Builds a complete Puffin file with given blobs and their metadata.
     */
    fun buildPuffinFile(
        blobEntries: List<BlobEntry>,
        fileProperties: Map<String, String> = emptyMap()
    ): File {
        val baos = ByteArrayOutputStream()

        // 1. Header magic
        baos.write(MAGIC)

        // 2. Write blob data and track offsets
        data class BlobInfo(val offset: Long, val length: Long, val entry: BlobEntry)
        val blobInfos = mutableListOf<BlobInfo>()
        for (entry in blobEntries) {
            val offset = baos.size().toLong()
            baos.write(entry.data)
            blobInfos.add(BlobInfo(offset, entry.data.size.toLong(), entry))
        }

        // 3. Build footer JSON
        val blobsJson = blobInfos.joinToString(",") { info ->
            val propsJson = info.entry.properties.entries.joinToString(",") { (k, v) ->
                "\"$k\":\"$v\""
            }
            """{"type":"${info.entry.type}","fields":[${info.entry.fields.joinToString(",")}],""" +
                """"snapshot-id":${info.entry.snapshotId},"sequence-number":${info.entry.sequenceNumber},""" +
                """"offset":${info.offset},"length":${info.length}""" +
                (if (info.entry.compressionCodec != null) ""","compression-codec":"${info.entry.compressionCodec}"""" else "") +
                ""","properties":{$propsJson}}"""
        }
        val filePropsJson = fileProperties.entries.joinToString(",") { (k, v) ->
            "\"$k\":\"$v\""
        }
        val footerJson = """{"blobs":[$blobsJson],"properties":{$filePropsJson}}"""
        val payloadBytes = footerJson.toByteArray(Charsets.UTF_8)

        // 4. Footer: Magic + Payload + PayloadSize(4 LE) + Flags(4 LE) + Magic
        baos.write(MAGIC)
        baos.write(payloadBytes)
        val tail = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        tail.putInt(payloadBytes.size)
        tail.putInt(0) // flags: uncompressed
        tail.put(MAGIC)
        baos.write(tail.array())

        val tempFile = File.createTempFile("test-puffin-", ".puffin")
        tempFile.deleteOnExit()
        tempFile.writeBytes(baos.toByteArray())
        return tempFile
    }

    data class BlobEntry(
        val type: String,
        val data: ByteArray,
        val fields: List<Int> = listOf(2147483645),
        val snapshotId: Long = -1,
        val sequenceNumber: Long = -1,
        val compressionCodec: String? = null,
        val properties: Map<String, String> = emptyMap()
    )
}

