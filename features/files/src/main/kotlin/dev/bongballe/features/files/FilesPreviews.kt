package dev.bongballe.features.files

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import java.io.File
import java.util.concurrent.TimeUnit

private const val PREVIEW_NOW_MILLIS = 1_797_782_400_000L // Dec 20, 2026

private fun previewRoot(): File = File("/storage/emulated/0")

private fun previewDownload(): File = File("/storage/emulated/0/Download")

private fun sampleFolders(): List<FileEntryItem> = listOf(
  FileEntryItem(
    file = File(previewDownload(), "Tax Returns"),
    documentId = null,
    name = "Tax Returns",
    isDirectory = true,
    documentType = DocumentType.OTHER,
    sizeBytes = 0L,
    childCount = 8,
    lastModifiedEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(1),
    parentLabel = "Download",
    relativePath = "Download/Tax Returns",
  ),
  FileEntryItem(
    file = File(previewDownload(), "Receipts"),
    documentId = null,
    name = "Receipts",
    isDirectory = true,
    documentType = DocumentType.OTHER,
    sizeBytes = 0L,
    childCount = 24,
    lastModifiedEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(2),
    parentLabel = "Download",
    relativePath = "Download/Receipts",
  ),
)

private fun sampleFiles(): List<FileEntryItem> = listOf(
  FileEntryItem(
    file = File(previewDownload(), "Lease_2027_Final.pdf"),
    documentId = DocumentId("Download/Lease_2027_Final.pdf"),
    name = "Lease_2027_Final.pdf",
    isDirectory = false,
    documentType = DocumentType.PDF,
    sizeBytes = 2_516_582L,
    childCount = null,
    lastModifiedEpochMillis = PREVIEW_NOW_MILLIS,
    parentLabel = "Download",
    relativePath = "Download/Lease_2027_Final.pdf",
    badge = FileBadge("Due in 12d", FileBadgeKind.DEADLINE),
    dossierName = "Apartment",
  ),
  FileEntryItem(
    file = File(previewDownload(), "PayStub_Dec2026.pdf"),
    documentId = DocumentId("Download/PayStub_Dec2026.pdf"),
    name = "PayStub_Dec2026.pdf",
    isDirectory = false,
    documentType = DocumentType.PDF,
    sizeBytes = 1_258_291L,
    childCount = null,
    lastModifiedEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(5),
    parentLabel = "Download",
    relativePath = "Download/PayStub_Dec2026.pdf",
    dossierName = "2026 Taxes",
  ),
  FileEntryItem(
    file = File(previewDownload(), "StateFarm_Policy_2026.pdf"),
    documentId = DocumentId("Download/StateFarm_Policy_2026.pdf"),
    name = "StateFarm_Policy_2026.pdf",
    isDirectory = false,
    documentType = DocumentType.PDF,
    sizeBytes = 3_984_588L,
    childCount = null,
    lastModifiedEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(10),
    parentLabel = "Download",
    relativePath = "Download/StateFarm_Policy_2026.pdf",
    badge = FileBadge("Duplicate", FileBadgeKind.DUPLICATE),
  ),
  FileEntryItem(
    file = File(previewDownload(), "BoardingPass_SFO.png"),
    documentId = DocumentId("Download/BoardingPass_SFO.png"),
    name = "BoardingPass_SFO.png",
    isDirectory = false,
    documentType = DocumentType.IMAGE,
    sizeBytes = 860_160L,
    childCount = null,
    lastModifiedEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(12),
    parentLabel = "Download",
    relativePath = "Download/BoardingPass_SFO.png",
  ),
)

