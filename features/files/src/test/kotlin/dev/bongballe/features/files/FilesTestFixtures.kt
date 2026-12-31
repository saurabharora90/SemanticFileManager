package dev.bongballe.features.files

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import java.io.File
import java.util.concurrent.TimeUnit

internal const val TEST_NOW_MILLIS = 1_797_782_400_000L // Dec 20, 2026

private fun testRoot(): File = File("/storage/emulated/0")

private fun testDownload(): File = File("/storage/emulated/0/Download")

internal fun sampleFolders(): List<FileEntryItem> = listOf(
  FileEntryItem(
    file = File(testDownload(), "Tax Returns"),
    documentId = DocumentId("Download/Tax Returns"),
    name = "Tax Returns",
    isDirectory = true,
    documentType = DocumentType.OTHER,
    sizeBytes = 14_889_779L,
    childCount = 8,
    lastModifiedEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(1),
    parentLabel = "Download",
    relativePath = "Download/Tax Returns",
  ),
  FileEntryItem(
    file = File(testDownload(), "Receipts"),
    documentId = DocumentId("Download/Receipts"),
    name = "Receipts",
    isDirectory = true,
    documentType = DocumentType.OTHER,
    sizeBytes = 40_475_033L,
    childCount = 24,
    lastModifiedEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(2),
    parentLabel = "Download",
    relativePath = "Download/Receipts",
  ),
)

internal fun sampleFiles(): List<FileEntryItem> = listOf(
  FileEntryItem(
    file = File(testDownload(), "Lease_2027_Final.pdf"),
    documentId = DocumentId("Download/Lease_2027_Final.pdf"),
    name = "Lease_2027_Final.pdf",
    isDirectory = false,
    documentType = DocumentType.PDF,
    sizeBytes = 2_516_582L,
    childCount = null,
    lastModifiedEpochMillis = TEST_NOW_MILLIS,
    parentLabel = "Download",
    relativePath = "Download/Lease_2027_Final.pdf",
    badge = FileBadge(InsightId("deadline:lease"), "Due in 12d", FileBadgeKind.DEADLINE),
    dossierName = "Apartment",
  ),
  FileEntryItem(
    file = File(testDownload(), "PayStub_Dec2026.pdf"),
    documentId = DocumentId("Download/PayStub_Dec2026.pdf"),
    name = "PayStub_Dec2026.pdf",
    isDirectory = false,
    documentType = DocumentType.PDF,
    sizeBytes = 1_258_291L,
    childCount = null,
    lastModifiedEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(5),
    parentLabel = "Download",
    relativePath = "Download/PayStub_Dec2026.pdf",
    dossierName = "2026 Taxes",
  ),
  FileEntryItem(
    file = File(testDownload(), "StateFarm_Policy_2026.pdf"),
    documentId = DocumentId("Download/StateFarm_Policy_2026.pdf"),
    name = "StateFarm_Policy_2026.pdf",
    isDirectory = false,
    documentType = DocumentType.PDF,
    sizeBytes = 3_984_588L,
    childCount = null,
    lastModifiedEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(10),
    parentLabel = "Download",
    relativePath = "Download/StateFarm_Policy_2026.pdf",
    badge = FileBadge(InsightId("dup:policy"), "Duplicate", FileBadgeKind.DUPLICATE),
  ),
  FileEntryItem(
    file = File(testDownload(), "BoardingPass_SFO.png"),
    documentId = DocumentId("Download/BoardingPass_SFO.png"),
    name = "BoardingPass_SFO.png",
    isDirectory = false,
    documentType = DocumentType.IMAGE,
    sizeBytes = 860_160L,
    childCount = null,
    lastModifiedEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(12),
    parentLabel = "Download",
    relativePath = "Download/BoardingPass_SFO.png",
  ),
)

private fun sampleDossiers(): List<DossierCardUiModel> {
  val files = sampleFiles()
  return listOf(
    DossierCardUiModel(
      id = "dos-apt",
      name = "Apartment",
      isPinned = true,
      fileCount = 4,
      folderCount = 3,
      sourceLabels = listOf("WhatsApp", "Download", "Screenshots"),
      deadline = DossierDeadlineUi(
        title = "Lease renewal due Jan 1",
        dueDateIso = "2027-01-01",
        badgeLabel = "Due in 12d",
      ),
      files = files,
    ),
    DossierCardUiModel(
      id = "dos-tax",
      name = "2026 Taxes",
      isPinned = false,
      fileCount = 8,
      folderCount = 2,
      sourceLabels = listOf("Documents", "Download"),
      deadline = null,
      files = listOf(files[1]),
    ),
    DossierCardUiModel(
      id = "dos-car",
      name = "Honda Civic",
      isPinned = false,
      fileCount = 6,
      folderCount = 2,
      sourceLabels = listOf("WhatsApp", "Documents"),
      deadline = null,
      files = listOf(files[2]),
    ),
    DossierCardUiModel(
      id = "dos-health",
      name = "Health & Medical",
      isPinned = false,
      fileCount = 9,
      folderCount = 2,
      sourceLabels = listOf("Documents", "Screenshots"),
      deadline = null,
      files = listOf(files[3]),
    ),
  )
}

