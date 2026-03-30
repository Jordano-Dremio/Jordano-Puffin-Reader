<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Puffin Reader Changelog

## [Unreleased]

## [0.0.1]
### Added
- Puffin file parser supporting the [Iceberg Puffin spec](https://iceberg.apache.org/puffin-spec/)
- Deletion vector decoding (`deletion-vector-v1` blob type) with 64-bit Roaring bitmap support
- Drag-and-drop tool window for loading `.puffin` files
- **Deleted Rows** tab with `referenced_datafile` and `row_index` columns, grouped by data file and sorted by row index
- **Summary** tab showing per-deletion-vector row counts
- Row limit dropdown (100, 500, 1,000, 5,000, 10,000) with a max cap of 10,000 rows
- LZ4-compressed footer payload support
- CRC-32 checksum verification for deletion vector blobs