internal fun sampleFilesUiState(
  activeLens: FilesLens = FilesLens.FOLDERS,
  viewMode: FilesViewMode = FilesViewMode.LIST,
): FilesUiState = FilesUiState(
  activeLens = activeLens,
  viewMode = viewMode,
  currentDirectory = previewDownload(),
  isAtStorageRoot = false,
  breadcrumbs = listOf(
    BreadcrumbSegment("Internal storage", previewRoot()),
    BreadcrumbSegment("Download", previewDownload()),
  ),
  freeSpaceLabel = "42.8 GB free",
  folders = sampleFolders(),
  files = sampleFiles(),
  sourceSummaries = listOf(
    BucketSummary(SourceBucket.DOWNLOADS, 14, 24_800_000L),
    BucketSummary(SourceBucket.DOCUMENTS, 22, 68_400_000L),
    BucketSummary(SourceBucket.SCREENSHOTS, 38, 41_200_000L),
    BucketSummary(SourceBucket.WHATSAPP, 9, 12_300_000L),
    BucketSummary(SourceBucket.TELEGRAM, 3, 4_500_000L),
  ),
  typeSummaries = listOf(
    BucketSummary(TypeBucket.PDFS, 31, 88_100_000L),
    BucketSummary(TypeBucket.IMAGES, 42, 46_200_000L),
    BucketSummary(TypeBucket.WORD_DOCS, 5, 6_800_000L),
    BucketSummary(TypeBucket.TEXT_NOTES, 8, 920_000L),
  ),
  trashedItems = listOf(
    TrashedEntryItem(
      document = TrashedDocument(
        id = DocumentId("Download/lease-2026 (1).pdf"),
        displayName = "lease-2026 (1).pdf",
        originalPath = "Download/lease-2026 (1).pdf",
        trashedAtEpochMillis = PREVIEW_NOW_MILLIS,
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
        trashedAtEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(1),
        sizeBytes = 2_411_724L,
      ),
      documentType = DocumentType.PDF,
      daysRemaining = 29,
    ),
    TrashedEntryItem(
      document = TrashedDocument(
        id = DocumentId("Pictures/Screenshots/Old_Flight_Ticket.png"),
        displayName = "Old_Flight_Ticket.png",
        originalPath = "Pictures/Screenshots/Old_Flight_Ticket.png",
        trashedAtEpochMillis = PREVIEW_NOW_MILLIS - TimeUnit.DAYS.toMillis(14),
        sizeBytes = 911_360L,
      ),
      documentType = DocumentType.IMAGE,
      daysRemaining = 16,
    ),
  ),
  totalTrashBytes = 5_839_666L,
  isLoading = false,
  nowEpochMillis = PREVIEW_NOW_MILLIS,
)

@Composable
private fun PreviewHost(state: FilesUiState) {
  val snackbarHostState = remember { SnackbarHostState() }
  SemanticFileManagerTheme(dynamicColor = false) {
    Surface(color = MaterialTheme.colorScheme.surface) {
      FilesContent(
        state = state,
        contentPadding = PaddingValues(bottom = 84.dp),
        snackbarHostState = snackbarHostState,
        onOpenSettings = {},
        onLensSelect = {},
        onToggleViewMode = {},
        onSortSelect = {},
        onBreadcrumbClick = {},
        onFolderClick = {},
        onFileClick = {},
        onMoreClick = {},
        onSourceSelect = {},
        onTypeSelect = {},
        onEmptyTrashRequest = {},
        onRestoreTrash = {},
        onDismissActionSheet = {},
        onSheetOpen = {},
        onSheetShareClean = {},
        onSheetShare = {},
        onSheetRename = {},
        onSheetMove = {},
        onSheetCopy = {},
        onSheetAddToDossier = {},
        onSheetDetails = {},
        onSheetTrash = {},
        onRenameConfirm = { _, _ -> },
        onRenameDismiss = {},
        onDetailsDismiss = {},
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

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun FilesFoldersListPreview() {
  PreviewHost(state = sampleFilesUiState(activeLens = FilesLens.FOLDERS, viewMode = FilesViewMode.LIST))
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun FilesFoldersGridPreview() {
  PreviewHost(state = sampleFilesUiState(activeLens = FilesLens.FOLDERS, viewMode = FilesViewMode.GRID))
}

@Preview(showBackground = true, widthDp = 412, heightDp = 640)
@Composable
internal fun FilesActionSheetPreview() {
  SemanticFileManagerTheme(dynamicColor = false) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
      FileActionSheetContent(
        item = sampleFiles()[1],
        nowEpochMillis = PREVIEW_NOW_MILLIS,
        onOpenClick = {},
        onShareCleanClick = {},
        onShareClick = {},
        onRenameClick = {},
        onMoveClick = {},
        onCopyClick = {},
        onAddToDossierClick = {},
        onDetailsClick = {},
        onTrashClick = {},
        modifier = Modifier.padding(top = 16.dp),
      )
    }
  }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun FilesTrashPreview() {
  PreviewHost(state = sampleFilesUiState(activeLens = FilesLens.TRASH))
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun FilesSourcesPreview() {
  PreviewHost(state = sampleFilesUiState(activeLens = FilesLens.SOURCES))
}
