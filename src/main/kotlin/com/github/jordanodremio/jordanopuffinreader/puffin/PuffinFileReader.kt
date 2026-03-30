package com.github.jordanodremio.jordanopuffinreader.puffin

import com.google.gson.Gson
import com.google.gson.JsonObject
import net.jpountz.lz4.LZ4FrameInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads and parses an Iceberg Puffin file according to the specification.
 * See: https://iceberg.apache.org/puffin-spec/
 */
class PuffinFileReader(private val file: File) {

    companion object {
        /** Magic bytes: 0x50, 0x46, 0x41, 0x31 ("PFA1") */
        val MAGIC = byteArrayOf(0x50, 0x46, 0x41, 0x31)
        private const val FOOTER_MAGIC_SIZE = 4
        private const val FOOTER_PAYLOAD_SIZE_BYTES = 4
        private const val FOOTER_FLAGS_BYTES = 4
        /**
         * Fixed footer tail: FooterPayloadSize(4) + Flags(4) + Magic(4) = 12 bytes.
         * The footer's leading Magic comes before the payload, not at the tail.
         */
        private const val FOOTER_TAIL_SIZE = FOOTER_PAYLOAD_SIZE_BYTES + FOOTER_FLAGS_BYTES + FOOTER_MAGIC_SIZE
    }

    /**
     * Parses the Puffin file and returns the file metadata along with raw blob data access.
     *
     * Footer layout: Magic(4) | FooterPayload(variable) | FooterPayloadSize(4) | Flags(4) | Magic(4)
     */
    fun read(): PuffinFileMetadata {
        RandomAccessFile(file, "r").use { raf ->
            // Validate file header magic
            val headerMagic = ByteArray(4)
            raf.readFully(headerMagic)
            require(headerMagic.contentEquals(MAGIC)) { "Invalid Puffin file: bad header magic" }

            val fileLength = raf.length()
            require(fileLength >= (MAGIC.size + FOOTER_MAGIC_SIZE + FOOTER_TAIL_SIZE).toLong()) {
                "File too small to be a valid Puffin file"
            }

            // Read the fixed tail: PayloadSize(4) + Flags(4) + Magic(4)
            raf.seek(fileLength - FOOTER_TAIL_SIZE)
            val tailBytes = ByteArray(FOOTER_TAIL_SIZE)
            raf.readFully(tailBytes)

            val buf = ByteBuffer.wrap(tailBytes).order(ByteOrder.LITTLE_ENDIAN)

            // First 4 bytes of tail: footer payload size
            val payloadSize = buf.getInt()
            require(payloadSize >= 0) { "Invalid footer payload size: $payloadSize" }

            // Next 4 bytes: flags
            val flags = buf.getInt()
            val isCompressed = (flags and 0x01) != 0

            // Last 4 bytes: trailing magic
            val trailingMagic = ByteArray(4)
            buf.get(trailingMagic)
            require(trailingMagic.contentEquals(MAGIC)) { "Invalid Puffin file: bad footer trailing magic" }

            // The footer payload sits between the leading magic and the tail
            // Layout: ... | Magic(4) | Payload(payloadSize) | Tail(12) |
            val payloadOffset = fileLength - FOOTER_TAIL_SIZE - payloadSize
            val leadingMagicOffset = payloadOffset - FOOTER_MAGIC_SIZE

            // Verify leading footer magic
            raf.seek(leadingMagicOffset)
            val leadingMagic = ByteArray(4)
            raf.readFully(leadingMagic)
            require(leadingMagic.contentEquals(MAGIC)) { "Invalid Puffin file: bad footer leading magic" }

            // Read footer payload
            val payloadBytes = ByteArray(payloadSize)
            raf.readFully(payloadBytes)

            val jsonString = if (isCompressed) {
                LZ4FrameInputStream(ByteArrayInputStream(payloadBytes)).use { it.readBytes().toString(Charsets.UTF_8) }
            } else {
                payloadBytes.toString(Charsets.UTF_8)
            }

            return parseMetadata(jsonString)
        }
    }

    /**
     * Reads the raw blob data for a given blob metadata entry.
     */
    fun readBlobData(blobMeta: PuffinBlobMetadata): ByteArray {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(blobMeta.offset)
            val data = ByteArray(blobMeta.length.toInt())
            raf.readFully(data)
            return data
        }
    }

    private fun parseMetadata(json: String): PuffinFileMetadata {
        val gson = Gson()
        val root = gson.fromJson(json, JsonObject::class.java)

        val properties = mutableMapOf<String, String>()
        root.getAsJsonObject("properties")?.entrySet()?.forEach { (k, v) ->
            properties[k] = v.asString
        }

        val blobs = root.getAsJsonArray("blobs")?.map { element ->
            val obj = element.asJsonObject
            val blobProps = mutableMapOf<String, String>()
            obj.getAsJsonObject("properties")?.entrySet()?.forEach { (k, v) ->
                blobProps[k] = v.asString
            }
            PuffinBlobMetadata(
                type = obj.get("type").asString,
                fields = obj.getAsJsonArray("fields").map { it.asInt },
                snapshotId = obj.get("snapshot-id").asLong,
                sequenceNumber = obj.get("sequence-number").asLong,
                offset = obj.get("offset").asLong,
                length = obj.get("length").asLong,
                compressionCodec = obj.get("compression-codec")?.asString,
                properties = blobProps
            )
        } ?: emptyList()

        return PuffinFileMetadata(blobs = blobs, properties = properties)
    }
}

