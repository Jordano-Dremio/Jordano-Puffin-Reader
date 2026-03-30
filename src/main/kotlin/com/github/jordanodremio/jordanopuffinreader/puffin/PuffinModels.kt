package com.github.jordanodremio.jordanopuffinreader.puffin

/**
 * Represents the metadata of an entire Puffin file.
 */
data class PuffinFileMetadata(
    val blobs: List<PuffinBlobMetadata>,
    val properties: Map<String, String> = emptyMap()
)

/**
 * Represents metadata for a single blob within a Puffin file.
 */
data class PuffinBlobMetadata(
    val type: String,
    val fields: List<Int>,
    val snapshotId: Long,
    val sequenceNumber: Long,
    val offset: Long,
    val length: Long,
    val compressionCodec: String? = null,
    val properties: Map<String, String> = emptyMap()
)

/**
 * A single deletion vector entry: a file path and a deleted row index.
 */
data class DeletionVectorEntry(
    val referencedDataFile: String,
    val rowIndex: Long
)

