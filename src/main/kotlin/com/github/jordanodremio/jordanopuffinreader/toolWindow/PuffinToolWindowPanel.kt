package com.github.jordanodremio.jordanopuffinreader.toolWindow

import com.github.jordanodremio.jordanopuffinreader.puffin.DeletionVectorDecoder
import com.github.jordanodremio.jordanopuffinreader.puffin.DeletionVectorEntry
import com.github.jordanodremio.jordanopuffinreader.puffin.PuffinFileReader
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.table.JBTable
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.datatransfer.DataFlavor
import java.io.File
import javax.swing.*
import javax.swing.table.DefaultTableModel

/**
 * Per-blob summary: the referenced data file and how many rows were deleted.
 */
data class DeletionVectorSummary(
    val referencedDataFile: String,
    val deletedRowCount: Int
)

/**
 * The main panel for the Puffin Reader tool window.
 * Supports drag-and-drop of .puffin files.
 *
 * Two tabs:
 *   - "Deleted Rows": table of (referenced_datafile, row_index)
 *   - "Summary": per-deletion-vector breakdown with row counts
 */
class PuffinToolWindowPanel : JPanel(BorderLayout()) {

    private val logger = Logger.getInstance(PuffinToolWindowPanel::class.java)

    private val ROW_LIMITS = intArrayOf(100, 500, 1000, 5000, 10000)
    private val DEFAULT_ROW_LIMIT = 100
    private val MAX_ROW_LIMIT = 10000

    // ── Deleted Rows tab ────────────────────────────────────────────────
    private val rowsTableModel = object : DefaultTableModel(arrayOf("referenced_datafile", "row_index"), 0) {
        override fun isCellEditable(row: Int, column: Int) = false
    }
    private val rowsTable = JBTable(rowsTableModel)
    private val rowLimitCombo = JComboBox(ROW_LIMITS.map { it.toString() }.toTypedArray())

    // ── Summary tab ─────────────────────────────────────────────────────
    private val summaryTableModel = object : DefaultTableModel(
        arrayOf("#", "referenced_datafile", "deleted_rows"), 0
    ) {
        override fun isCellEditable(row: Int, column: Int) = false
    }
    private val summaryTable = JBTable(summaryTableModel)
    private val summaryStatsLabel = JBLabel(" ")

    // ── Shared ──────────────────────────────────────────────────────────
    private val statusLabel = JBLabel("Drop a .puffin file here to view deletion vectors")
    private val dropLabel = JBLabel("Drop .puffin file here", SwingConstants.CENTER)
    private val cardPanel = JPanel(CardLayout())
    private val tabbedPane = JBTabbedPane()

    private var allEntries: List<DeletionVectorEntry> = emptyList()
    private var dvSummaries: List<DeletionVectorSummary> = emptyList()

    init {
        setupUI()
        setupDragAndDrop()
    }

    private fun setupUI() {
        // Constrain combo box width
        rowLimitCombo.maximumSize = Dimension(80, rowLimitCombo.preferredSize.height)
        rowLimitCombo.preferredSize = Dimension(80, rowLimitCombo.preferredSize.height)
        rowLimitCombo.selectedItem = DEFAULT_ROW_LIMIT.toString()
        rowLimitCombo.addActionListener { refreshRowsTable() }

        // Top control bar
        val controlPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            add(JBLabel(" Rows: "))
            add(rowLimitCombo)
            add(Box.createHorizontalStrut(12))
            add(statusLabel)
            add(Box.createHorizontalGlue())
        }

        // ── Deleted Rows tab content ────────────────────────────────────
        val rowsPanel = JPanel(BorderLayout()).apply {
            add(JBScrollPane(rowsTable), BorderLayout.CENTER)
        }

        // ── Summary tab content ─────────────────────────────────────────
        val summaryPanel = JPanel(BorderLayout()).apply {
            add(summaryStatsLabel, BorderLayout.NORTH)
            add(JBScrollPane(summaryTable), BorderLayout.CENTER)
        }

        // Tabs
        tabbedPane.addTab("Deleted Rows", rowsPanel)
        tabbedPane.addTab("Summary", summaryPanel)

