# Puffin Reader

![Build](https://github.com/Jordano-Dremio/Jordano-Puffin-Reader/workflows/Build/badge.svg)

An IntelliJ plugin for reading [Apache Iceberg](https://iceberg.apache.org/) Puffin files. Drag and drop a `.puffin` file into the tool window to inspect deletion vectors — see which rows have been marked as deleted from each referenced data file.

<!-- Plugin description -->
**Puffin Reader** is an IntelliJ plugin for inspecting [Apache Iceberg Puffin files](https://iceberg.apache.org/puffin-spec/).

Puffin files are efficient for query engines but difficult for humans to read. This plugin lets you drag and drop a `.puffin` file to instantly view its deletion vectors in a readable table format.

### Features
- **Drag & drop** any `.puffin` file into the Puffin Reader tool window
- **Deleted Rows tab** — displays a table with `referenced_datafile` and `row_index` columns, grouped by data file and sorted by row index
- **Summary tab** — shows a per-deletion-vector breakdown with the number of deleted rows for each referenced data file
- **Row limit dropdown** — preview the first 100, 500, 1,000, 5,000, or 10,000 rows (default: 100)
- Supports the [deletion-vector-v1](https://iceberg.apache.org/puffin-spec/#deletion-vector-v1-blob-type) blob type with Roaring bitmap decoding
- Handles uncompressed and LZ4-compressed footer payloads
<!-- Plugin description end -->

## Installation

- Using the IDE built-in plugin system:

  <kbd>Settings/Preferences</kbd> > <kbd>Plugins</kbd> > <kbd>Marketplace</kbd> > <kbd>Search for "Puffin Reader"</kbd> >
  <kbd>Install</kbd>

- Manually:

  Download the [latest release](https://github.com/Jordano-Dremio/Jordano-Puffin-Reader/releases/latest) and install it manually using
  <kbd>Settings/Preferences</kbd> > <kbd>Plugins</kbd> > <kbd>⚙️</kbd> > <kbd>Install plugin from disk...</kbd>