internal fun sampleFilesUiState(
  activeLens: FilesLens = FilesLens.FOLDERS,
  viewMode: FilesViewMode = FilesViewMode.GRID,
  selectedPaths: Set<String> = emptySet(),
  activeDossierId: String? = null,
  indexProgress: IndexProgress = IndexProgress.Idle,
  isAtStorageRoot: Boolean = true,
  currentDirectory: File = if (isAtStorageRoot) testRoot() else testDownload(),
  breadcrumbs: List<BreadcrumbSegment> = if (isAtStorageRoot) {
    listOf(BreadcrumbSegment("Internal storage", testRoot()))
  } else {
    listOf(
      BreadcrumbSegment("Internal storage", testRoot()),
      BreadcrumbSegment(currentDirectory.name, currentDirectory),
    )
  },
): FilesUiState = FilesUiState(
  activeLens = activeLens,
  viewMode = viewMode,
  currentDirectory = currentDirectory,
  isAtStorageRoot = isAtStorageRoot,
  breadcrumbs = breadcrumbs,
  storageSummary = StorageSummary(
    freeBytes = 45_956_150_067L,
    totalBytes = 137_438_953_472L,
  ),
  folders = sampleFolders(),
  files = sampleFiles(),
  typeSummaries = listOf(
    BucketSummary(FileTypeCategory.PDFS, 31, 88_100_000L),
    BucketSummary(FileTypeCategory.IMAGES, 42, 46_200_000L),
    BucketSummary(FileTypeCategory.DOCUMENTS, 5, 6_800_000L),
    BucketSummary(FileTypeCategory.TEXT_NOTES, 8, 920_000L),
  ),
  trashedItems = listOf(
    TrashedEntryItem(
      document = TrashedDocument(
        id = DocumentId("Download/lease-2026 (1).pdf"),
        displayName = "lease-2026 (1).pdf",
        originalPath = "Download/lease-2026 (1).pdf",
        trashedAtEpochMillis = TEST_NOW_MILLIS,
        sizeBytes = 2_516_582L,
      ),
      documentType = DocumentType.PDF,
      daysRemaining = 30,
    ),
    TrashedEntryItem(
      document = TrashedDocument(
        id = DocumentId("Download/lease-final-old.pdf"),
        displayName = "lease-final-old.pdf",
        originalPath = "Download/lease-final-old.pdf",
        trashedAtEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(1),
        sizeBytes = 2_411_724L,
      ),
      documentType = DocumentType.PDF,
      daysRemaining = 29,
    ),
    TrashedEntryItem(
      document = TrashedDocument(
        id = DocumentId("Download/Old Scans"),
        displayName = "Old Scans",
        originalPath = "Download/Old Scans",
        trashedAtEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(5),
        sizeBytes = 4_194_304L,
        isDirectory = true,
      ),
      documentType = DocumentType.OTHER,
      daysRemaining = 25,
    ),
    TrashedEntryItem(
      document = TrashedDocument(
        id = DocumentId("Pictures/Screenshots/Old_Flight_Ticket.png"),
        displayName = "Old_Flight_Ticket.png",
        originalPath = "Pictures/Screenshots/Old_Flight_Ticket.png",
        trashedAtEpochMillis = TEST_NOW_MILLIS - TimeUnit.DAYS.toMillis(14),
        sizeBytes = 911_360L,
      ),
      documentType = DocumentType.IMAGE,
      daysRemaining = 16,
    ),
  ),
  totalTrashBytes = 10_033_970L,
  dossiers = sampleDossiers(),
  reclaimableBytes = 356_515_840L,
  activeDossierId = activeDossierId,
  selectedPaths = selectedPaths,
  isLoading = false,
  indexProgress = indexProgress,
  nowEpochMillis = TEST_NOW_MILLIS,
)

@Composable
internal fun FilesTestHost(state: FilesUiState) {
  val snackbarHostState = remember { SnackbarHostState() }
  val bottomPad = if (state.shouldSuppressBottomChrome) 16.dp else 84.dp
  SemanticFileManagerTheme(dynamicColor = false) {
    Surface(color = MaterialTheme.colorScheme.surface) {
      FilesContent(
        state = state,
        contentPadding = PaddingValues(bottom = bottomPad),
        snackbarHostState = snackbarHostState,
        onOpenSettings = {},
        onLensSelect = {},
        onToggleViewMode = {},
        onSortSelect = {},
        onBreadcrumbClick = {},
        onNavigateUp = {},
        onFolderClick = {},
        onFileClick = {},
        onItemLongClick = {},
        onMoreClick = {},
        onClearSelection = {},
        onToggleSelectAll = {},
        onBatchShare = {},
        onBatchMove = {},
        onBatchCopy = {},
        onBatchTrash = {},
        onTypeSelect = {},
        onReviewReclaimable = { _ -> },
        onDossierClick = {},
        onDossierBack = {},
        onDossierTogglePin = {},
        onDossierRenameClick = {},
        onDossierFilterSelect = {},
        onDossierAddToCalendar = {},
        onAskAboutDossier = {},
        onEmptyTrashRequest = {},
        onRestoreTrash = {},
        onDismissActionSheet = {},
        onSheetShareClean = {},
        onSheetShare = {},
        onSheetRename = {},
        onSheetMove = {},
        onSheetCopy = {},
        onSheetAddToDossier = {},
        onSheetRemoveFromDossier = {},
        onSheetDetails = {},
        onSheetTrash = {},
        onRenameConfirm = { _, _ -> },
        onRenameDismiss = {},
        onDetailsDismiss = {},
        onAddToExistingDossier = { _, _ -> },
        onCreateDossierWithItem = { _, _ -> },
        onAddToDossierDismiss = {},
        onRenameDossierConfirm = { _, _ -> },
        onRenameDossierDismiss = {},
        onPickerNavigateUp = {},
        onPickerOpenFolder = {},
        onPickerConfirm = {},
        onPickerDismiss = {},
        onEmptyTrashConfirm = {},
        onEmptyTrashDismiss = {},
      )
    }
  }
}