        // Drop zone label styling
        dropLabel.font = dropLabel.font.deriveFont(Font.BOLD, 16f)
        dropLabel.foreground = Color.GRAY
        dropLabel.horizontalAlignment = SwingConstants.CENTER

        cardPanel.add(dropLabel, "drop")
        cardPanel.add(tabbedPane, "content")

        add(controlPanel, BorderLayout.NORTH)
        add(cardPanel, BorderLayout.CENTER)
    }

    private fun setupDragAndDrop() {
        transferHandler = object : TransferHandler() {
            override fun canImport(support: TransferSupport): Boolean {
                return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
            }

            override fun importData(support: TransferSupport): Boolean {
                if (!canImport(support)) return false
                try {
                    @Suppress("UNCHECKED_CAST")
                    val files = support.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>
                    val puffinFile = files.firstOrNull { it.name.endsWith(".puffin") }
                    if (puffinFile != null) {
                        loadPuffinFile(puffinFile)
                        return true
                    } else {
                        statusLabel.text = "Error: Please drop a .puffin file"
                    }
                } catch (e: Exception) {
                    logger.error("Failed to import dropped file", e)
                    statusLabel.text = "Error: ${e.message}"
                }
                return false
            }
        }
    }

    private fun loadPuffinFile(file: File) {
        try {
            statusLabel.text = "Reading ${file.name}..."
            val reader = PuffinFileReader(file)
            val metadata = reader.read()
            val decoder = DeletionVectorDecoder()

            val entries = mutableListOf<DeletionVectorEntry>()
            val summaries = mutableListOf<DeletionVectorSummary>()

            val dvBlobs = metadata.blobs.filter { it.type == "deletion-vector-v1" }

            for (blob in dvBlobs) {
                val dataFile = blob.properties["referenced-data-file"] ?: "unknown"
                val blobData = reader.readBlobData(blob)
                val positions = decoder.decode(blobData)

                summaries.add(DeletionVectorSummary(dataFile, positions.size))

                for (pos in positions) {
                    if (entries.size >= MAX_ROW_LIMIT) break
                    entries.add(DeletionVectorEntry(dataFile, pos))
                }
                if (entries.size >= MAX_ROW_LIMIT) break
            }

            allEntries = entries
            dvSummaries = summaries
            refreshRowsTable()
            refreshSummaryTab()

            // Switch from drop zone to tabbed content
            (cardPanel.layout as CardLayout).show(cardPanel, "content")

            val totalDeleted = summaries.sumOf { it.deletedRowCount }
            statusLabel.text = "${file.name} — ${dvBlobs.size} DV(s), $totalDeleted deleted row(s)"
        } catch (e: Exception) {
            logger.error("Failed to read puffin file", e)
            statusLabel.text = "Error reading file: ${e.message}"
        }
    }

    private fun refreshRowsTable() {
        val limit = (rowLimitCombo.selectedItem as? String)?.toIntOrNull() ?: DEFAULT_ROW_LIMIT
        val cappedLimit = limit.coerceAtMost(MAX_ROW_LIMIT)

        rowsTableModel.rowCount = 0

        val grouped = allEntries.groupBy { it.referencedDataFile }
        val orderedKeys = allEntries.map { it.referencedDataFile }.distinct()

        var count = 0
        for (dataFile in orderedKeys) {
            val rows = grouped[dataFile]?.sortedBy { it.rowIndex } ?: continue
            for (entry in rows) {
                if (count >= cappedLimit) break
                rowsTableModel.addRow(arrayOf<Any>(entry.referencedDataFile, entry.rowIndex))
                count++
            }
            if (count >= cappedLimit) break
        }
    }

    private fun refreshSummaryTab() {
        summaryTableModel.rowCount = 0

        for ((index, summary) in dvSummaries.withIndex()) {
            summaryTableModel.addRow(arrayOf<Any>(
                index + 1,
                summary.referencedDataFile,
                summary.deletedRowCount
            ))
        }

        val totalDvs = dvSummaries.size
        val totalDeleted = dvSummaries.sumOf { it.deletedRowCount }
        summaryStatsLabel.text = "  Total deletion vectors: $totalDvs  |  Total deleted rows: $totalDeleted"
    }
}

