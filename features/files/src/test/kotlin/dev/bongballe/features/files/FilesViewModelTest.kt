package dev.bongballe.features.files

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.files.DocumentTypeResolver
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.StorageChangeObserver
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.model.UserPreferences
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class FilesViewModelTest {

  private lateinit var tempRoot: File
  private lateinit var storageRoot: File
  private lateinit var trashDir: File
  private lateinit var fakeStorage: TempDirFileStorageRepository
  private lateinit var fakeStorageObserver: FakeStorageChangeObserver
  private lateinit var fakeInsights: FakeInsightRepository
  private lateinit var fakeDossiers: FakeDossierRepository
  private lateinit var fakeIndexer: FakeDocumentIndexer
  private lateinit var testAppScope: CoroutineScope
  private var syncTriggerCount = 0
  private val nowMillis = 1_797_782_400_000L // Dec 20, 2026

  @Before
  fun setUp() {
    tempRoot = Files.createTempDirectory("sfm_files_test").toFile()
    storageRoot = File(tempRoot, "storage").apply { mkdirs() }
    trashDir = File(storageRoot, ".semantic_file_manager_trash").apply { mkdirs() }

    File(storageRoot, "Download/Tax Returns").mkdirs()
    File(storageRoot, "Download/Lease_2027.pdf").writeText("lease content")
    File(storageRoot, "Download/Policy_Copy.pdf").writeText("policy copy")
    File(storageRoot, "Download/Notes.txt").writeText("notes")
    File(storageRoot, "Documents").mkdirs()
    File(storageRoot, "Documents/Policy_Original.pdf").writeText("policy original")
    File(storageRoot, "Pictures/Screenshots").mkdirs()
    File(storageRoot, "Pictures/Screenshots/Ticket.png").writeText("png bytes")

    fakeStorage = TempDirFileStorageRepository(storageRoot, trashDir)
    fakeStorageObserver = FakeStorageChangeObserver()
    fakeInsights = FakeInsightRepository()
    fakeDossiers = FakeDossierRepository()
    fakeIndexer = FakeDocumentIndexer()
    testAppScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    syncTriggerCount = 0
  }

  @After
  fun tearDown() {
    testAppScope.cancel()
    tempRoot.deleteRecursively()
  }

  private fun createViewModel(
    fileStorage: FileStorageRepository = fakeStorage,
    appScope: CoroutineScope = testAppScope,
    documentIndexer: DocumentIndexer = fakeIndexer,
    defaultDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    clockMillis: () -> Long = { nowMillis },
    storageChangeObserver: StorageChangeObserver = fakeStorageObserver,
    liveDirectoryRefreshDelayMillis: Long = 0L,
    liveScanRefreshDelayMillis: Long = 0L,
    liveSubscriptionStopTimeoutMillis: Long = 0L,
  ): FilesViewModel = FilesViewModel(
    fileStorage = fileStorage,
    storageRootProvider = object : StorageRootProvider {
      override val externalStorageRoot: File = storageRoot
      override val trashDirectory: File = trashDir
    },
    insightRepository = fakeInsights,
    dossierRepository = fakeDossiers,
    ioDispatcher = Dispatchers.Unconfined,
    appScope = appScope,
    clockMillis = clockMillis,
    storageSummaryProvider = {
      StorageSummary(
        freeBytes = 42L * 1_024L * 1_024L * 1_024L,
        totalBytes = 128L * 1_024L * 1_024L * 1_024L,
      )
    },
    indexSyncTrigger = object : IndexSyncTrigger {
      override fun requestImmediateSync() {
        syncTriggerCount++
      }
    },
    documentIndexer = documentIndexer,
    defaultDispatcher = defaultDispatcher,
    storageChangeObserver = storageChangeObserver,
    liveDirectoryRefreshDelayMillis = liveDirectoryRefreshDelayMillis,
    liveScanRefreshDelayMillis = liveScanRefreshDelayMillis,
    liveSubscriptionStopTimeoutMillis = liveSubscriptionStopTimeoutMillis,
  )

  private fun settle() {
    ShadowLooper.idleMainLooper()
  }

  @Test
  fun foldersNavigation_hidesDotfilesBuildsBreadcrumbsAndNavigatesUp() {
    val vm = createViewModel()
    settle()

    val rootState = vm.uiState.value
    assertThat(rootState.isAtStorageRoot).isTrue()
    assertThat(rootState.isSubfolderFocus).isFalse()
    assertThat(rootState.shouldSuppressBottomChrome).isFalse()
    assertThat(rootState.viewMode).isEqualTo(FilesViewMode.GRID)
    assertThat(rootState.sortOrder).isEqualTo(FilesSortOrder.NEWEST)
    assertThat(rootState.folders.map { it.name }).doesNotContain(".semantic_file_manager_trash")
    assertThat(rootState.folders.map { it.name }).containsExactly("Documents", "Download", "Pictures")
    assertThat(rootState.storageSummary?.freeBytes).isEqualTo(42L * 1_024L * 1_024L * 1_024L)
    assertThat(rootState.storageSummary?.usedBytes).isEqualTo(86L * 1_024L * 1_024L * 1_024L)

    vm.toggleViewMode()
    assertThat(vm.uiState.value.viewMode).isEqualTo(FilesViewMode.LIST)
    vm.toggleViewMode()
    assertThat(vm.uiState.value.viewMode).isEqualTo(FilesViewMode.GRID)

    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val downloadState = vm.uiState.value
    assertThat(downloadState.isAtStorageRoot).isFalse()
    assertThat(downloadState.isSubfolderFocus).isTrue()
    assertThat(downloadState.shouldSuppressBottomChrome).isTrue()
    assertThat(downloadState.breadcrumbs.map { it.label }).containsExactly("Internal storage", "Download").inOrder()
    assertThat(downloadState.folders.map { it.name }).containsExactly("Tax Returns")
    assertThat(downloadState.files.map { it.name })
      .containsExactly("Lease_2027.pdf", "Notes.txt", "Policy_Copy.pdf")

    assertThat(vm.navigateUp()).isTrue()
    settle()
    assertThat(vm.uiState.value.isAtStorageRoot).isTrue()
    assertThat(vm.uiState.value.isSubfolderFocus).isFalse()
    assertThat(vm.uiState.value.shouldSuppressBottomChrome).isFalse()
    assertThat(vm.navigateUp()).isFalse()
  }

  @Test
  fun semanticDecorations_applyDeadlineDuplicateAndDossierBadges() {
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    val policyOrigId = DocumentId("Documents/Policy_Original.pdf")
    val policyCopyId = DocumentId("Download/Policy_Copy.pdf")
    val leaseMeta = DocumentMetadata(leaseId, "Lease_2027.pdf", DocumentType.PDF, 100L, nowMillis)
    val origMeta = DocumentMetadata(
      policyOrigId,
      "Policy_Original.pdf",
      DocumentType.PDF,
      100L,
      nowMillis,
    )
    val copyMeta =
      DocumentMetadata(policyCopyId, "Policy_Copy.pdf", DocumentType.PDF, 100L, nowMillis)

    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("dl-1"),
        status = InsightStatus.NEW,
        documentIds = listOf(leaseMeta.id),
        createdAtEpochMillis = nowMillis,
        title = "Lease renewal",
        dueDateIso = "2027-01-01",
        contextSnippet = "Renews Jan 1",
      ),
      Insight.Duplicate(
        id = InsightId("dup-1"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(
          kind = DuplicateKind.EXACT,
          suggestedKeepId = origMeta.id,
          members = listOf(origMeta, copyMeta),
        ),
      ),
    )
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "Apartment", documentIds = listOf(leaseId)),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val leaseItem = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    val copyItem = vm.uiState.value.files.first { it.name == "Policy_Copy.pdf" }
    assertThat(leaseItem.badge?.insightId).isEqualTo(InsightId("dl-1"))
    assertThat(leaseItem.badge?.kind).isEqualTo(FileBadgeKind.DEADLINE)
    assertThat(leaseItem.dossierName).isEqualTo("Apartment")
    assertThat(copyItem.badge?.insightId).isEqualTo(InsightId("dup-1"))
    assertThat(copyItem.badge?.kind).isEqualTo(FileBadgeKind.DUPLICATE)
  }

  @Test
  fun multiSelect_batchMoveCopyTrashAndUndoWorkEndToEnd() {
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
    vm.startSelection(lease)
    vm.toggleSelection(notes)
    assertThat(vm.uiState.value.isSelectionMode).isTrue()
    assertThat(vm.uiState.value.shouldSuppressBottomChrome).isTrue()
    assertThat(vm.uiState.value.selectedPaths).hasSize(2)

    // Back exits selection mode first instead of navigating up.
    assertThat(vm.navigateUp()).isTrue()
    assertThat(vm.uiState.value.isSelectionMode).isFalse()

    // Batch move into Tax Returns.
    vm.startSelection(lease)
    vm.toggleSelection(notes)
    vm.openBatchFolderPicker(FolderPickerMode.MOVE)
    settle()
    val taxDir = File(storageRoot, "Download/Tax Returns")
    vm.navigateFolderPicker(taxDir)
    settle()
    assertThat(vm.uiState.value.folderPicker?.sources).hasSize(2)
    vm.confirmFolderPicker()
    settle()
    assertThat(File(taxDir, "Lease_2027.pdf").isFile).isTrue()
    assertThat(File(taxDir, "Notes.txt").isFile).isTrue()
    assertThat(vm.uiState.value.isSelectionMode).isFalse()

    // Select all inside Tax Returns and batch trash + undo.
    vm.navigateToDirectory(taxDir)
    settle()
    vm.selectAllVisible()
    assertThat(vm.uiState.value.selectedPaths).hasSize(2)
    vm.trashSelectedItems()
    settle()
    val undo = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    assertThat(undo.trashedItems).hasSize(2)
    assertThat(vm.uiState.value.trashedItems).hasSize(2)

    vm.undoTrash(undo.trashedItems)
    settle()
    assertThat(File(taxDir, "Lease_2027.pdf").isFile).isTrue()
    assertThat(File(taxDir, "Notes.txt").isFile).isTrue()
    assertThat(syncTriggerCount).isEqualTo(3)
  }

  @Test
  fun dossiers_createPinRenameAddAndRemoveDocumentUpdateUiState() {
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    val policyId = DocumentId("Documents/Policy_Original.pdf")
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.createDossierWithDocument("Apartment", lease)
    settle()

    vm.selectLens(FilesLens.DOSSIERS)
    settle()
    val apt = vm.uiState.value.dossiers.single()
    assertThat(apt.name).isEqualTo("Apartment")
    assertThat(apt.isPinned).isFalse()

    vm.openDossier(apt.id)
    assertThat(vm.uiState.value.shouldSuppressBottomChrome).isTrue()
    vm.togglePinDossier(apt.id)
    settle()
    assertThat(vm.uiState.value.activeDossier?.isPinned).isTrue()

    vm.confirmRenameDossier(apt.id, "Home 2027")
    settle()
    assertThat(vm.uiState.value.activeDossier?.name).isEqualTo("Home 2027")

    // Add second doc from Documents, verify count increases, then remove both.
    val policyItem = FileEntryItem(
      file = File(storageRoot, policyId.relativePath),
      documentId = policyId,
      name = "Policy_Original.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 15L,
      childCount = null,
      lastModifiedEpochMillis = nowMillis,
      parentLabel = "Documents",
      relativePath = policyId.relativePath,
    )
    vm.addDocumentToExistingDossier(apt.id, policyItem)
    settle()
    assertThat(vm.uiState.value.activeDossier?.fileCount).isEqualTo(2)

    vm.removeDocumentFromActiveDossier(policyItem)
    settle()
    assertThat(vm.uiState.value.activeDossier?.fileCount).isEqualTo(1)

    // Removing the last file closes detail and removes the dossier.
    vm.removeDocumentFromActiveDossier(vm.uiState.value.activeDossier!!.files.single())
    settle()
    assertThat(vm.uiState.value.activeDossier).isNull()
    assertThat(vm.uiState.value.dossiers).isEmpty()
    assertThat(leaseId.relativePath).isNotEmpty()
  }

  @Test
  fun mergeDossiers_fromLensTracksAutoNamePreservesEditDeduplicatesAndKeepsPinned() {
    val docA = DocumentId("Download/a.pdf")
    val docB = DocumentId("Documents/b.pdf")
    val docC = DocumentId("Download/c.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "Taxes", documentIds = listOf(docA, docB), isPinned = false),
      Dossier(id = "dos-2", name = "Receipts", documentIds = listOf(docB), isPinned = true),
      Dossier(id = "dos-3", name = "Archive", documentIds = listOf(docC), isPinned = false),
    )
    val vm = createViewModel()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()

    vm.openMergeDossiersSheet()
    assertThat(vm.uiState.value.mergeDossiers?.selectedIds).isEmpty()
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEmpty()

    // Auto-filled name follows the first selected collection until manually edited.
    vm.toggleMergeDossierSelection("dos-1")
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("Taxes")
    vm.toggleMergeDossierSelection("dos-2")
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("Taxes")
    vm.toggleMergeDossierSelection("dos-1")
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("Receipts")

    // Manual edit persists across subsequent toggles.
    vm.toggleMergeDossierSelection("dos-1")
    vm.updateMergeDossiersName("  Finance 2026  ")
    vm.toggleMergeDossierSelection("dos-3")
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("  Finance 2026  ")
    assertThat(vm.uiState.value.mergeDossiers?.hasEditedName).isTrue()

    vm.confirmMergeDossiers()
    settle()

    assertThat(vm.uiState.value.mergeDossiers).isNull()
    val merged = vm.uiState.value.dossiers.single()
    assertThat(merged.name).isEqualTo("Finance 2026")
    assertThat(merged.isPinned).isTrue()
    assertThat(merged.fileCount).isEqualTo(3)
    assertThat(merged.files.map { it.relativePath })
      .containsExactly(docB.relativePath, docA.relativePath, docC.relativePath)
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Merged 3 collections into Finance 2026")
  }

  @Test
  fun mergeDossiers_fromActiveDetailPreservesActiveIdResetsFilterAndSelection() {
    val docA = DocumentId("Download/Lease_2027.pdf")
    val docB = DocumentId("Documents/Policy_Original.pdf")
    val docC = DocumentId("Download/Notes.txt")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-first", name = "First", documentIds = listOf(docA)),
      Dossier(id = "dos-active", name = "Active", documentIds = listOf(docB, docC)),
    )
    val vm = createViewModel()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()

    vm.openDossier("dos-active")
    vm.selectDossierFilter(DossierFilter.ByType(FileTypeCategory.PDFS))
    val activePdf = vm.uiState.value.activeDossier!!.files.first { it.relativePath == docB.relativePath }
    vm.startSelection(activePdf)

    vm.openMergeDossiersSheet(initialDossierId = "dos-active")
    val mergeState = vm.uiState.value.mergeDossiers!!
    assertThat(mergeState.anchorDossierId).isEqualTo("dos-active")
    assertThat(mergeState.selectedIds).containsExactly("dos-active")
    assertThat(mergeState.targetName).isEqualTo("Active")

    vm.toggleMergeDossierSelection("dos-first")
    vm.updateMergeDossiersName("Combined Active")
    vm.confirmMergeDossiers()
    settle()

    val state = vm.uiState.value
    assertThat(state.activeDossierId).isEqualTo("dos-active")
    assertThat(state.activeDossier?.name).isEqualTo("Combined Active")
    assertThat(state.activeDossier?.fileCount).isEqualTo(3)
    assertThat(state.activeDossierFilter).isEqualTo(DossierFilter.All)
    assertThat(state.selectedPaths).isEmpty()
    assertThat((state.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Merged 2 collections into Combined Active")
  }

  @Test
  fun mergeDossiers_guardsRejectInvalidRequestsAndHandleLiveRemovalAndRepoRejection() {
    val docA = DocumentId("Download/a.pdf")
    val docB = DocumentId("Download/b.pdf")
    val docC = DocumentId("Download/c.pdf")

    // Fewer than 2 collections prevents opening the sheet.
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-only", name = "Only", documentIds = listOf(docA)),
    )
    val vm = createViewModel()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()
    vm.openMergeDossiersSheet()
    assertThat(vm.uiState.value.mergeDossiers).isNull()

    // Fewer than 2 selected rejects cleanly.
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "One", documentIds = listOf(docA)),
      Dossier(id = "dos-2", name = "Two", documentIds = listOf(docB)),
      Dossier(id = "dos-3", name = "Three", documentIds = listOf(docC)),
    )
    settle()
    vm.openMergeDossiersSheet("dos-1")
    vm.confirmMergeDossiers()
    assertThat(vm.uiState.value.mergeDossiers).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Select at least 2 collections to merge")

    // Blank name rejects cleanly.
    vm.openMergeDossiersSheet("dos-1")
    vm.toggleMergeDossierSelection("dos-2")
    vm.updateMergeDossiersName("   ")
    vm.confirmMergeDossiers()
    assertThat(vm.uiState.value.mergeDossiers).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Collection name cannot be empty")

    // Live removal of selected collection prunes it and updates default name; <2 remaining dismisses sheet.
    vm.openMergeDossiersSheet("dos-1")
    vm.toggleMergeDossierSelection("dos-2")
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("One")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-2", name = "Two", documentIds = listOf(docB)),
      Dossier(id = "dos-3", name = "Three", documentIds = listOf(docC)),
    )
    settle()
    assertThat(vm.uiState.value.mergeDossiers?.anchorDossierId).isNull()
    assertThat(vm.uiState.value.mergeDossiers?.selectedIds).containsExactly("dos-2")
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("Two")

    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-2", name = "Two", documentIds = listOf(docB)),
    )
    settle()
    assertThat(vm.uiState.value.mergeDossiers).isNull()

    // Repository IllegalArgumentException maps to snackbar error without crashing.
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-2", name = "Two", documentIds = listOf(docB)),
      Dossier(id = "dos-3", name = "Three", documentIds = listOf(docC)),
    )
    settle()
    vm.openMergeDossiersSheet("dos-2")
    vm.toggleMergeDossierSelection("dos-3")
    fakeDossiers.onBeforeMerge = { _, _ -> throw IllegalArgumentException("Concurrent removal") }
    vm.confirmMergeDossiers()
    settle()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Could not merge selected collections")
    fakeDossiers.onBeforeMerge = null

    // Background rename refreshes unedited default name, but preserves manual edits.
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "One", documentIds = listOf(docA)),
      Dossier(id = "dos-2", name = "Two", documentIds = listOf(docB)),
      Dossier(id = "dos-3", name = "Three", documentIds = listOf(docC)),
    )
    settle()
    vm.openMergeDossiersSheet("dos-1")
    vm.toggleMergeDossierSelection("dos-2")
    fakeDossiers.dossiersFlow.value = fakeDossiers.dossiersFlow.value.map {
      if (it.id == "dos-1") it.copy(name = "Renamed One") else it
    }
    settle()
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("Renamed One")

    vm.updateMergeDossiersName("Custom Name")
    fakeDossiers.dossiersFlow.value = fakeDossiers.dossiersFlow.value.map {
      if (it.id == "dos-1") it.copy(name = "Renamed Again") else it
    }
    settle()
    assertThat(vm.uiState.value.mergeDossiers?.targetName).isEqualTo("Custom Name")

    // Stale 3-collection merge where 1 source vanishes concurrently fails atomically.
    vm.toggleMergeDossierSelection("dos-3")
    fakeDossiers.onBeforeMerge = { _, _ ->
      fakeDossiers.dossiersFlow.value = fakeDossiers.dossiersFlow.value.filterNot { it.id == "dos-3" }
    }
    vm.confirmMergeDossiers()
    settle()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Could not merge selected collections")
    assertThat(fakeDossiers.dossiersFlow.value.map { it.id }).containsExactly("dos-1", "dos-2")
    fakeDossiers.onBeforeMerge = null
  }

  @Test
  fun mergeDossiers_continuesOnAppScopeWhenViewModelClearsMidWrite() {
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "One", documentIds = listOf(DocumentId("Download/a.pdf"))),
      Dossier(id = "dos-2", name = "Two", documentIds = listOf(DocumentId("Download/b.pdf"))),
    )
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val writeFinished = CountDownLatch(1)
    fakeDossiers.onBeforeMerge = { _, _ ->
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish dossier merge" }
    }
    fakeDossiers.onAfterMerge = { writeFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = ViewModelStore()
    try {
      val created = createViewModel(fileStorage = fakeStorage, appScope = appScope)
      val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = created as T
      }
      val vm = ViewModelProvider(store, factory)[FilesViewModel::class.java]
      vm.selectLens(FilesLens.DOSSIERS)
      settle()

      vm.openMergeDossiersSheet("dos-1")
      vm.toggleMergeDossierSelection("dos-2")
      vm.updateMergeDossiersName("Merged")
      vm.confirmMergeDossiers()

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      store.clear()

      allowWriteToFinish.countDown()
      assertThat(writeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(fakeDossiers.dossiersFlow.value).hasSize(1)
      assertThat(fakeDossiers.dossiersFlow.value.single().name).isEqualTo("Merged")
      assertThat(vm.uiState.value.snackbarEvent).isNull()
    } finally {
      allowWriteToFinish.countDown()
      store.clear()
      appScope.cancel()
    }
  }

  @Test
  fun confirmDeleteDossier_trashesAllFilesIgnoringFilterClosesDossierAndUndoRestores() {
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    val ticketId = DocumentId("Pictures/Screenshots/Ticket.png")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-mix", name = "Trip", documentIds = listOf(leaseId, ticketId), isPinned = false),
    )
    val vm = createViewModel()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()

    val dossier = vm.uiState.value.dossiers.single()
    vm.openDossier(dossier.id)
    vm.selectDossierFilter(DossierFilter.ByType(FileTypeCategory.PDFS))
    vm.openDeleteDossierDialog(dossier)
    assertThat(vm.uiState.value.deleteDossierTarget?.id).isEqualTo("dos-mix")

    vm.confirmDeleteDossier(dossier.id)
    assertThat(vm.uiState.value.deleteDossierTarget).isNull()
    assertThat(vm.uiState.value.activeDossierId).isNull()
    assertThat(vm.uiState.value.dossiers).isEmpty()
    settle()

    assertThat(File(storageRoot, leaseId.relativePath).exists()).isFalse()
    assertThat(File(storageRoot, ticketId.relativePath).exists()).isFalse()
    val undoEvent = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    assertThat(undoEvent.trashedItems.map { it.first }).containsExactly(leaseId, ticketId)

    vm.undoTrash(undoEvent.trashedItems, undoEvent.resolvedInsightIds)
    settle()
    assertThat(File(storageRoot, leaseId.relativePath).exists()).isTrue()
    assertThat(File(storageRoot, ticketId.relativePath).exists()).isTrue()
  }

  @Test
  fun trashSelectedItems_clearsSelectionAndRemovesItemsAtomicallyInSingleUiStateEmission() {
    val queued = mutableListOf<Runnable>()
    val pausedProjectorDispatcher = object : CoroutineDispatcher() {
      override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
        queued.add(block)
      }
    }
    val vm = createViewModel(defaultDispatcher = pausedProjectorDispatcher)
    vm.navigateToDirectory(File(storageRoot, "Download"))
    // Drain initial directory projection so files are loaded.
    while (queued.isNotEmpty()) {
      queued.removeAt(0).run()
    }
    settle()
    while (queued.isNotEmpty()) {
      queued.removeAt(0).run()
    }

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
    vm.startSelection(lease)
    vm.toggleSelection(notes)
    val emissions = mutableListOf<FilesUiState>()
    val collectorJob = testAppScope.launch(Dispatchers.Unconfined) {
      vm.uiState.collect { emissions.add(it) }
    }
    try {
      vm.trashSelectedItems()
      // Before the queued projector runs, selection is cleared AND items are already gone.
      val latest = vm.uiState.value
      assertThat(latest.selectedPaths).isEmpty()
      assertThat(latest.files.map { it.name }).doesNotContain("Lease_2027.pdf")
      assertThat(latest.files.map { it.name }).doesNotContain("Notes.txt")
      assertThat(
        emissions.drop(1).none { emitted ->
          emitted.selectedPaths.isEmpty() && emitted.files.any { it.name == "Lease_2027.pdf" || it.name == "Notes.txt" }
        },
      ).isTrue()

      while (queued.isNotEmpty()) {
        queued.removeAt(0).run()
      }
      settle()
    } finally {
      collectorJob.cancel()
    }
  }

  @Test
  fun externalDossierNavigation_opensTargetDossierAndDossiersLens() {
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-lease", name = "Apartment", documentIds = listOf(leaseId), isPinned = true),
    )
    val vm = createViewModel()
    settle()

    vm.openDossierFromExternal("dos-lease")
    settle()
    assertThat(vm.uiState.value.activeLens).isEqualTo(FilesLens.DOSSIERS)
    assertThat(vm.uiState.value.activeDossierId).isEqualTo("dos-lease")
    assertThat(vm.uiState.value.activeDossier?.name).isEqualTo("Apartment")

    vm.openDossiersLens()
    settle()
    assertThat(vm.uiState.value.activeLens).isEqualTo(FilesLens.DOSSIERS)
    assertThat(vm.uiState.value.activeDossierId).isNull()
  }

  @Test
  fun renameMoveCopy_updatesFilesystemAndPickerGuards() {
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
    vm.confirmRename(notes, "Notes_Renamed.txt")
    settle()
    val renamed = vm.uiState.value.files.first { it.name == "Notes_Renamed.txt" }

    vm.openFolderPicker(renamed, FolderPickerMode.MOVE)
    settle()
    assertThat(vm.uiState.value.folderPicker?.canConfirmHere).isFalse()

    val taxDir = File(storageRoot, "Download/Tax Returns")
    vm.navigateFolderPicker(taxDir)
    settle()
    assertThat(vm.uiState.value.folderPicker?.canConfirmHere).isTrue()
    vm.confirmFolderPicker()
    settle()
    assertThat(File(taxDir, "Notes_Renamed.txt").isFile).isTrue()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.openFolderPicker(lease, FolderPickerMode.COPY)
    settle()
    assertThat(vm.uiState.value.folderPicker?.canConfirmHere).isTrue()
    vm.confirmFolderPicker()
    settle()
    assertThat(File(storageRoot, "Download/Lease_2027 (1).pdf").isFile).isTrue()
  }

  @Test
  fun trashUndoRestoreAndEmptyTrash_workEndToEnd() {
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.trashItem(lease)
    settle()

    val snackbar = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    assertThat(snackbar.trashedItems.single().second).isEqualTo("Lease_2027.pdf")
    assertThat(File(storageRoot, "Download/Lease_2027.pdf").exists()).isFalse()

    vm.undoTrash(snackbar.trashedItems)
    settle()
    assertThat(File(storageRoot, "Download/Lease_2027.pdf").isFile).isTrue()

    vm.trashItem(lease)
    settle()
    vm.selectLens(FilesLens.TRASH)
    settle()
    vm.requestEmptyTrash()
    assertThat(vm.uiState.value.showEmptyTrashDialog).isTrue()
    vm.confirmEmptyTrash()
    settle()
    assertThat(vm.uiState.value.trashedItems).isEmpty()
  }

  @Test
  fun typesLens_groupsFilesAndSupportsDrilldownAndBack() {
    val vm = createViewModel()
    settle()

    vm.selectLens(FilesLens.TYPES)
    settle()
    assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount).isEqualTo(3)
    vm.selectType(FileTypeCategory.IMAGES)
    settle()
    assertThat(vm.uiState.value.typeFiles.map { it.name }).containsExactly("Ticket.png")
    assertThat(vm.navigateUp()).isTrue()
    assertThat(vm.uiState.value.selectedType).isNull()
  }

  @Test
  fun computeTrashDaysRemaining_clampsWithinRetentionWindow() {
    assertThat(computeTrashDaysRemaining(nowMillis, nowMillis)).isEqualTo(30)
    assertThat(computeTrashDaysRemaining(nowMillis - TimeUnit.DAYS.toMillis(14), nowMillis)).isEqualTo(16)
    assertThat(computeTrashDaysRemaining(nowMillis - TimeUnit.DAYS.toMillis(40), nowMillis)).isEqualTo(0)
    assertThat(computeTrashDaysRemaining(nowMillis + TimeUnit.DAYS.toMillis(2), nowMillis)).isEqualTo(30)
  }

  @Test
  fun trashFile_continuesOnAppScopeWhenViewModelClearsMidWrite() {
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val writeFinished = CountDownLatch(1)
    fakeStorage.onBeforeTrash = {
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish trash write" }
    }
    fakeStorage.onAfterTrash = { writeFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = ViewModelStore()
    try {
      val created = createViewModel(fileStorage = fakeStorage, appScope = appScope)
      val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = created as T
      }
      val vm = ViewModelProvider(store, factory)[FilesViewModel::class.java]
      vm.navigateToDirectory(File(storageRoot, "Download"))
      settle()

      val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
      vm.trashItem(lease)

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      // Clearing the ViewModelStore cancels viewModelScope while the trash write is in flight.
      store.clear()

      allowWriteToFinish.countDown()
      assertThat(writeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(File(storageRoot, "Download/Lease_2027.pdf").exists()).isFalse()
      assertThat(File(trashDir, "Lease_2027.pdf").isFile).isTrue()
      assertThat(vm.uiState.value.snackbarEvent).isNull()
    } finally {
      allowWriteToFinish.countDown()
      store.clear()
      appScope.cancel()
    }
  }

  @Test
  fun batchTrash_completesAllItemsOnAppScopeWhenViewModelClearsMidFirstWrite() {
    val firstWriteStarted = CountDownLatch(1)
    val allowWritesToFinish = CountDownLatch(1)
    val bothWritesFinished = CountDownLatch(2)
    fakeStorage.onBeforeTrash = {
      firstWriteStarted.countDown()
      check(allowWritesToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish batch trash" }
    }
    fakeStorage.onAfterTrash = { bothWritesFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = ViewModelStore()
    try {
      val created = createViewModel(fileStorage = fakeStorage, appScope = appScope)
      val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = created as T
      }
      val vm = ViewModelProvider(store, factory)[FilesViewModel::class.java]
      vm.navigateToDirectory(File(storageRoot, "Download"))
      settle()

      val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
      val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
      vm.startSelection(lease)
      vm.toggleSelection(notes)
      vm.trashSelectedItems()

      assertThat(firstWriteStarted.await(5, TimeUnit.SECONDS)).isTrue()
      store.clear()

      allowWritesToFinish.countDown()
      assertThat(bothWritesFinished.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(File(storageRoot, "Download/Lease_2027.pdf").exists()).isFalse()
      assertThat(File(storageRoot, "Download/Notes.txt").exists()).isFalse()
      assertThat(File(trashDir, "Lease_2027.pdf").isFile).isTrue()
      assertThat(File(trashDir, "Notes.txt").isFile).isTrue()
      assertThat(vm.uiState.value.snackbarEvent).isNull()
    } finally {
      allowWritesToFinish.countDown()
      store.clear()
      appScope.cancel()
    }
  }

  @Test
  fun createDossierWithDocument_continuesOnAppScopeWhenViewModelClearsMidWrite() {
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val writeFinished = CountDownLatch(1)
    fakeDossiers.onBeforeCreate = {
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish dossier create" }
    }
    fakeDossiers.onAfterCreate = { writeFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = ViewModelStore()
    try {
      val created = createViewModel(fileStorage = fakeStorage, appScope = appScope)
      val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = created as T
      }
      val vm = ViewModelProvider(store, factory)[FilesViewModel::class.java]
      vm.navigateToDirectory(File(storageRoot, "Download"))
      settle()

      val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
      vm.createDossierWithDocument("Apartment", lease)

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      store.clear()

      allowWriteToFinish.countDown()
      assertThat(writeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(fakeDossiers.dossiersFlow.value).hasSize(1)
      assertThat(fakeDossiers.dossiersFlow.value.single().name).isEqualTo("Apartment")
      assertThat(vm.uiState.value.snackbarEvent).isNull()
    } finally {
      allowWriteToFinish.countDown()
      store.clear()
      appScope.cancel()
    }
  }

  @Test
  fun trashItem_removesItemImmediatelyAcrossFoldersTypesDossiersAndTrashBeforeWriteFinishes() {
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val writeFinished = CountDownLatch(1)
    fakeStorage.onBeforeTrash = {
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting for trash write" }
    }
    fakeStorage.onAfterTrash = { writeFinished.countDown() }

    val leaseId = DocumentId("Download/Lease_2027.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-lease", name = "Lease", documentIds = listOf(leaseId)),
    )

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val vm = createViewModel(appScope = appScope)
      vm.navigateToDirectory(File(storageRoot, "Download"))
      settle()
      vm.selectType(FileTypeCategory.PDFS)
      settle()

      val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
      val initialPdfCount = vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount
      vm.openDossier("dos-lease")
      vm.trashItem(lease)

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      // Before disk write finishes, item is already gone from Folders, Types, Dossiers, and present in Trash.
      assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Lease_2027.pdf")
      assertThat(vm.uiState.value.typeFiles.map { it.name }).doesNotContain("Lease_2027.pdf")
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount)
        .isEqualTo(initialPdfCount - 1)
      assertThat(vm.uiState.value.dossiers).isEmpty()
      assertThat(vm.uiState.value.activeDossierId).isNull()
      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName }).containsExactly("Lease_2027.pdf")
      assertThat(vm.uiState.value.snackbarEvent).isNull()

      allowWriteToFinish.countDown()
      assertThat(writeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      val deadline = System.currentTimeMillis() + 5_000L
      while (vm.uiState.value.snackbarEvent == null && System.currentTimeMillis() < deadline) {
        settle()
        Thread.sleep(10L)
      }
      assertThat(vm.uiState.value.snackbarEvent).isInstanceOf(FilesSnackbarEvent.UndoTrash::class.java)
    } finally {
      allowWriteToFinish.countDown()
      appScope.cancel()
    }
  }

  @Test
  fun trashItem_removesFolderImmediatelyFromFoldersBeforeWriteFinishes() {
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val writeFinished = CountDownLatch(1)
    fakeStorage.onBeforeTrash = {
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting for folder trash write" }
    }
    fakeStorage.onAfterTrash = { writeFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val vm = createViewModel(appScope = appScope)
      vm.navigateToDirectory(File(storageRoot, "Download"))
      settle()

      val taxFolder = vm.uiState.value.folders.first { it.name == "Tax Returns" }
      vm.trashItem(taxFolder)

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(vm.uiState.value.folders.map { it.name }).doesNotContain("Tax Returns")
      assertThat(vm.uiState.value.trashedItems.single().document.isDirectory).isTrue()
      assertThat(vm.uiState.value.trashedItems.single().document.displayName).isEqualTo("Tax Returns")

      allowWriteToFinish.countDown()
      assertThat(writeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      val deadline = System.currentTimeMillis() + 5_000L
      while (vm.uiState.value.snackbarEvent == null && System.currentTimeMillis() < deadline) {
        settle()
        Thread.sleep(10L)
      }
      assertThat(vm.uiState.value.snackbarEvent).isInstanceOf(FilesSnackbarEvent.UndoTrash::class.java)
    } finally {
      allowWriteToFinish.countDown()
      appScope.cancel()
    }
  }

  @Test
  fun trashItem_rollsBackWhenStorageWriteThrowsIoException() {
    fakeStorage.onBeforeTrash = { throw java.io.IOException("disk read-only") }
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.trashItem(lease)
    settle()

    assertThat(vm.uiState.value.files.map { it.name }).contains("Lease_2027.pdf")
    assertThat(vm.uiState.value.trashedItems).isEmpty()
    assertThat(vm.uiState.value.snackbarEvent).isInstanceOf(FilesSnackbarEvent.Message::class.java)
  }

  @Test
  fun restoreTrashedDocument_removesFromTrashImmediatelyAndRestoresToLists() {
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    vm.selectType(FileTypeCategory.PDFS)
    settle()
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-lease", name = "Lease", documentIds = listOf(leaseId)),
    )
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.trashItem(lease)
    settle()
    val trashedEntry = vm.uiState.value.trashedItems.single()

    val restoreStarted = CountDownLatch(1)
    val allowRestore = CountDownLatch(1)
    val restoreFinished = CountDownLatch(1)
    fakeStorage.onBeforeRestore = {
      restoreStarted.countDown()
      check(allowRestore.await(5, TimeUnit.SECONDS)) { "Timed out waiting for restore" }
    }
    fakeStorage.onAfterRestore = { restoreFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val restoreVm = createViewModel(appScope = appScope)
      restoreVm.selectType(FileTypeCategory.PDFS)
      restoreVm.navigateToDirectory(File(storageRoot, "Download"))
      settle()
      restoreVm.restoreTrashedDocument(trashedEntry)

      assertThat(restoreStarted.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(restoreVm.uiState.value.trashedItems).isEmpty()

      allowRestore.countDown()
      assertThat(restoreFinished.await(5, TimeUnit.SECONDS)).isTrue()
      val deadline = System.currentTimeMillis() + 5_000L
      while (restoreVm.uiState.value.snackbarEvent == null && System.currentTimeMillis() < deadline) {
        settle()
        Thread.sleep(10L)
      }
      assertThat(restoreVm.uiState.value.files.map { it.name }).contains("Lease_2027.pdf")
      assertThat(restoreVm.uiState.value.typeFiles.map { it.name }).contains("Lease_2027.pdf")
      assertThat(restoreVm.uiState.value.dossiers.map { it.name }).contains("Lease")
    } finally {
      allowRestore.countDown()
      appScope.cancel()
    }
  }

  @Test
  fun confirmEmptyTrash_clearsTrashImmediatelyBeforePurgeFinishesAndHidesFromDossiers() {
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-lease", name = "Lease", documentIds = listOf(leaseId)),
    )
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.trashItem(lease)
    settle()
    assertThat(vm.uiState.value.trashedItems).hasSize(1)

    val purgeStarted = CountDownLatch(1)
    val allowPurge = CountDownLatch(1)
    val purgeFinished = CountDownLatch(1)
    fakeStorage.onBeforePurge = {
      purgeStarted.countDown()
      check(allowPurge.await(5, TimeUnit.SECONDS)) { "Timed out waiting for purge" }
    }
    fakeStorage.onAfterPurge = { purgeFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val purgeVm = createViewModel(appScope = appScope)
      settle()
      purgeVm.requestEmptyTrash()
      purgeVm.confirmEmptyTrash()

      assertThat(purgeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(purgeVm.uiState.value.trashedItems).isEmpty()
      assertThat(purgeVm.uiState.value.totalTrashBytes).isEqualTo(0L)
      assertThat(purgeVm.uiState.value.dossiers).isEmpty()

      allowPurge.countDown()
      assertThat(purgeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      val deadline = System.currentTimeMillis() + 5_000L
      while (purgeVm.uiState.value.snackbarEvent == null && System.currentTimeMillis() < deadline) {
        settle()
        Thread.sleep(10L)
      }
      assertThat(purgeVm.uiState.value.dossiers).isEmpty()
    } finally {
      allowPurge.countDown()
      appScope.cancel()
    }
  }

  @Test
  fun confirmEmptyTrash_doesNotFlashItemsBackInWhenLiveTrashWatcherFiresMidPurge() {
    File(storageRoot, "Download/Tax Returns/nested.txt").writeText("nested")
    val seedVm = createViewModel()
    seedVm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    seedVm.trashItem(seedVm.uiState.value.folders.first { it.name == "Tax Returns" })
    seedVm.trashItem(seedVm.uiState.value.files.first { it.name == "Lease_2027.pdf" })
    seedVm.trashItem(seedVm.uiState.value.files.first { it.name == "Notes.txt" })
    settle()

    val firstEntryPurged = CountDownLatch(1)
    val allowRest = CountDownLatch(1)
    val purgeFinished = CountDownLatch(1)
    fakeStorage.onAfterPurgeEntry = {
      if (firstEntryPurged.count == 1L) {
        firstEntryPurged.countDown()
        check(allowRest.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish purge" }
      }
    }
    fakeStorage.onAfterPurge = { purgeFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val vm = createViewModel(appScope = appScope)
    vm.selectLens(FilesLens.TRASH)
    settle()
    val recorded = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
    val sub = testAppScope.launch {
      vm.uiState.collect { state ->
        recorded.add(state.trashedItems.map { it.document.displayName })
      }
    }
    try {
      settle()
      assertThat(vm.uiState.value.trashedItems).hasSize(3)
      recorded.clear()

      vm.confirmEmptyTrash()
      assertThat(firstEntryPurged.await(5, TimeUnit.SECONDS)).isTrue()
      settle()

      fakeStorageObserver.emitDirectoryChange(trashDir)
      vm.refresh()
      vm.selectLens(FilesLens.TRASH)
      settle()
      assertThat(recorded.all { it.isEmpty() }).isTrue()

      allowRest.countDown()
      assertThat(purgeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      awaitUntil { vm.uiState.value.snackbarEvent is FilesSnackbarEvent.Message }
      fakeStorageObserver.emitDirectoryChange(trashDir)
      settle()

      assertThat(recorded.all { it.isEmpty() }).isTrue()
      assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
        .isEqualTo("Deleted 3 items")
    } finally {
      allowRest.countDown()
      sub.cancel()
      appScope.cancel()
    }
  }

  @Test
  fun confirmEmptyTrash_discardsStaleLoadTrashStartedBeforeEmptyAndRearmsWatcherAfter() {
    val seedVm = createViewModel()
    seedVm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    seedVm.trashItem(seedVm.uiState.value.files.first { it.name == "Lease_2027.pdf" })
    settle()

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val vm = createViewModel(appScope = appScope)
    vm.selectLens(FilesLens.TRASH)
    settle()
    val recorded = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
    val sub = testAppScope.launch {
      vm.uiState.collect { state ->
        recorded.add(state.trashedItems.map { it.document.displayName })
      }
    }
    val releaseStaleRead = CompletableDeferred<Unit>()
    try {
      settle()
      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName })
        .containsExactly("Lease_2027.pdf")

      val staleReadCaptured = CountDownLatch(1)
      fakeStorage.onAfterListTrash = {
        staleReadCaptured.countDown()
        withContext(NonCancellable) { releaseStaleRead.await() }
      }
      vm.selectLens(FilesLens.TRASH)
      settle()
      assertThat(staleReadCaptured.count).isEqualTo(0L)

      recorded.clear()
      fakeStorage.onAfterListTrash = null
      val startsBefore = fakeStorageObserver.watchStartCount(trashDir)
      fakeStorage.onAfterPurge = {
        fakeStorageObserver.emitDirectoryChangeAndClose(trashDir)
      }

      vm.confirmEmptyTrash()
      awaitUntil { vm.uiState.value.snackbarEvent is FilesSnackbarEvent.Message }
      releaseStaleRead.complete(Unit)
      settle()

      assertThat(recorded.all { it.isEmpty() }).isTrue()
      assertThat(fakeStorageObserver.watchStartCount(trashDir)).isGreaterThan(startsBefore)
      assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(trashDir.canonicalFile)

      fakeStorage.injectExternalTrashEntry(
        TrashedDocument(
          id = DocumentId("Download/AfterEmpty.pdf"),
          displayName = "AfterEmpty.pdf",
          originalPath = "Download/AfterEmpty.pdf",
          trashedAtEpochMillis = nowMillis,
          sizeBytes = 64L,
        ),
      )
      fakeStorageObserver.emitDirectoryChange(trashDir)
      settle()
      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName })
        .containsExactly("AfterEmpty.pdf")
    } finally {
      releaseStaleRead.complete(Unit)
      sub.cancel()
      appScope.cancel()
    }
  }

  @Test
  fun confirmEmptyTrash_deduplicatesDoubleConfirmAndPreservesItemTrashedConcurrently() {
    val seedVm = createViewModel()
    seedVm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    seedVm.trashItem(seedVm.uiState.value.files.first { it.name == "Lease_2027.pdf" })
    settle()

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val vm = createViewModel(appScope = appScope)
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
    vm.selectLens(FilesLens.TRASH)
    settle()

    val recorded = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
    val sub = testAppScope.launch {
      vm.uiState.collect { state ->
        recorded.add(state.trashedItems.map { it.document.displayName })
      }
    }
    val firstPurged = CountDownLatch(1)
    val allowPurge = CountDownLatch(1)
    val purgeFinished = CountDownLatch(1)
    val notesTrashed = CountDownLatch(1)
    try {
      settle()
      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName })
        .containsExactly("Lease_2027.pdf")
      recorded.clear()

      fakeStorage.onAfterPurgeEntry = {
        firstPurged.countDown()
        check(allowPurge.await(5, TimeUnit.SECONDS)) { "Timed out waiting for purge" }
      }
      fakeStorage.onAfterPurge = { purgeFinished.countDown() }
      fakeStorage.onAfterTrash = { id ->
        if (id.relativePath == "Download/Notes.txt") notesTrashed.countDown()
      }

      vm.confirmEmptyTrash()
      assertThat(firstPurged.await(5, TimeUnit.SECONDS)).isTrue()
      vm.confirmEmptyTrash()
      assertThat(fakeStorage.emptyTrashCount).isEqualTo(1)

      vm.trashItem(notes)
      assertThat(notesTrashed.await(5, TimeUnit.SECONDS)).isTrue()
      settle()

      allowPurge.countDown()
      assertThat(purgeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      awaitUntil { vm.uiState.value.snackbarEvent is FilesSnackbarEvent.Message }
      fakeStorageObserver.emitDirectoryChange(trashDir)
      settle()

      assertThat(fakeStorage.emptyTrashCount).isEqualTo(1)
      assertThat(recorded.none { "Lease_2027.pdf" in it }).isTrue()
      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName })
        .containsExactly("Notes.txt")
    } finally {
      allowPurge.countDown()
      sub.cancel()
      appScope.cancel()
    }
  }

  @Test
  fun folderTrashUndoRestoreAndEmptyTrash_workEndToEnd() {
    val nestedFile = File(storageRoot, "Download/Tax Returns/return-2026.txt").apply {
      writeText("tax return data")
    }
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val taxFolder = vm.uiState.value.folders.first { it.name == "Tax Returns" }
    assertThat(taxFolder.documentId).isEqualTo(DocumentId("Download/Tax Returns"))

    // Trash non-empty folder and verify undo snackbar + trash metadata + index sync.
    vm.trashItem(taxFolder)
    settle()
    val snackbar = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    assertThat(snackbar.trashedItems).containsExactly(DocumentId("Download/Tax Returns") to "Tax Returns")
    assertThat(File(storageRoot, "Download/Tax Returns").exists()).isFalse()
    assertThat(syncTriggerCount).isEqualTo(1)

    val trashedEntry = vm.uiState.value.trashedItems.single()
    assertThat(trashedEntry.document.isDirectory).isTrue()
    assertThat(trashedEntry.document.sizeBytes).isEqualTo("tax return data".length.toLong())
    assertThat(trashedEntry.documentType).isEqualTo(DocumentType.OTHER)

    // Undo restores the folder and nested file.
    vm.undoTrash(snackbar.trashedItems)
    settle()
    assertThat(nestedFile.readText()).isEqualTo("tax return data")
    assertThat(syncTriggerCount).isEqualTo(2)

    // Trash again, restore from Trash lens, then trash and empty Trash permanently.
    vm.trashItem(taxFolder)
    settle()
    vm.selectLens(FilesLens.TRASH)
    settle()
    vm.restoreTrashedDocument(vm.uiState.value.trashedItems.single())
    settle()
    assertThat(nestedFile.readText()).isEqualTo("tax return data")
    assertThat(syncTriggerCount).isEqualTo(4)

    vm.trashItem(taxFolder)
    settle()
    vm.selectLens(FilesLens.TRASH)
    settle()
    vm.confirmEmptyTrash()
    settle()
    assertThat(vm.uiState.value.trashedItems).isEmpty()
    assertThat(File(trashDir, "Tax Returns").exists()).isFalse()
  }

  @Test
  fun multiSelect_folderOnlyAndMixedSelectionsTrashAndUndoBoth() {
    File(storageRoot, "Download/Tax Returns/nested.txt").writeText("inside folder")
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val taxFolder = vm.uiState.value.folders.first { it.name == "Tax Returns" }
    val notesFile = vm.uiState.value.files.first { it.name == "Notes.txt" }

    // Folder-only selection disables Share capability while keeping Trash enabled.
    vm.startSelection(taxFolder)
    assertThat(vm.uiState.value.hasSelectedFiles).isFalse()
    assertThat(vm.uiState.value.hasTrashableSelection).isTrue()
    vm.trashSelectedItems()
    settle()
    assertThat(File(storageRoot, "Download/Tax Returns").exists()).isFalse()
    val folderUndo = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    vm.undoTrash(folderUndo.trashedItems)
    settle()
    assertThat(File(storageRoot, "Download/Tax Returns/nested.txt").readText()).isEqualTo("inside folder")

    // Mixed folder + file selection trashes and restores both together.
    val refreshedFolder = vm.uiState.value.folders.first { it.name == "Tax Returns" }
    vm.startSelection(refreshedFolder)
    vm.toggleSelection(notesFile)
    assertThat(vm.uiState.value.hasSelectedFiles).isTrue()
    assertThat(vm.uiState.value.hasTrashableSelection).isTrue()
    vm.trashSelectedItems()
    settle()
    assertThat(File(storageRoot, "Download/Tax Returns").exists()).isFalse()
    assertThat(File(storageRoot, "Download/Notes.txt").exists()).isFalse()
    val mixedUndo = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    assertThat(mixedUndo.trashedItems).hasSize(2)
    vm.undoTrash(mixedUndo.trashedItems)
    settle()
    assertThat(File(storageRoot, "Download/Tax Returns/nested.txt").readText()).isEqualTo("inside folder")
    assertThat(File(storageRoot, "Download/Notes.txt").readText()).isEqualTo("notes")
  }

  @Test
  fun dossierMutations_rejectDirectoryItemsEvenWithDocumentId() {
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    val taxFolder = vm.uiState.value.folders.first { it.name == "Tax Returns" }
    assertThat(taxFolder.documentId).isNotNull()

    vm.createDossierWithDocument("Apartment", lease)
    settle()
    val existingId = fakeDossiers.dossiersFlow.value.single().id

    vm.createDossierWithDocument("ShouldNotExist", taxFolder)
    settle()
    assertThat(fakeDossiers.dossiersFlow.value).hasSize(1)

    vm.addDocumentToExistingDossier(existingId, taxFolder)
    settle()
    assertThat(fakeDossiers.dossiersFlow.value.single().documentIds).containsExactly(lease.documentId)
  }

  @Test
  fun computeFolderSizes_accumulatesAncestorsIgnoresRootAndZeroByteFiles() {
    assertThat(computeFolderSizes(emptyList())).isEmpty()

    val docs = listOf(
      DocumentMetadata(DocumentId("root.txt"), "root.txt", DocumentType.TEXT, 50L, nowMillis),
      DocumentMetadata(DocumentId("Empty/zero.txt"), "zero.txt", DocumentType.TEXT, 0L, nowMillis),
      DocumentMetadata(DocumentId("Docs/a.pdf"), "a.pdf", DocumentType.PDF, 100L, nowMillis),
      DocumentMetadata(DocumentId("Docs/Sub/b.pdf"), "b.pdf", DocumentType.PDF, 250L, nowMillis),
      DocumentMetadata(DocumentId("Docs/Sub/Deep/c.pdf"), "c.pdf", DocumentType.PDF, 150L, nowMillis),
      DocumentMetadata(DocumentId("Docs/Sub/d.txt"), "d.txt", DocumentType.TEXT, 40L, nowMillis),
    )

    assertThat(computeFolderSizes(docs)).containsExactly(
      "Docs",
      540L,
      "Docs/Sub",
      440L,
      "Docs/Sub/Deep",
      150L,
    )
  }

  @Test
  fun folderSizes_computesRecursiveSizesEmptyZeroAndNullForExcludedDirs() {
    File(storageRoot, "EmptyFolder").mkdirs()
    File(storageRoot, "Android/media/com.app").mkdirs()
    File(storageRoot, "Android/media/com.app/photo.jpg").writeText("1234567890")
    File(storageRoot, "Android/data/com.secret").mkdirs()
    File(storageRoot, "Android/data/com.secret/hidden.bin").writeText("secret")
    File(storageRoot, "Android/obb/com.game").mkdirs()
    File(storageRoot, "Android/obb/com.game/patch.obb").writeText("obbdata")

    val vm = createViewModel()
    settle()

    val expectedDownload = "lease content".length + "policy copy".length + "notes".length
    val rootFolders = vm.uiState.value.folders.associateBy { it.name }
    assertThat(rootFolders["Download"]?.sizeBytes).isEqualTo(expectedDownload.toLong())
    assertThat(rootFolders["Documents"]?.sizeBytes).isEqualTo("policy original".length.toLong())
    assertThat(rootFolders["Pictures"]?.sizeBytes).isEqualTo("png bytes".length.toLong())
    assertThat(rootFolders["EmptyFolder"]?.sizeBytes).isEqualTo(0L)
    assertThat(rootFolders["Android"]?.sizeBytes).isEqualTo("1234567890".length.toLong())

    vm.navigateToDirectory(File(storageRoot, "Android"))
    settle()

    val androidFolders = vm.uiState.value.folders.associateBy { it.name }
    assertThat(androidFolders["media"]?.sizeBytes).isEqualTo("1234567890".length.toLong())
    assertThat(androidFolders["data"]?.sizeBytes).isNull()
    assertThat(androidFolders["obb"]?.sizeBytes).isNull()
  }

  @Test
  fun folderSizes_stayNullWhileScanPendingAndPopulateAndResortWhenScanCompletes() {
    File(storageRoot, "EmptyFolder").mkdirs()
    File(storageRoot, "Documents/Policy_Original.pdf").writeText("a".repeat(200))
    File(storageRoot, "Pictures/Screenshots/Ticket.png").writeText("b".repeat(500))
    val scanGate = CompletableDeferred<Unit>()
    fakeStorage.onBeforeScan = { scanGate.await() }

    val vm = createViewModel()
    settle()

    // While scan is suspended, non-empty folders omit size instead of flashing 0 B.
    val pendingFolders = vm.uiState.value.folders.associateBy { it.name }
    assertThat(pendingFolders["Download"]?.sizeBytes).isNull()
    assertThat(pendingFolders["Documents"]?.sizeBytes).isNull()
    assertThat(pendingFolders["EmptyFolder"]?.sizeBytes).isEqualTo(0L)

    val documentsBefore = pendingFolders.getValue("Documents")
    vm.openDetailsDialog(documentsBefore)
    vm.setSortOrder(FilesSortOrder.LARGEST)

    scanGate.complete(Unit)
    settle()

    assertThat(vm.uiState.value.folders.map { it.name })
      .containsExactly("Pictures", "Documents", "Download", "EmptyFolder")
      .inOrder()
    assertThat(vm.uiState.value.detailsTarget?.sizeBytes).isEqualTo(200L)

    // Verify an open action sheet also receives the resolved folder size when the scan finishes.
    val sheetScanGate = CompletableDeferred<Unit>()
    fakeStorage.onBeforeScan = { sheetScanGate.await() }
    val sheetVm = createViewModel()
    settle()
    val downloadBefore = sheetVm.uiState.value.folders.first { it.name == "Download" }
    assertThat(downloadBefore.sizeBytes).isNull()
    sheetVm.openActionSheet(downloadBefore)

    sheetScanGate.complete(Unit)
    settle()

    val expectedDownload = ("lease content".length + "policy copy".length + "notes".length).toLong()
    assertThat(sheetVm.uiState.value.actionSheetItem?.sizeBytes).isEqualTo(expectedDownload)
  }

  @Test
  fun singleSelectedItem_andOpenActionSheet_clearsSelectionAndExposesOnlySingleItem() {
    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()

    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }

    assertThat(vm.uiState.value.singleSelectedItem).isNull()

    vm.startSelection(lease)
    assertThat(vm.uiState.value.singleSelectedItem?.relativePath).isEqualTo(lease.relativePath)

    vm.toggleSelection(notes)
    assertThat(vm.uiState.value.selectedPaths).hasSize(2)
    assertThat(vm.uiState.value.singleSelectedItem).isNull()

    vm.toggleSelection(notes)
    val single = vm.uiState.value.singleSelectedItem
    assertThat(single?.relativePath).isEqualTo(lease.relativePath)

    vm.openActionSheet(checkNotNull(single))
    assertThat(vm.uiState.value.actionSheetItem?.relativePath).isEqualTo(lease.relativePath)
    assertThat(vm.uiState.value.selectedPaths).isEmpty()
    assertThat(vm.uiState.value.isSelectionMode).isFalse()
  }

  @Test
  fun folderSorting_followsNameNewestAndLargestWithNullsLastAndPersistsAcrossNavigation() {
    File(storageRoot, "EmptyFolder").mkdirs()
    File(storageRoot, "Android/data").mkdirs()
    File(storageRoot, "Android/obb").mkdirs()
    File(storageRoot, "Android/z_empty").mkdirs()
    File(storageRoot, "Documents/Policy_Original.pdf").writeText("x".repeat(300))
    File(storageRoot, "Pictures/Screenshots/Ticket.png").writeText("y".repeat(600))
    File(storageRoot, "Download/Tax Returns/sub.txt").writeText("z".repeat(40))
    File(storageRoot, "Download/Receipts").mkdirs()

    val rootDir = storageRoot
    File(rootDir, "Pictures").setLastModified(1_000L)
    File(rootDir, "Download").setLastModified(5_000L)
    File(rootDir, "Documents").setLastModified(5_000L)
    File(rootDir, "EmptyFolder").setLastModified(3_000L)
    File(rootDir, "Android").setLastModified(2_000L)

    val vm = createViewModel()
    settle()

    // Default NEWEST sort with alphabetical tie-breaker (Documents before Download).
    assertThat(vm.uiState.value.sortOrder).isEqualTo(FilesSortOrder.NEWEST)
    assertThat(vm.uiState.value.folders.map { it.name })
      .containsExactly("Documents", "Download", "EmptyFolder", "Android", "Pictures")
      .inOrder()

    // NAME sort orders folders alphabetically.
    vm.setSortOrder(FilesSortOrder.NAME)
    assertThat(vm.uiState.value.folders.map { it.name })
      .containsExactly("Android", "Documents", "Download", "EmptyFolder", "Pictures")
      .inOrder()

    // LARGEST sort places known sizes descending and breaks 0L ties alphabetically (Android before EmptyFolder).
    vm.setSortOrder(FilesSortOrder.LARGEST)
    assertThat(vm.uiState.value.folders.map { it.name })
      .containsExactly("Pictures", "Documents", "Download", "Android", "EmptyFolder")
      .inOrder()

    // Navigating into Android keeps LARGEST and sorts 0L (z_empty) before null excluded dirs (data, obb).
    vm.navigateToDirectory(File(storageRoot, "Android"))
    settle()
    assertThat(vm.uiState.value.folders.map { it.name }).containsExactly("z_empty", "data", "obb").inOrder()
    val androidByName = vm.uiState.value.folders.associateBy { it.name }
    assertThat(androidByName["z_empty"]?.sizeBytes).isEqualTo(0L)
    assertThat(androidByName["data"]?.sizeBytes).isNull()
    assertThat(androidByName["obb"]?.sizeBytes).isNull()

    // Navigating into Download keeps LARGEST (Tax Returns 40 B before Receipts 0 B).
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    assertThat(vm.uiState.value.folders.map { it.name }).containsExactly("Tax Returns", "Receipts").inOrder()
  }

  @Test
  fun defaultNewestSort_ordersDirectoryFilesAndTypeFilesByModifiedTimeDescending() {
    val downloadDir = File(storageRoot, "Download")
    File(downloadDir, "Lease_2027.pdf").setLastModified(1_000L)
    File(downloadDir, "Notes.txt").setLastModified(5_000L)
    File(downloadDir, "Policy_Copy.pdf").setLastModified(3_000L)
    File(storageRoot, "Documents/Policy_Original.pdf").setLastModified(4_000L)

    val vm = createViewModel()
    vm.navigateToDirectory(downloadDir)
    settle()

    assertThat(vm.uiState.value.sortOrder).isEqualTo(FilesSortOrder.NEWEST)
    assertThat(vm.uiState.value.files.map { it.name })
      .containsExactly("Notes.txt", "Policy_Copy.pdf", "Lease_2027.pdf")
      .inOrder()

    vm.selectLens(FilesLens.TYPES)
    vm.selectType(FileTypeCategory.PDFS)
    settle()

    assertThat(vm.uiState.value.typeFiles.map { it.name })
      .containsExactly("Policy_Original.pdf", "Policy_Copy.pdf", "Lease_2027.pdf")
      .inOrder()
  }

  @Test
  fun trashAndRestore_propagateOptimisticFolderSizeAndUpdateParentFolderSize() {
    val nestedFile = File(storageRoot, "Download/Tax Returns/return-2026.txt").apply {
      writeText("tax return data")
    }
    val expectedSize = nestedFile.length()
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val writeFinished = CountDownLatch(1)
    val restoreFinished = CountDownLatch(1)
    fakeStorage.onBeforeTrash = {
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting for folder trash" }
    }
    fakeStorage.onAfterTrash = { writeFinished.countDown() }
    fakeStorage.onAfterRestore = { restoreFinished.countDown() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val vm = createViewModel(appScope = appScope)
      vm.navigateToDirectory(File(storageRoot, "Download"))
      settle()

      val taxFolder = vm.uiState.value.folders.first { it.name == "Tax Returns" }
      assertThat(taxFolder.sizeBytes).isEqualTo(expectedSize)

      vm.trashItem(taxFolder)
      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(vm.uiState.value.trashedItems.single().document.sizeBytes).isEqualTo(expectedSize)

      allowWriteToFinish.countDown()
      assertThat(writeFinished.await(5, TimeUnit.SECONDS)).isTrue()
      val trashDeadline = System.currentTimeMillis() + 5_000L
      while (vm.uiState.value.snackbarEvent == null && System.currentTimeMillis() < trashDeadline) {
        settle()
        Thread.sleep(10L)
      }
      val folderUndo = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
      vm.undoTrash(folderUndo.trashedItems)
      assertThat(restoreFinished.await(5, TimeUnit.SECONDS)).isTrue()
      val restoreDeadline = System.currentTimeMillis() + 5_000L
      while (
        vm.uiState.value.folders.none { it.name == "Tax Returns" } &&
        System.currentTimeMillis() < restoreDeadline
      ) {
        settle()
        Thread.sleep(10L)
      }
      assertThat(vm.uiState.value.folders.first { it.name == "Tax Returns" }.sizeBytes).isEqualTo(expectedSize)
    } finally {
      allowWriteToFinish.countDown()
      appScope.cancel()
    }

    // Trashing a nested file from Types immediately updates the parent folder size in uiState.folders.
    val parentVm = createViewModel()
    settle()
    val initialPicturesSize = parentVm.uiState.value.folders.first { it.name == "Pictures" }.sizeBytes
    assertThat(initialPicturesSize).isEqualTo("png bytes".length.toLong())

    parentVm.selectLens(FilesLens.TYPES)
    parentVm.selectType(FileTypeCategory.IMAGES)
    settle()
    val ticket = parentVm.uiState.value.typeFiles.single { it.name == "Ticket.png" }
    parentVm.trashItem(ticket)
    settle()

    assertThat(parentVm.uiState.value.folders.first { it.name == "Pictures" }.sizeBytes).isEqualTo(0L)
    val ticketUndo = parentVm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    parentVm.undoTrash(ticketUndo.trashedItems)
    settle()
    assertThat(parentVm.uiState.value.folders.first { it.name == "Pictures" }.sizeBytes)
      .isEqualTo("png bytes".length.toLong())
  }

  @Test
  fun deadlineInsightSheet_ignoreAndCalendarUpdateStatusRemoveBadgeAndResolveCallback() {
    val leaseFile = File(storageRoot, "Download/Lease_2027.pdf").apply {
      parentFile?.mkdirs()
      writeText("lease")
    }
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    val deadlineId = InsightId("dl-sheet-1")
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = deadlineId,
        status = InsightStatus.NEW,
        documentIds = listOf(leaseId),
        createdAtEpochMillis = nowMillis,
        title = "Lease renewal",
        dueDateIso = "2027-01-01",
        contextSnippet = "Sign before Jan 1",
      ),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(leaseFile.parentFile!!)
    settle()

    val item = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.openInsightSheet(item)
    val sheet = vm.uiState.value.activeInsightSheet as ActiveFileInsightSheet.Deadline
    assertThat(sheet.title).isEqualTo("Lease renewal")
    assertThat(sheet.contextSnippet).isEqualTo("Sign before Jan 1")

    val resolved = mutableListOf<InsightId>()
    vm.ignoreInsight(sheet.insightId, FileBadgeKind.DEADLINE) { resolved.addAll(it) }
    settle()
    assertThat(fakeInsights.statusUpdates).containsEntry(deadlineId, InsightStatus.DISMISSED)
    assertThat(resolved).containsExactly(deadlineId)
    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat(vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }.badge).isNull()
    assertThat(vm.uiState.value.snackbarEvent).isInstanceOf(FilesSnackbarEvent.Message::class.java)

    // Reopen as NEW and verify Add to calendar marks DONE and resolves notification.
    fakeInsights.insightsFlow.value = fakeInsights.insightsFlow.value.map {
      if (it is Insight.Deadline) it.copy(status = InsightStatus.NEW) else it
    }
    settle()
    resolved.clear()
    val refreshedItem = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    vm.openInsightSheet(refreshedItem)
    vm.markDeadlineAddedToCalendar(deadlineId) { resolved.addAll(it) }
    settle()
    assertThat(fakeInsights.statusUpdates[deadlineId]).isEqualTo(InsightStatus.DONE)
    assertThat(resolved).containsExactly(deadlineId)
    assertThat(vm.uiState.value.activeInsightSheet).isNull()
  }

  @Test
  fun duplicateInsightSheet_supportsSubfolderLabelsOptionATrashAllUndoAndIgnore() {
    val file2026 = File(storageRoot, "Documents/2026/Policy.pdf").apply {
      parentFile?.mkdirs()
      writeText("same-bytes-2026")
    }
    val file2025 = File(storageRoot, "Documents/2025/Policy.pdf").apply {
      parentFile?.mkdirs()
      writeText("same-bytes-2026")
    }
    val id2026 = DocumentId("Documents/2026/Policy.pdf")
    val id2025 = DocumentId("Documents/2025/Policy.pdf")
    val meta2026 = DocumentMetadata(id2026, "Policy.pdf", DocumentType.PDF, file2026.length(), nowMillis)
    val meta2025 = DocumentMetadata(id2025, "Policy.pdf", DocumentType.PDF, file2025.length(), nowMillis - 10_000L)
    val dupId = InsightId("dup-sheet-1")
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = dupId,
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(
          kind = DuplicateKind.EXACT,
          suggestedKeepId = id2026,
          members = listOf(meta2026, meta2025),
        ),
      ),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(file2025.parentFile!!)
    settle()

    val badgeItem = vm.uiState.value.files.first { it.name == "Policy.pdf" }
    vm.openInsightSheet(badgeItem)
    val initialSheet = vm.uiState.value.activeInsightSheet as ActiveFileInsightSheet.Duplicate
    assertThat(initialSheet.members.map { it.sourceLabel }).containsExactly("Documents/2026", "Documents/2025")
    assertThat(initialSheet.selectedCount).isEqualTo(1)
    assertThat(initialSheet.allSelectedForTrash).isFalse()

    // Option A: toggle the suggested keep copy too.
    vm.toggleDuplicateSheetMember(id2026)
    val allSelectedSheet = vm.uiState.value.activeInsightSheet as ActiveFileInsightSheet.Duplicate
    assertThat(allSelectedSheet.allSelectedForTrash).isTrue()
    assertThat(allSelectedSheet.selectedCount).isEqualTo(2)

    val resolved = mutableListOf<InsightId>()
    vm.trashDuplicateSheetSelection { resolved.addAll(it) }
    settle()
    assertThat(file2026.exists()).isFalse()
    assertThat(file2025.exists()).isFalse()
    assertThat(fakeInsights.statusUpdates[dupId]).isEqualTo(InsightStatus.DONE)
    assertThat(resolved).containsExactly(dupId)

    val undoEvent = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.UndoTrash
    assertThat(undoEvent.resolvedInsightIds).containsExactly(dupId)
    vm.undoTrash(undoEvent.trashedItems, undoEvent.resolvedInsightIds)
    settle()
    assertThat(file2026.exists()).isTrue()
    assertThat(file2025.exists()).isTrue()
    assertThat(fakeInsights.statusUpdates[dupId]).isEqualTo(InsightStatus.SEEN)

    // Verify Ignore dismisses group and removes badge.
    resolved.clear()
    vm.navigateToDirectory(file2025.parentFile!!)
    settle()
    vm.openInsightSheet(vm.uiState.value.files.first { it.name == "Policy.pdf" })
    vm.ignoreInsight(dupId, FileBadgeKind.DUPLICATE) { resolved.addAll(it) }
    settle()
    assertThat(fakeInsights.statusUpdates[dupId]).isEqualTo(InsightStatus.DISMISSED)
    assertThat(resolved).containsExactly(dupId)
    assertThat(vm.uiState.value.files.first { it.name == "Policy.pdf" }.badge).isNull()
  }

  @Test
  fun openInsightSheet_clearsActionSheetItemEvenOnEarlyReturn() {
    val fileA = File(storageRoot, "Documents/A.pdf").apply {
      parentFile?.mkdirs()
      writeText("same")
    }
    val fileB = File(storageRoot, "Download/B.pdf").apply {
      parentFile?.mkdirs()
      writeText("same")
    }
    val idA = DocumentId("Documents/A.pdf")
    val idB = DocumentId("Download/B.pdf")
    val dupId = InsightId("dup-early")
    val metaA = DocumentMetadata(idA, "A.pdf", DocumentType.PDF, fileA.length(), nowMillis)
    val metaB = DocumentMetadata(idB, "B.pdf", DocumentType.PDF, fileB.length(), nowMillis)
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = dupId,
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(DuplicateKind.EXACT, idB, listOf(metaA, metaB)),
      ),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(fileA.parentFile!!)
    settle()

    val itemA = vm.uiState.value.files.first { it.name == "A.pdf" }
    assertThat(itemA.badge).isNotNull()
    // Case 1: insight dismissed before openInsightSheet runs.
    vm.openActionSheet(itemA)
    assertThat(vm.uiState.value.actionSheetItem).isNotNull()
    fakeInsights.insightsFlow.value = fakeInsights.insightsFlow.value.map {
      if (it is Insight.Duplicate) it.copy(status = InsightStatus.DISMISSED) else it
    }
    settle()
    vm.openInsightSheet(itemA)
    assertThat(vm.uiState.value.actionSheetItem).isNull()
    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Insight is no longer active")

    // Case 2: duplicate has < 2 remaining members because B is already trashed.
    fakeInsights.insightsFlow.value = fakeInsights.insightsFlow.value.map {
      if (it is Insight.Duplicate) it.copy(status = InsightStatus.NEW) else it
    }
    settle()
    val refreshedA = vm.uiState.value.files.first { it.name == "A.pdf" }
    assertThat(refreshedA.badge).isNotNull()
    vm.navigateToDirectory(fileB.parentFile!!)
    settle()
    vm.trashItem(vm.uiState.value.files.first { it.name == "B.pdf" })
    settle()
    vm.openActionSheet(refreshedA)
    assertThat(vm.uiState.value.actionSheetItem).isNotNull()
    vm.openInsightSheet(refreshedA)
    assertThat(vm.uiState.value.actionSheetItem).isNull()
    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Duplicate already resolved")
  }

  @Test
  fun openInsightSheet_deadlineUsesClickedItemDocumentIdForMultiDocumentDeadline() {
    val firstDoc = File(storageRoot, "Download/First.pdf").apply {
      parentFile?.mkdirs()
      writeText("first")
    }
    val secondDoc = File(storageRoot, "Download/Second.pdf").apply {
      parentFile?.mkdirs()
      writeText("second")
    }
    val firstId = DocumentId("Download/First.pdf")
    val secondId = DocumentId("Download/Second.pdf")
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("dl-multi"),
        status = InsightStatus.NEW,
        documentIds = listOf(firstId, secondId),
        createdAtEpochMillis = nowMillis,
        title = "Submit packet",
        dueDateIso = "2027-01-05",
        contextSnippet = "Two forms due.",
      ),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(firstDoc.parentFile!!)
    settle()

    val clickedItem = vm.uiState.value.files.first { it.name == secondDoc.name }
    vm.openInsightSheet(clickedItem)
    val sheet = vm.uiState.value.activeInsightSheet as ActiveFileInsightSheet.Deadline
    assertThat(sheet.documentId).isEqualTo(secondId)
    assertThat(sheet.sourceFileName).isEqualTo("Second.pdf")
  }

  @Test
  fun imageViewer_pagesFoldersTypesAndDossiersAndRejectsNonImages() {
    val galleryDir = File(storageRoot, "Pictures/Gallery").apply { mkdirs() }
    val alpha = File(galleryDir, "Alpha.jpg").apply { writeText("a") }
    File(galleryDir, "Doc.pdf").writeText("pdf")
    val beta = File(galleryDir, "Beta.png").apply { writeText("b") }
    val gamma = File(galleryDir, "Gamma.webp").apply { writeText("c") }
    val otherImg = File(storageRoot, "Download/External.jpg").apply {
      parentFile?.mkdirs()
      writeText("d")
    }
    val dossierId = "dos-trip"
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(
        id = dossierId,
        name = "Trip",
        documentIds = listOf(
          DocumentId("Pictures/Gallery/Alpha.jpg"),
          DocumentId("Pictures/Gallery/Doc.pdf"),
          DocumentId("Download/External.jpg"),
        ),
        isPinned = false,
      ),
    )

    val vm = createViewModel()
    vm.setSortOrder(FilesSortOrder.NAME)
    vm.navigateToDirectory(galleryDir)
    settle()

    val docItem = vm.uiState.value.files.first { it.name == "Doc.pdf" }
    val betaItem = vm.uiState.value.files.first { it.name == "Beta.png" }
    assertThat(vm.tryOpenImageViewerForFile(docItem)).isFalse()
    assertThat(vm.uiState.value.resolvedImageViewer).isNull()

    // Folder lens: images only, preserving sort order, starting at tapped file.
    assertThat(vm.tryOpenImageViewerForFile(betaItem)).isTrue()
    val folderViewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(vm.uiState.value.resolvedImageViewer).isSameInstanceAs(folderViewer)
    assertThat(folderViewer.isDuplicateSheet).isFalse()
    assertThat(folderViewer.formatSubtitlesLazily).isTrue()
    assertThat(folderViewer.initialKey).isEqualTo(betaItem.relativePath)
    assertThat(folderViewer.items.map { it.displayName })
      .containsExactly(alpha.name, beta.name, gamma.name)
      .inOrder()
    assertThat(folderViewer.items.all { it.subtitle.isEmpty() }).isTrue()
    assertThat(folderViewer.items.all { it.isSelectedForTrash == null }).isTrue()
    assertThat(formatFilesViewerSubtitle(folderViewer.items.first(), vm.uiState.value.nowEpochMillis))
      .contains(formatByteSize(alpha.length()))
    vm.dismissImageViewer()

    // Types lens: uses typeFiles across folders.
    vm.selectLens(FilesLens.TYPES)
    vm.selectType(FileTypeCategory.IMAGES)
    settle()
    val externalEntry = vm.uiState.value.typeFiles.first { it.name == otherImg.name }
    assertThat(vm.tryOpenImageViewerForFile(externalEntry)).isTrue()
    val typesViewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(typesViewer.initialKey).isEqualTo(externalEntry.relativePath)
    assertThat(typesViewer.items.map { it.displayName }).containsAtLeast(
      alpha.name,
      beta.name,
      gamma.name,
      otherImg.name,
    )
    vm.dismissImageViewer()

    // Dossier detail: scoped strictly to active dossier filtered images.
    vm.openDossier(dossierId)
    settle()
    val dossierAlpha = vm.uiState.value.activeDossier!!.files.first { it.name == alpha.name }
    assertThat(vm.tryOpenImageViewerForFile(dossierAlpha)).isTrue()
    val dossierViewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(dossierViewer.items.map { it.displayName }).containsExactly(alpha.name, otherImg.name)
  }

  @Test
  fun imageViewer_duplicateSheetSyncsSelectionAutoClosesOnDismissAndHandlesDeadlineImages() {
    val imgA = File(storageRoot, "Documents/dup_a.jpg").apply {
      parentFile?.mkdirs()
      writeText("img1")
    }
    val imgB = File(storageRoot, "Download/dup_b.jpg").apply {
      parentFile?.mkdirs()
      writeText("img2")
    }
    val pdfC = File(storageRoot, "Download/dup_c.pdf").apply {
      parentFile?.mkdirs()
      writeText("pdf")
    }
    val idA = DocumentId("Documents/dup_a.jpg")
    val idB = DocumentId("Download/dup_b.jpg")
    val idC = DocumentId("Download/dup_c.pdf")
    val deadlineImg = File(storageRoot, "Download/ticket.png").apply { writeText("ticket") }
    val deadlineImgId = DocumentId("Download/ticket.png")
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = InsightId("dup:img-sheet"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(
          kind = DuplicateKind.NEAR,
          suggestedKeepId = idA,
          members = listOf(
            DocumentMetadata(idA, imgA.name, DocumentType.IMAGE, imgA.length(), nowMillis),
            DocumentMetadata(idB, imgB.name, DocumentType.IMAGE, imgB.length(), nowMillis - 1_000L),
            DocumentMetadata(idC, pdfC.name, DocumentType.PDF, pdfC.length(), nowMillis - 2_000L),
          ),
        ),
      ),
      Insight.Deadline(
        id = InsightId("dl:img"),
        status = InsightStatus.NEW,
        documentIds = listOf(deadlineImgId),
        createdAtEpochMillis = nowMillis,
        title = "Pay fine",
        dueDateIso = "2027-01-12",
        contextSnippet = "Due Jan 12",
      ),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(imgB.parentFile!!)
    settle()

    val itemB = vm.uiState.value.files.first { it.name == imgB.name }
    vm.openInsightSheet(itemB)
    assertThat(vm.tryOpenImageViewerForActiveInsight(idC)).isFalse()
    assertThat(vm.tryOpenImageViewerForActiveInsight(idB)).isTrue()

    val viewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(viewer.isDuplicateSheet).isTrue()
    assertThat(viewer.initialKey).isEqualTo(idB.relativePath)
    assertThat(viewer.items.map { it.key }).containsExactly(idA.relativePath, idB.relativePath).inOrder()
    assertThat(viewer.items.map { it.isSelectedForTrash }).containsExactly(false, true).inOrder()

    vm.toggleDuplicateSheetMember(idA)
    val synced = vm.uiState.value.resolvedImageViewer!!
    assertThat(synced.items.map { it.isSelectedForTrash }).containsExactly(true, true).inOrder()
    assertThat(synced.allSelectedForTrash).isTrue()

    // Dismissing the underlying duplicate sheet also clears its linked image viewer.
    vm.dismissInsightSheet()
    assertThat(vm.uiState.value.imageViewer).isNull()
    assertThat(vm.uiState.value.resolvedImageViewer).isNull()

    // Deadline sheet opens single image inline with real file metadata.
    vm.navigateToDirectory(deadlineImg.parentFile!!)
    settle()
    val deadlineEntry = vm.uiState.value.files.first { it.name == deadlineImg.name }
    vm.openInsightSheet(deadlineEntry)
    val deadlineSheet = vm.uiState.value.activeInsightSheet as ActiveFileInsightSheet.Deadline
    assertThat(deadlineSheet.sourceSizeBytes).isEqualTo(deadlineImg.length())
    assertThat(deadlineSheet.sourceLastModifiedEpochMillis).isGreaterThan(0L)
    assertThat(vm.tryOpenImageViewerForActiveInsight(deadlineImgId)).isTrue()
    val deadlineViewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(deadlineViewer.isDuplicateSheet).isFalse()
    assertThat(deadlineViewer.formatSubtitlesLazily).isTrue()
    assertThat(deadlineViewer.items.map { it.key }).containsExactly(deadlineImgId.relativePath)
    assertThat(deadlineViewer.items.single().sizeBytes).isEqualTo(deadlineImg.length())
    assertThat(deadlineViewer.items.single().lastModifiedEpochMillis).isGreaterThan(0L)
  }

  @Test
  fun duplicateInsightSheet_excludesTrashedAndPurgedCopiesAndResolvesOnSecondStep() {
    val fileA = File(storageRoot, "Documents/A/Policy.pdf").apply {
      parentFile?.mkdirs()
      writeText("same")
    }
    val fileB = File(storageRoot, "Documents/B/Policy.pdf").apply {
      parentFile?.mkdirs()
      writeText("same")
    }
    val fileC = File(storageRoot, "Documents/C/Policy.pdf").apply {
      parentFile?.mkdirs()
      writeText("same")
    }
    val idA = DocumentId("Documents/A/Policy.pdf")
    val idB = DocumentId("Documents/B/Policy.pdf")
    val idC = DocumentId("Documents/C/Policy.pdf")
    val metaA = DocumentMetadata(idA, "Policy.pdf", DocumentType.PDF, fileA.length(), nowMillis)
    val metaB = DocumentMetadata(idB, "Policy.pdf", DocumentType.PDF, fileB.length(), nowMillis - 1_000L)
    val metaC = DocumentMetadata(idC, "Policy.pdf", DocumentType.PDF, fileC.length(), nowMillis - 2_000L)
    val dupId = InsightId("dup-3-step")
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = dupId,
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(DuplicateKind.EXACT, idA, listOf(metaA, metaB, metaC)),
      ),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(fileB.parentFile!!)
    settle()
    vm.trashItem(vm.uiState.value.files.first { it.name == "Policy.pdf" })
    settle()

    // Reopening from C excludes already-trashed B (diskTrashed) before IndexWorker resyncs.
    vm.navigateToDirectory(fileC.parentFile!!)
    settle()
    vm.openInsightSheet(vm.uiState.value.files.first { it.name == "Policy.pdf" })
    val sheetAfterFirstTrash = vm.uiState.value.activeInsightSheet as ActiveFileInsightSheet.Duplicate
    assertThat(sheetAfterFirstTrash.members.map { it.documentId }).containsExactly(idA, idC)
    assertThat(sheetAfterFirstTrash.selectedCount).isEqualTo(1)

    // Trashing C resolves the 3-copy insight on the second step and invokes onResolveInsights.
    val resolved = mutableListOf<InsightId>()
    vm.trashDuplicateSheetSelection { resolved.addAll(it) }
    settle()
    assertThat(fakeInsights.statusUpdates[dupId]).isEqualTo(InsightStatus.DONE)
    assertThat(resolved).containsExactly(dupId)

    // Also verify purgedDocIds are excluded when emptying trash before IndexWorker resyncs.
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = InsightId("dup-purged"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(DuplicateKind.EXACT, idB, listOf(metaA, metaB)),
      ),
    )
    vm.requestEmptyTrash()
    vm.confirmEmptyTrash()
    settle()
    vm.navigateToDirectory(fileA.parentFile!!)
    settle()
    val policyA = vm.uiState.value.files.first { it.name == "Policy.pdf" }
    assertThat(policyA.badge).isNotNull()
    vm.openInsightSheet(policyA)
    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Duplicate already resolved")
  }

  private class FakeInsightRepository : InsightRepository {
    val insightsFlow = MutableStateFlow<List<Insight>>(emptyList())
    val statusUpdates = mutableMapOf<InsightId, InsightStatus>()
    override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> = insightsFlow
    override suspend fun updateStatus(id: InsightId, status: InsightStatus) {
      statusUpdates[id] = status
      insightsFlow.value = insightsFlow.value.map { insight ->
        if (insight.id != id) {
          insight
        } else {
          when (insight) {
            is Insight.Deadline -> insight.copy(status = status)
            is Insight.Duplicate -> insight.copy(status = status)
            is Insight.StorageSavings -> insight.copy(status = status)
            is Insight.VersionDiff -> insight.copy(status = status)
            is Insight.Bill -> insight.copy(status = status)
          }
        }
      }
    }
    override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) = Unit
  }

  private class FakeDossierRepository : DossierRepository {
    val dossiersFlow = MutableStateFlow<List<Dossier>>(emptyList())
    var onBeforeCreate: (() -> Unit)? = null
    var onAfterCreate: (() -> Unit)? = null
    var onBeforeMerge: ((List<String>, String) -> Unit)? = null
    var onAfterMerge: (() -> Unit)? = null
    override fun observeDossiers(): Flow<List<Dossier>> = dossiersFlow
    override suspend fun renameDossier(id: String, newName: String) {
      dossiersFlow.value = dossiersFlow.value.map {
        if (it.id == id) it.copy(name = newName, isUserRenamed = true) else it
      }
    }
    override suspend fun setPinned(id: String, pinned: Boolean) {
      dossiersFlow.value = dossiersFlow.value.map { if (it.id == id) it.copy(isPinned = pinned) else it }
    }
    override suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier {
      val orderedIds = sourceIds.distinct()
      require(orderedIds.size >= 2) { "mergeDossiers requires at least 2 distinct sourceIds." }
      require(targetName.isNotBlank()) { "targetName must not be blank." }
      onBeforeMerge?.invoke(orderedIds, targetName)
      val existingById = dossiersFlow.value.associateBy { it.id }
      val sources = orderedIds.mapNotNull { existingById[it] }
      require(sources.size == orderedIds.size) { "Could not find all dossiers to merge." }
      val idSet = orderedIds.toSet()
      val merged = Dossier(
        id = sources.first().id,
        name = targetName.trim(),
        documentIds = sources.flatMap { it.documentIds }.distinctBy { it.relativePath },
        isPinned = sources.any { it.isPinned },
        isUserRenamed = true,
      )
      dossiersFlow.value = dossiersFlow.value.filter { it.id !in idSet } + merged
      onAfterMerge?.invoke()
      return merged
    }
    override suspend fun createDossier(name: String, documentIds: List<DocumentId>): Dossier {
      onBeforeCreate?.invoke()
      val created = Dossier(
        id = "dos-${dossiersFlow.value.size + 1}",
        name = name,
        documentIds = documentIds,
        isUserRenamed = true,
      )
      dossiersFlow.value = dossiersFlow.value + created
      onAfterCreate?.invoke()
      return created
    }
    override suspend fun addDocumentToDossier(dossierId: String, documentId: DocumentId) {
      dossiersFlow.value = dossiersFlow.value.map {
        if (it.id == dossierId &&
          documentId !in it.documentIds
        ) {
          it.copy(documentIds = it.documentIds + documentId)
        } else {
          it
        }
      }
    }
    override suspend fun removeDocumentFromDossier(dossierId: String, documentId: DocumentId) {
      dossiersFlow.value = dossiersFlow.value.mapNotNull {
        if (it.id != dossierId) {
          it
        } else {
          val remaining = it.documentIds.filterNot { id -> id == documentId }
          if (remaining.isEmpty()) null else it.copy(documentIds = remaining)
        }
      }
    }
    override suspend fun getLabelContext(
      documentIds: List<DocumentId>,
      maxDocs: Int,
      maxCharsPerDoc: Int,
    ): dev.bongballe.data.index.DossierLabelContext =
      dev.bongballe.data.index.DossierLabelContext(emptyList(), emptyList())
    override suspend fun applyEnrichedLabel(id: String, suggestedName: String): Boolean = false
    override suspend fun markEnrichmentAttempted(id: String) = Unit
  }

  @Test
  fun indexProgress_updatesUiStateAndRefreshesBucketsOnCompletion() {
    val vm = createViewModel()
    settle()
    assertThat(vm.uiState.value.isIndexingActive).isFalse()

    fakeIndexer.emitProgress(IndexProgress.Scanning(discoveredCount = 5))
    settle()
    assertThat(vm.uiState.value.indexProgress).isEqualTo(IndexProgress.Scanning(discoveredCount = 5))
    assertThat(vm.uiState.value.isIndexingActive).isTrue()

    fakeIndexer.emitProgress(IndexProgress.Indexing(processedCount = 3, totalCount = 10))
    settle()
    assertThat(vm.uiState.value.isIndexingActive).isTrue()

    File(storageRoot, "Download/NewTrack.mp3").writeText("audio bytes")
    fakeIndexer.emitProgress(IndexProgress.Completed(indexedCount = 10, skippedCount = 0, removedCount = 0))
    settle()

    assertThat(vm.uiState.value.isIndexingActive).isFalse()
    assertThat(vm.uiState.value.typeSummaries.map { it.bucket }).contains(FileTypeCategory.AUDIO)
  }

  @Test
  fun typesLens_derivesDynamicNonEmptyCategoriesSortedByCountWithOtherLast() {
    File(storageRoot, "Music").mkdirs()
    File(storageRoot, "Music/Song1.mp3").writeText("song1")
    File(storageRoot, "Movies").mkdirs()
    File(storageRoot, "Movies/Clip.mp4").writeText("video")
    File(storageRoot, "Download/Archive.zip").writeText("zip")
    File(storageRoot, "Download/Budget.xlsx").writeText("xlsx")
    File(storageRoot, "Download/Unknown.bin").writeText("bin")

    val vm = createViewModel()
    settle()
    vm.selectLens(FilesLens.TYPES)
    settle()

    val summaries = vm.uiState.value.typeSummaries
    val categories = summaries.map { it.bucket }
    assertThat(categories).containsAtLeast(
      FileTypeCategory.PDFS,
      FileTypeCategory.IMAGES,
      FileTypeCategory.TEXT_NOTES,
      FileTypeCategory.AUDIO,
      FileTypeCategory.VIDEOS,
      FileTypeCategory.ARCHIVES,
      FileTypeCategory.SPREADSHEETS,
      FileTypeCategory.OTHER,
    )
    assertThat(categories).doesNotContain(FileTypeCategory.PRESENTATIONS)
    assertThat(categories).doesNotContain(FileTypeCategory.APPS)
    assertThat(categories.first()).isEqualTo(FileTypeCategory.PDFS)
    assertThat(categories.last()).isEqualTo(FileTypeCategory.OTHER)
    assertThat(summaries.all { it.fileCount > 0 }).isTrue()

    vm.selectType(FileTypeCategory.AUDIO)
    settle()
    assertThat(vm.uiState.value.typeFiles.map { it.name }).containsExactly("Song1.mp3")
  }

  @Test
  fun fileTypeCategory_fallsBackToMimeResolverForUnlistedExtensions() {
    val resolver: (String) -> String? = { ext ->
      when (ext) {
        "customaud" -> "audio/x-custom"
        "customvid" -> "video/x-custom"
        "customsheet" -> "application/vnd.ms-excel"
        "customdoc" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> null
      }
    }

    assertThat(FileTypeCategory.resolve("track.customaud", mimeTypeResolver = resolver))
      .isEqualTo(FileTypeCategory.AUDIO)
    assertThat(FileTypeCategory.resolve("clip.customvid", mimeTypeResolver = resolver))
      .isEqualTo(FileTypeCategory.VIDEOS)
    assertThat(FileTypeCategory.resolve("sheet.customsheet", mimeTypeResolver = resolver))
      .isEqualTo(FileTypeCategory.SPREADSHEETS)
    assertThat(FileTypeCategory.resolve("memo.customdoc", mimeTypeResolver = resolver))
      .isEqualTo(FileTypeCategory.DOCUMENTS)
    assertThat(FileTypeCategory.resolve("mystery.zzz", mimeTypeResolver = resolver))
      .isEqualTo(FileTypeCategory.OTHER)
  }

  @Test
  fun dossierParentLabels_useGenericImmediateParentFolderName() {
    val sentImgPath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG-001.jpg"
    val privateDocPath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Private/DOC-002.pdf"
    File(storageRoot, sentImgPath).apply {
      parentFile?.mkdirs()
      writeText("img")
    }
    File(storageRoot, privateDocPath).apply {
      parentFile?.mkdirs()
      writeText("pdf")
    }

    assertThat(resolveDisplayParentLabel(sentImgPath, "Sent")).isEqualTo("Sent")
    assertThat(resolveDisplayParentLabel(privateDocPath, "Private")).isEqualTo("Private")
    assertThat(resolveDisplayParentLabel("Download/Tax Returns/w2.pdf", "Download")).isEqualTo("Tax Returns")

    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(
        id = "dos-wa",
        name = "Receipts",
        documentIds = listOf(DocumentId(sentImgPath), DocumentId(privateDocPath)),
      ),
    )
    val vm = createViewModel()
    settle()

    val dossier = vm.uiState.value.dossiers.single { it.id == "dos-wa" }
    assertThat(dossier.files.map { it.parentLabel }).containsExactly("Sent", "Private")
    assertThat(dossier.sourceLabels).containsExactly("Private", "Sent")
  }

  @Test
  fun dossierFilters_omitRedundantChipsAndResetStaleFilterOnTrash() {
    val pdfId = DocumentId("Download/Lease_2027.pdf")
    val imgId = DocumentId("Pictures/Screenshots/Ticket.png")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-mix", name = "Trip", documentIds = listOf(pdfId, imgId)),
    )

    val vm = createViewModel()
    settle()
    val dossier = vm.uiState.value.dossiers.single { it.id == "dos-mix" }
    val filters = availableDossierFilters(dossier.files)
    assertThat(filters).containsExactly(
      DossierFilter.All,
      DossierFilter.ByType(FileTypeCategory.PDFS),
      DossierFilter.ByType(FileTypeCategory.IMAGES),
      DossierFilter.BySource("Download"),
      DossierFilter.BySource("Screenshots"),
    )

    assertThat(filterDossierFiles(dossier.files, DossierFilter.ByType(FileTypeCategory.IMAGES)).map { it.name })
      .containsExactly("Ticket.png")
    assertThat(filterDossierFiles(dossier.files, DossierFilter.BySource("Download")).map { it.name })
      .containsExactly("Lease_2027.pdf")

    vm.openDossier("dos-mix")
    vm.selectDossierFilter(DossierFilter.ByType(FileTypeCategory.IMAGES))
    assertThat(vm.uiState.value.activeDossierFilter).isEqualTo(DossierFilter.ByType(FileTypeCategory.IMAGES))

    val imgEntry = dossier.files.first { it.documentId == imgId }
    vm.trashItem(imgEntry)
    settle()

    assertThat(vm.uiState.value.activeDossierFilter).isEqualTo(DossierFilter.All)
    assertThat(availableDossierFilters(vm.uiState.value.activeDossier!!.files))
      .containsExactly(DossierFilter.All)
  }

  @Test
  fun buildOpenFileIntent_usesDirectActionViewWithoutChooserAndAddsNewTaskOnlyForNonActivity() {
    val uri = "content://dev.bongballe.semanticfilemanager.provider/files/report.pdf".toUri()
    val activityIntent = buildOpenFileIntent(uri, "application/pdf", isActivityContext = true)
    assertThat(activityIntent.action).isEqualTo(Intent.ACTION_VIEW)
    assertThat(activityIntent.action).isNotEqualTo(Intent.ACTION_CHOOSER)
    assertThat(activityIntent.data).isEqualTo(uri)
    assertThat(activityIntent.type).isEqualTo("application/pdf")
    assertThat(activityIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
    assertThat(activityIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isEqualTo(0)

    val appIntent = buildOpenFileIntent(uri, "application/pdf", isActivityContext = false)
    assertThat(appIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
  }

  @Test
  fun resolveMimeType_fallsBackToMimeTypeMapWhenProviderReturnsOctetStream() {
    val baseApp = RuntimeEnvironment.getApplication()
    val octetStreamProvider = object : ContentProvider() {
      override fun onCreate(): Boolean = true
      override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
      ): Cursor? = null

      override fun getType(uri: Uri): String = "application/octet-stream"
      override fun insert(uri: Uri, values: ContentValues?): Uri? = null
      override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
      override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
      ): Int = 0
    }
    ShadowContentResolver.registerProviderInternal("example", octetStreamProvider)
    val pdfUri = "content://example/report.pdf".toUri()
    val resolved = resolveMimeType(baseApp, pdfUri, File(storageRoot, "Download/Lease_2027.pdf"))
    assertThat(resolved).isEqualTo("application/pdf")
  }

  @Test
  fun selectType_mapsAndSortsOnDefaultDispatcherAndClearsLoadingState() {
    val mainThread = Thread.currentThread()
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "sfm-files-default-test")
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    try {
      val observedThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
      fakeStorage.onResolveFile = { docId ->
        if (docId.relativePath.endsWith(".pdf")) {
          observedThreads.add(Thread.currentThread())
        }
      }
      val vm = createViewModel(defaultDispatcher = workerDispatcher)
      awaitUntil { vm.uiState.value.typeSummaries.isNotEmpty() }
      observedThreads.clear()

      vm.selectLens(FilesLens.TYPES)
      vm.selectType(FileTypeCategory.PDFS)
      awaitUntil { !vm.uiState.value.isLoadingTypeFiles && vm.uiState.value.typeFiles.isNotEmpty() }

      assertThat(vm.uiState.value.isLoadingTypeFiles).isFalse()
      assertThat(vm.uiState.value.typeFiles.map { it.name })
        .containsExactly("Lease_2027.pdf", "Policy_Copy.pdf", "Policy_Original.pdf")
      assertThat(observedThreads).isNotEmpty()
      assertThat(observedThreads.all { it !== mainThread && it.name.startsWith("sfm-files-default-test") }).isTrue()
    } finally {
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun selectLens_reusesFreshSnapshotWithoutRedundantScans() {
    fakeStorage.useSnapshotCaching = true
    val vm = createViewModel()
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)

    vm.selectLens(FilesLens.TYPES)
    settle()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()
    vm.selectLens(FilesLens.FOLDERS)
    settle()
    vm.selectLens(FilesLens.TYPES)
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)

    fakeStorage.snapshotVersion += 1L
    fakeIndexer.emitProgress(IndexProgress.Completed(indexedCount = 1, skippedCount = 0, removedCount = 0))
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)
  }

  @Test
  fun loadScannedBuckets_hydratesFromIndexedMetadataBeforeSuspendedScanCompletes() {
    val scanGate = CompletableDeferred<Unit>()
    fakeIndexer.indexedMetadata = listOf(
      DocumentMetadata(
        id = DocumentId("Download/Cached.pdf"),
        displayName = "Cached.pdf",
        type = DocumentType.PDF,
        sizeBytes = 2048L,
        lastModifiedEpochMillis = nowMillis,
      ),
      DocumentMetadata(
        id = DocumentId("Pictures/Cached.jpg"),
        displayName = "Cached.jpg",
        type = DocumentType.IMAGE,
        sizeBytes = 4096L,
        lastModifiedEpochMillis = nowMillis,
      ),
    )
    fakeStorage.onBeforeScan = { scanGate.await() }

    val vm = createViewModel()
    settle()

    assertThat(vm.uiState.value.typeSummaries.map { it.bucket })
      .containsExactly(FileTypeCategory.PDFS, FileTypeCategory.IMAGES)

    scanGate.complete(Unit)
    settle()

    assertThat(vm.uiState.value.typeSummaries.map { it.bucket })
      .containsExactly(FileTypeCategory.PDFS, FileTypeCategory.IMAGES, FileTypeCategory.TEXT_NOTES)
  }

  @Test
  fun loadTrash_completingAfterDossiersAndScanDoesNotClobberDossiers() {
    val trashGate = CompletableDeferred<Unit>()
    fakeStorage.onBeforeListTrash = { trashGate.await() }
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-lease", name = "Lease", documentIds = listOf(leaseId)),
    )

    val vm = createViewModel()
    settle()

    val dossiersBeforeTrash = vm.uiState.value.dossiers
    assertThat(dossiersBeforeTrash).hasSize(1)
    assertThat(dossiersBeforeTrash.single().files.single().sizeBytes)
      .isEqualTo("lease content".length.toLong())

    trashGate.complete(Unit)
    settle()

    val dossiersAfterTrash = vm.uiState.value.dossiers
    assertThat(dossiersAfterTrash).hasSize(1)
    assertThat(dossiersAfterTrash.single().id).isEqualTo("dos-lease")
    assertThat(dossiersAfterTrash.single().files.single().sizeBytes)
      .isEqualTo("lease content".length.toLong())
  }

  @Test
  fun rapidConsecutiveTrash_preservesBothOptimisticRemovalsOnWorkerDispatcher() {
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "sfm-rapid-trash-test")
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    fakeStorage.onBeforeTrash = {
      writeStarted.countDown()
      check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting for trash write" }
    }
    try {
      val vm = createViewModel(appScope = appScope, defaultDispatcher = workerDispatcher)
      vm.navigateToDirectory(File(storageRoot, "Download"))
      awaitUntil {
        vm.uiState.value.files.any { it.name == "Lease_2027.pdf" } &&
          vm.uiState.value.typeSummaries.isNotEmpty()
      }

      val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
      val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
      val initialPdfCount = vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount

      vm.trashItem(lease)
      vm.trashItem(notes)

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      awaitUntil {
        vm.uiState.value.trashedItems.map { it.document.displayName }
          .containsAll(listOf("Lease_2027.pdf", "Notes.txt"))
      }
      assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Lease_2027.pdf")
      assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Notes.txt")
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount)
        .isEqualTo(initialPdfCount - 1)
      assertThat(vm.uiState.value.typeSummaries.none { it.bucket == FileTypeCategory.TEXT_NOTES }).isTrue()
    } finally {
      allowWriteToFinish.countDown()
      appScope.cancel()
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun setSortOrder_whileSelectTypeInFlight_commitsLatestSortOrder() {
    File(storageRoot, "Download/Big.pdf").writeText("b".repeat(1_000))
    File(storageRoot, "Download/Aaa_Small.pdf").writeText("s".repeat(10))
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "sfm-sort-race-test")
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    val resolveStarted = CountDownLatch(1)
    val releaseResolve = CountDownLatch(1)
    val gateArmed = java.util.concurrent.atomic.AtomicBoolean(false)
    try {
      fakeStorage.onResolveFile = { docId ->
        if (gateArmed.compareAndSet(true, false) && docId.relativePath.endsWith(".pdf")) {
          resolveStarted.countDown()
          check(releaseResolve.await(5, TimeUnit.SECONDS)) { "Timed out waiting for resolve gate" }
        }
      }
      val vm = createViewModel(defaultDispatcher = workerDispatcher)
      awaitUntil { vm.uiState.value.typeSummaries.isNotEmpty() }

      gateArmed.set(true)
      vm.selectLens(FilesLens.TYPES)
      vm.selectType(FileTypeCategory.PDFS)
      awaitUntil { resolveStarted.count == 0L }

      vm.setSortOrder(FilesSortOrder.LARGEST)
      releaseResolve.countDown()

      awaitUntil { !vm.uiState.value.isLoadingTypeFiles && vm.uiState.value.typeFiles.isNotEmpty() }
      assertThat(vm.uiState.value.sortOrder).isEqualTo(FilesSortOrder.LARGEST)
      assertThat(vm.uiState.value.typeFiles.first().name).isEqualTo("Big.pdf")
      assertThat(vm.uiState.value.typeFiles.last().name).isEqualTo("Aaa_Small.pdf")
    } finally {
      releaseResolve.countDown()
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun indexProgressCompleted_reusesAlreadyAppliedFreshSnapshotWithoutRescan() {
    fakeStorage.useSnapshotCaching = true
    val vm = createViewModel()
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)

    // Coalesced cold-start case: IndexProgress.Completed arrives with the same fresh snapshot version.
    fakeIndexer.emitProgress(IndexProgress.Completed(indexedCount = 1, skippedCount = 0, removedCount = 0))
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)
    assertThat(vm.uiState.value.typeSummaries).isNotEmpty()
  }

  @Test
  fun projectionCache_preservesTypeFilesAndDossiersAcrossSameDayClockTicksAndUpdatesOnNextDay() {
    var currentClock = nowMillis
    val localToday = java.time.Instant.ofEpochMilli(nowMillis)
      .atZone(java.time.ZoneId.systemDefault())
      .toLocalDate()
    val leaseFile = File(storageRoot, "Download/Lease_2027.pdf")
    val origFile = File(storageRoot, "Documents/Policy_Original.pdf")
    val copyFile = File(storageRoot, "Download/Policy_Copy.pdf")
    val leaseMeta = DocumentMetadata(
      id = DocumentId("Download/Lease_2027.pdf"),
      displayName = "Lease_2027.pdf",
      type = DocumentType.PDF,
      sizeBytes = leaseFile.length(),
      lastModifiedEpochMillis = leaseFile.lastModified(),
    )
    val origMeta = DocumentMetadata(
      id = DocumentId("Documents/Policy_Original.pdf"),
      displayName = "Policy_Original.pdf",
      type = DocumentType.PDF,
      sizeBytes = origFile.length(),
      lastModifiedEpochMillis = origFile.lastModified(),
    )
    val copyMeta = DocumentMetadata(
      id = DocumentId("Download/Policy_Copy.pdf"),
      displayName = "Policy_Copy.pdf",
      type = DocumentType.PDF,
      sizeBytes = copyFile.length(),
      lastModifiedEpochMillis = copyFile.lastModified(),
    )
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("dl-cache"),
        status = InsightStatus.NEW,
        documentIds = listOf(leaseMeta.id),
        createdAtEpochMillis = nowMillis,
        title = "Lease renewal",
        dueDateIso = localToday.plusDays(12).toString(),
        contextSnippet = "Renews in 12 days",
      ),
      Insight.Duplicate(
        id = InsightId("dup-cache"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowMillis,
        group = DuplicateGroup(
          kind = DuplicateKind.EXACT,
          suggestedKeepId = origMeta.id,
          members = listOf(origMeta, copyMeta),
        ),
      ),
    )
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-lease", name = "Lease", documentIds = listOf(leaseMeta.id)),
    )

    var resolveCount = 0
    val vm = createViewModel(
      clockMillis = {
        currentClock += 100L
        currentClock
      },
    )
    settle()

    vm.selectLens(FilesLens.TYPES)
    vm.selectType(FileTypeCategory.PDFS)
    settle()
    val initialTypeFiles = vm.uiState.value.typeFiles
    val initialDossiers = vm.uiState.value.dossiers
    assertThat(initialTypeFiles).isNotEmpty()
    assertThat(initialDossiers.single().deadline?.badgeLabel).isEqualTo("Due in 12d")

    fakeStorage.onResolveFile = { resolveCount++ }
    vm.selectLens(FilesLens.TRASH)
    settle()
    vm.selectLens(FilesLens.FOLDERS)
    settle()

    assertThat(resolveCount).isEqualTo(0)
    assertThat(vm.uiState.value.typeFiles).isSameInstanceAs(initialTypeFiles)
    assertThat(vm.uiState.value.dossiers).isSameInstanceAs(initialDossiers)

    currentClock += TimeUnit.DAYS.toMillis(1L)
    vm.selectLens(FilesLens.TRASH)
    settle()

    assertThat(vm.uiState.value.dossiers.single().deadline?.badgeLabel).isEqualTo("Due in 11d")
  }

  @Test
  fun deadlineFiltering_excludesPastAndDismissedPicksSoonestAndRejectsExpiredSheet() {
    val docA = File(storageRoot, "Download/PolicyA.pdf").apply {
      parentFile?.mkdirs()
      writeText("policy a")
    }
    File(storageRoot, "Download/PolicyB.pdf").apply {
      parentFile?.mkdirs()
      writeText("policy b")
    }
    val idA = DocumentId("Download/PolicyA.pdf")
    val idB = DocumentId("Download/PolicyB.pdf")
    val localToday = java.time.Instant.ofEpochMilli(nowMillis)
      .atZone(java.time.ZoneId.systemDefault())
      .toLocalDate()

    val expiredDeadline = Insight.Deadline(
      id = InsightId("dl-expired"),
      status = InsightStatus.NEW,
      documentIds = listOf(idA),
      createdAtEpochMillis = nowMillis - 5_000L,
      title = "Old policy expired",
      dueDateIso = localToday.minusDays(2).toString(),
      contextSnippet = "Expired two days ago",
    )
    val dismissedSoonest = Insight.Deadline(
      id = InsightId("dl-dismissed"),
      status = InsightStatus.DISMISSED,
      documentIds = listOf(idA),
      createdAtEpochMillis = nowMillis - 4_000L,
      title = "Dismissed soonest",
      dueDateIso = localToday.plusDays(1).toString(),
      contextSnippet = "Ignored",
    )
    val laterDeadline = Insight.Deadline(
      id = InsightId("dl-later"),
      status = InsightStatus.NEW,
      documentIds = listOf(idA),
      createdAtEpochMillis = nowMillis - 3_000L,
      title = "Later renewal",
      dueDateIso = localToday.plusDays(20).toString(),
      contextSnippet = "Later context",
    )
    val soonerDeadline = Insight.Deadline(
      id = InsightId("dl-sooner"),
      status = InsightStatus.NEW,
      documentIds = listOf(idA, idB),
      createdAtEpochMillis = nowMillis - 2_000L,
      title = "Sooner payment",
      dueDateIso = localToday.plusDays(5).toString(),
      contextSnippet = "Amount due \$95.00",
    )

    fakeInsights.insightsFlow.value = listOf(expiredDeadline, dismissedSoonest, laterDeadline, soonerDeadline)
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-policies", name = "Policies", documentIds = listOf(idA, idB)),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(docA.parentFile!!)
    settle()

    val itemA = vm.uiState.value.files.first { it.name == docA.name }
    assertThat(itemA.badge).isEqualTo(FileBadge(InsightId("dl-sooner"), "Due in 5d", FileBadgeKind.DEADLINE))

    val dossierDeadline = vm.uiState.value.dossiers.single().deadline
    assertThat(dossierDeadline).isEqualTo(
      DossierDeadlineUi(
        title = "Sooner payment",
        dueDateIso = localToday.plusDays(5).toString(),
        badgeLabel = "Due in 5d",
        contextSnippet = "Amount due \$95.00",
      ),
    )

    // When only expired or dismissed deadlines remain, no file badge or dossier deadline is shown.
    fakeInsights.insightsFlow.value = listOf(expiredDeadline, dismissedSoonest)
    settle()
    assertThat(vm.uiState.value.files.first { it.name == docA.name }.badge).isNull()
    assertThat(vm.uiState.value.dossiers.single().deadline).isNull()

    // Calling openInsightSheet with a stale expired badge rejects it as inactive.
    val staleExpiredItem = vm.uiState.value.files.first { it.name == docA.name }.copy(
      badge = FileBadge(InsightId("dl-expired"), "Due today", FileBadgeKind.DEADLINE),
    )
    vm.openInsightSheet(staleExpiredItem)
    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Insight is no longer active")
  }

  @Test
  fun refreshCurrentDate_expiresStaleBadgesDossierDeadlinesAndOpenSheetAcrossMidnight() {
    val docA = File(storageRoot, "Download/RolloverA.pdf").apply {
      parentFile?.mkdirs()
      writeText("rollover a")
    }
    val docB = File(storageRoot, "Download/RolloverB.pdf").apply {
      parentFile?.mkdirs()
      writeText("rollover b")
    }
    val idA = DocumentId("Download/RolloverA.pdf")
    val idB = DocumentId("Download/RolloverB.pdf")
    val zoneId = java.time.ZoneId.systemDefault()
    val day0 = java.time.Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    val day1 = day0.plusDays(1)
    val day2 = day0.plusDays(2)
    var currentNowMillis = nowMillis

    val deadlineDay0 = Insight.Deadline(
      id = InsightId("dl-day0"),
      status = InsightStatus.NEW,
      documentIds = listOf(idA),
      createdAtEpochMillis = nowMillis - 2_000L,
      title = "Due day zero",
      dueDateIso = day0.toString(),
      contextSnippet = "Pay by midnight",
    )
    val deadlineDay1 = Insight.Deadline(
      id = InsightId("dl-day1"),
      status = InsightStatus.NEW,
      documentIds = listOf(idB),
      createdAtEpochMillis = nowMillis - 1_000L,
      title = "Due day one",
      dueDateIso = day1.toString(),
      contextSnippet = "Pay tomorrow",
    )
    fakeInsights.insightsFlow.value = listOf(deadlineDay0)
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-rollover", name = "Bills", documentIds = listOf(idA, idB)),
    )

    val vm = createViewModel(clockMillis = { currentNowMillis })
    vm.navigateToDirectory(docA.parentFile!!)
    settle()

    val itemA = vm.uiState.value.files.first { it.name == docA.name }
    assertThat(itemA.badge).isEqualTo(FileBadge(InsightId("dl-day0"), "Due today", FileBadgeKind.DEADLINE))
    assertThat(vm.uiState.value.dossiers.single().deadline?.dueDateIso).isEqualTo(day0.toString())

    vm.openInsightSheet(itemA)
    assertThat(vm.uiState.value.activeInsightSheet).isInstanceOf(ActiveFileInsightSheet.Deadline::class.java)

    // Advance across midnight to day 1 and call refreshCurrentDate (ON_RESUME path).
    currentNowMillis = day1.atStartOfDay(zoneId).toInstant().toEpochMilli()
    vm.refreshCurrentDate()
    settle()

    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat(vm.uiState.value.files.first { it.name == docA.name }.badge).isNull()
    assertThat(vm.uiState.value.dossiers.single().deadline).isNull()

    // Seed day 1 deadline while on day 1, then cross midnight to day 2 without ON_RESUME refresh.
    fakeInsights.insightsFlow.value = listOf(deadlineDay1)
    settle()
    val staleItemB = vm.uiState.value.files.first { it.name == docB.name }
    assertThat(staleItemB.badge).isEqualTo(FileBadge(InsightId("dl-day1"), "Due today", FileBadgeKind.DEADLINE))
    assertThat(vm.uiState.value.dossiers.single().deadline?.dueDateIso).isEqualTo(day1.toString())

    currentNowMillis = day2.atStartOfDay(zoneId).toInstant().toEpochMilli()
    vm.openInsightSheet(staleItemB)
    settle()

    assertThat(vm.uiState.value.activeInsightSheet).isNull()
    assertThat((vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message).text)
      .isEqualTo("Insight is no longer active")
    assertThat(vm.uiState.value.files.first { it.name == docB.name }.badge).isNull()
    assertThat(vm.uiState.value.dossiers.single().deadline).isNull()
  }

  @Test
  fun selectType_rapidDeselectAndReselectWithConstantClockRepopulatesTypeFiles() {
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "sfm-select-type-seq-test")
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    try {
      val vm = createViewModel(defaultDispatcher = workerDispatcher)
      awaitUntil { vm.uiState.value.typeSummaries.isNotEmpty() }

      vm.selectLens(FilesLens.TYPES)
      vm.selectType(FileTypeCategory.PDFS)
      awaitUntil { !vm.uiState.value.isLoadingTypeFiles && vm.uiState.value.typeFiles.isNotEmpty() }

      // Rapid A -> null -> A with constant clockMillis must still emit and repopulate typeFiles.
      vm.selectType(null)
      vm.selectType(FileTypeCategory.PDFS)

      awaitUntil { !vm.uiState.value.isLoadingTypeFiles && vm.uiState.value.typeFiles.isNotEmpty() }
      assertThat(vm.uiState.value.selectedType).isEqualTo(FileTypeCategory.PDFS)
      assertThat(vm.uiState.value.typeFiles.map { it.name })
        .containsExactly("Lease_2027.pdf", "Policy_Copy.pdf", "Policy_Original.pdf")
    } finally {
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun selectLens_duringColdStartWalkJoinsInFlightScanWithoutRestarting() {
    val scanGate = CompletableDeferred<Unit>()
    fakeStorage.onBeforeScan = { scanGate.await() }

    val vm = createViewModel()
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)

    vm.selectLens(FilesLens.TYPES)
    settle()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(1)

    scanGate.complete(Unit)
    settle()

    assertThat(fakeStorage.scanCount).isEqualTo(1)
    assertThat(vm.uiState.value.typeSummaries).isNotEmpty()
  }

  @Test
  fun trashDirectory_staysHiddenInDossiersAfterTrashCommitsAndReappearsOnRestore() {
    val receiptsDir = File(storageRoot, "Download/Receipts").apply { mkdirs() }
    File(receiptsDir, "Receipt_2026.pdf").writeText("receipt bytes")
    val receiptId = DocumentId("Download/Receipts/Receipt_2026.pdf")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-receipts", name = "Receipts", documentIds = listOf(receiptId)),
    )

    val vm = createViewModel()
    vm.navigateToDirectory(File(storageRoot, "Download"))
    settle()
    assertThat(vm.uiState.value.dossiers).hasSize(1)

    val receiptsFolder = vm.uiState.value.folders.first { it.name == "Receipts" }
    vm.trashItem(receiptsFolder)
    settle()

    // While dossierRepository still emits the pre-sync dossier, the trashed directory stays hidden.
    assertThat(vm.uiState.value.dossiers).isEmpty()
    assertThat(vm.uiState.value.trashedItems).hasSize(1)

    vm.restoreTrashedDocument(vm.uiState.value.trashedItems.single())
    settle()

    assertThat(vm.uiState.value.dossiers).hasSize(1)
    assertThat(vm.uiState.value.dossiers.single().id).isEqualTo("dos-receipts")
  }

  @Test
  fun confirmFolderPicker_moveOverlaySurvivesNavigationWhileInFlightAndClearsOnCommit() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val moveStarted = CountDownLatch(1)
    val allowMoveToFinish = CountDownLatch(1)
    fakeStorage.onBeforeMove = { file ->
      if (file.name == "Lease_2027.pdf") {
        moveStarted.countDown()
        check(allowMoveToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting for move gate" }
      }
    }
    try {
      val vm = createViewModel(appScope = appScope)
      val downloadDir = File(storageRoot, "Download")
      val documentsDir = File(storageRoot, "Documents")
      vm.navigateToDirectory(downloadDir)
      awaitUntil {
        vm.uiState.value.files.any { it.name == "Lease_2027.pdf" } &&
          vm.uiState.value.typeSummaries.isNotEmpty()
      }
      val initialPdfCount = vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount
      val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }

      vm.openFolderPicker(lease, FolderPickerMode.MOVE)
      awaitUntil { vm.uiState.value.folderPicker != null }
      vm.navigateFolderPicker(documentsDir)
      awaitUntil { vm.uiState.value.folderPicker?.currentDirectory == documentsDir.canonicalFile }
      vm.confirmFolderPicker()

      awaitUntil { moveStarted.count == 0L }
      assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Lease_2027.pdf")
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount)
        .isEqualTo(initialPdfCount - 1)

      // Navigating away and back while the move is still in flight must not clear the pending move overlay.
      vm.navigateToDirectory(documentsDir)
      awaitUntil { vm.uiState.value.currentDirectory == documentsDir.canonicalFile }
      vm.navigateToDirectory(downloadDir)
      awaitUntil { vm.uiState.value.currentDirectory == downloadDir.canonicalFile }
      assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Lease_2027.pdf")

      allowMoveToFinish.countDown()
      awaitUntil { File(documentsDir, "Lease_2027.pdf").isFile }
      awaitUntil {
        vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.PDFS }.fileCount == initialPdfCount
      }
      assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Lease_2027.pdf")
    } finally {
      allowMoveToFinish.countDown()
      appScope.cancel()
    }
  }

  private fun awaitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
    while (!condition()) {
      settle()
      if (System.nanoTime() > deadline) {
        error("Timed out waiting for condition")
      }
      Thread.sleep(5L)
    }
  }

  private fun subscribeToUiState(vm: FilesViewModel): kotlinx.coroutines.Job =
    testAppScope.launch { vm.uiState.collect {} }

  @Test
  fun liveUpdates_newScreenshotUpdatesFilesAndTypeSummariesFromMediaStoreAndDirectoryEvents() {
    val vm = createViewModel()
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots")
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      val initialImageCount = vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount

      // MediaStore notification (e.g. screenshot written behind FUSE).
      val shot1 = File(screenshotsDir, "Screenshot_001.png").apply { writeText("screenshot 1") }
      fakeStorageObserver.emitExternalStorageChange()
      settle()
      assertThat(vm.uiState.value.files.map { it.name }).contains(shot1.name)
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount)
        .isEqualTo(initialImageCount + 1)

      // Direct directory FileObserver notification.
      val shot2 = File(screenshotsDir, "Screenshot_002.png").apply { writeText("screenshot 2 bytes") }
      fakeStorageObserver.emitDirectoryChange(screenshotsDir)
      settle()
      assertThat(vm.uiState.value.files.map { it.name }).containsAtLeast(shot1.name, shot2.name)
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount)
        .isEqualTo(initialImageCount + 2)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_screenshotInChildFolderUpdatesParentFolderCountAndSize() {
    val vm = createViewModel()
    val picturesDir = File(storageRoot, "Pictures")
    val screenshotsDir = File(picturesDir, "Screenshots")
    vm.navigateToDirectory(picturesDir)
    settle()

    val initialFolder = vm.uiState.value.folders.first { it.name == "Screenshots" }
    val sub = subscribeToUiState(vm)
    try {
      settle()
      val addedPayload = "new screenshot payload bytes"
      File(screenshotsDir, "Screenshot_Nested.png").writeText(addedPayload)
      fakeStorageObserver.emitExternalStorageChange()
      settle()

      val updatedFolder = vm.uiState.value.folders.first { it.name == "Screenshots" }
      assertThat(updatedFolder.childCount).isEqualTo((initialFolder.childCount ?: 0) + 1)
      assertThat(updatedFolder.sizeBytes).isEqualTo((initialFolder.sizeBytes ?: 0L) + addedPayload.length)

      // Adding a second file increments childCount and size as well.
      File(screenshotsDir, "Screenshot_Nested_2.png").writeText("second")
      fakeStorageObserver.emitExternalStorageChange()
      settle()
      val updatedAgain = vm.uiState.value.folders.first { it.name == "Screenshots" }
      assertThat(updatedAgain.childCount).isEqualTo((updatedFolder.childCount ?: 0) + 1)
      assertThat(updatedAgain.sizeBytes).isEqualTo((updatedFolder.sizeBytes ?: 0L) + "second".length)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_newScreenshotUpdatesTypesLensImagesListAndSummaries() {
    val vm = createViewModel()
    vm.selectLens(FilesLens.TYPES)
    settle()
    vm.selectType(FileTypeCategory.IMAGES)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      val initialCount = vm.uiState.value.typeFiles.size
      File(storageRoot, "Pictures/Screenshots/Screenshot_Types.png").writeText("types shot")
      fakeStorageObserver.emitExternalStorageChange()
      settle()

      assertThat(vm.uiState.value.typeFiles.map { it.name }).contains("Screenshot_Types.png")
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount)
        .isEqualTo(initialCount + 1)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_tracksWatchedDirectoryAcrossNavigationAndStopsWhenUnsubscribed() {
    val vm = createViewModel()
    val downloadDir = File(storageRoot, "Download").canonicalFile
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots").canonicalFile
    val sub = subscribeToUiState(vm)
    settle()

    assertThat(fakeStorageObserver.isExternalObserved).isTrue()
    assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(storageRoot.canonicalFile)

    vm.navigateToDirectory(downloadDir)
    settle()
    assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(downloadDir)

    vm.navigateToDirectory(screenshotsDir)
    settle()
    assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(screenshotsDir)

    vm.selectLens(FilesLens.TRASH)
    settle()
    assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(trashDir)

    sub.cancel()
    settle()
    assertThat(fakeStorageObserver.isExternalObserved).isFalse()
    assertThat(fakeStorageObserver.activeWatchedDirectories).isEmpty()
  }

  @Test
  fun liveUpdates_reconcilesChangesAddedWhileUnsubscribedOnResubscribe() {
    val vm = createViewModel()
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots")
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val firstSub = subscribeToUiState(vm)
    settle()
    firstSub.cancel()
    settle()

    // File arrives while backgrounded / on another tab.
    File(screenshotsDir, "Screenshot_WhileAway.png").writeText("away shot")
    assertThat(vm.uiState.value.files.map { it.name }).doesNotContain("Screenshot_WhileAway.png")

    val secondSub = subscribeToUiState(vm)
    try {
      settle()
      assertThat(vm.uiState.value.files.map { it.name }).contains("Screenshot_WhileAway.png")
    } finally {
      secondSub.cancel()
    }
  }

  @Test
  fun liveUpdates_invalidatesCachedScanSnapshotOnExternalChangeAndResubscribe() {
    fakeStorage.useSnapshotCaching = true
    val vm = createViewModel()
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots")
    vm.navigateToDirectory(screenshotsDir)
    settle()
    val initialScans = fakeStorage.scanCount
    val initialImageCount = vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount

    val firstSub = subscribeToUiState(vm)
    try {
      settle()
      File(screenshotsDir, "Screenshot_Cached_1.png").writeText("cached 1")
      fakeStorageObserver.emitExternalStorageChange()
      settle()

      assertThat(fakeStorage.scanCount).isEqualTo(initialScans + 1)
      assertThat(vm.uiState.value.files.map { it.name }).contains("Screenshot_Cached_1.png")
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount)
        .isEqualTo(initialImageCount + 1)
    } finally {
      firstSub.cancel()
      settle()
    }

    File(screenshotsDir, "Screenshot_Cached_2.png").writeText("cached 2")
    val secondSub = subscribeToUiState(vm)
    try {
      settle()
      assertThat(fakeStorage.scanCount).isEqualTo(initialScans + 2)
      assertThat(vm.uiState.value.files.map { it.name })
        .containsAtLeast("Screenshot_Cached_1.png", "Screenshot_Cached_2.png")
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount)
        .isEqualTo(initialImageCount + 2)
    } finally {
      secondSub.cancel()
    }
  }

  @Test
  fun liveUpdates_externalDeletionOfCurrentDirectoryFallsBackToParentAndReTargetsWatcher() {
    val vm = createViewModel()
    val picturesDir = File(storageRoot, "Pictures").canonicalFile
    val screenshotsDir = File(picturesDir, "Screenshots").canonicalFile
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(screenshotsDir)

      screenshotsDir.deleteRecursively()
      fakeStorageObserver.emitDirectoryChange(screenshotsDir)
      settle()

      assertThat(vm.uiState.value.currentDirectory).isEqualTo(picturesDir)
      assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(picturesDir)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_coalescesBurstEventsWithinDebounceWindows() {
    val vm = createViewModel(
      liveDirectoryRefreshDelayMillis = 200L,
      liveScanRefreshDelayMillis = 500L,
    )
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots")
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      val baselineListCalls = fakeStorage.listDirectoryCount
      val baselineScanCalls = fakeStorage.scanCount

      repeat(5) { idx ->
        File(screenshotsDir, "Burst_$idx.png").writeText("burst $idx")
        fakeStorageObserver.emitDirectoryChange(screenshotsDir)
        fakeStorageObserver.emitExternalStorageChange()
      }
      ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(100L))
      assertThat(fakeStorage.listDirectoryCount).isEqualTo(baselineListCalls)
      assertThat(fakeStorage.scanCount).isEqualTo(baselineScanCalls)

      ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(150L))
      settle()
      assertThat(fakeStorage.listDirectoryCount).isEqualTo(baselineListCalls + 1)
      assertThat(fakeStorage.scanCount).isEqualTo(baselineScanCalls)
      assertThat(vm.uiState.value.files.map { it.name }).contains("Burst_4.png")

      ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(350L))
      settle()
      assertThat(fakeStorage.scanCount).isEqualTo(baselineScanCalls + 1)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_externalDeletionPrunesSelectionAndExitsSelectionMode() {
    val vm = createViewModel()
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots")
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val ticket = vm.uiState.value.files.first { it.name == "Ticket.png" }
    vm.startSelection(ticket)
    assertThat(vm.uiState.value.isSelectionMode).isTrue()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      File(screenshotsDir, "Ticket.png").delete()
      fakeStorageObserver.emitDirectoryChange(screenshotsDir)
      settle()

      assertThat(vm.uiState.value.selectedPaths).isEmpty()
      assertThat(vm.uiState.value.isSelectionMode).isFalse()
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_externalTrashMutationUpdatesTrashLens() {
    val vm = createViewModel()
    vm.selectLens(FilesLens.TRASH)
    settle()
    assertThat(vm.uiState.value.trashedItems).isEmpty()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      fakeStorage.injectExternalTrashEntry(
        TrashedDocument(
          id = DocumentId("Download/External_Trashed.pdf"),
          displayName = "External_Trashed.pdf",
          originalPath = "Download/External_Trashed.pdf",
          trashedAtEpochMillis = nowMillis,
          sizeBytes = 512L,
        ),
      )
      fakeStorageObserver.emitDirectoryChange(trashDir)
      settle()

      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName })
        .containsExactly("External_Trashed.pdf")
      assertThat(vm.uiState.value.totalTrashBytes).isEqualTo(512L)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_noOpExternalChangeDoesNotChurnUiStateOrNowEpochMillis() {
    var clockValue = nowMillis
    val vm = createViewModel(clockMillis = { ++clockValue })
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots")
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      val stateBefore = vm.uiState.value
      val emissions = mutableListOf<FilesUiState>()
      val collector = testAppScope.launch { vm.uiState.collect { emissions.add(it) } }
      try {
        emissions.clear()
        fakeStorageObserver.emitExternalStorageChange()
        settle()

        assertThat(vm.uiState.value).isSameInstanceAs(stateBefore)
        assertThat(vm.uiState.value.nowEpochMillis).isEqualTo(stateBefore.nowEpochMillis)
        assertThat(emissions).isEmpty()
      } finally {
        collector.cancel()
      }
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_rearmsDirectoryWatcherAfterDeleteAndRecreateAtSamePath() {
    val vm = createViewModel()
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots").canonicalFile
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      val initialStarts = fakeStorageObserver.watchStartCount(screenshotsDir)
      assertThat(initialStarts).isEqualTo(1)

      screenshotsDir.deleteRecursively()
      screenshotsDir.mkdirs()
      File(screenshotsDir, "Recreated.png").writeText("recreated")
      fakeStorageObserver.emitDirectoryChangeAndClose(screenshotsDir)
      settle()

      assertThat(vm.uiState.value.currentDirectory).isEqualTo(screenshotsDir)
      assertThat(fakeStorageObserver.watchStartCount(screenshotsDir)).isEqualTo(initialStarts + 1)
      assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(screenshotsDir)
      assertThat(vm.uiState.value.files.map { it.name }).contains("Recreated.png")

      File(screenshotsDir, "AfterRearm.png").writeText("after rearm")
      fakeStorageObserver.emitDirectoryChange(screenshotsDir)
      settle()
      assertThat(vm.uiState.value.files.map { it.name }).containsAtLeast("Recreated.png", "AfterRearm.png")
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_rearmsTrashWatcherWhenTrashDirectoryIsCreatedLater() {
    trashDir.deleteRecursively()
    val vm = createViewModel()
    vm.selectLens(FilesLens.TRASH)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      assertThat(fakeStorageObserver.watchStartCount(trashDir)).isEqualTo(0)
      assertThat(fakeStorageObserver.activeWatchedDirectories).isEmpty()

      fakeStorage.injectExternalTrashEntry(
        TrashedDocument(
          id = DocumentId("Download/First_Trashed.pdf"),
          displayName = "First_Trashed.pdf",
          originalPath = "Download/First_Trashed.pdf",
          trashedAtEpochMillis = nowMillis,
          sizeBytes = 128L,
        ),
      )
      vm.refresh()
      settle()

      assertThat(fakeStorageObserver.watchStartCount(trashDir)).isEqualTo(1)
      assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(trashDir.canonicalFile)

      fakeStorage.injectExternalTrashEntry(
        TrashedDocument(
          id = DocumentId("Download/Second_Trashed.pdf"),
          displayName = "Second_Trashed.pdf",
          originalPath = "Download/Second_Trashed.pdf",
          trashedAtEpochMillis = nowMillis,
          sizeBytes = 256L,
        ),
      )
      fakeStorageObserver.emitDirectoryChange(trashDir)
      settle()

      assertThat(vm.uiState.value.trashedItems.map { it.document.displayName })
        .containsExactly("First_Trashed.pdf", "Second_Trashed.pdf")
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_trashLensIgnoresMediaStoreEventsUntilSwitchingBack() {
    fakeStorage.useSnapshotCaching = true
    val vm = createViewModel()
    vm.selectLens(FilesLens.TRASH)
    settle()

    val sub = subscribeToUiState(vm)
    try {
      settle()
      val baselineScans = fakeStorage.scanCount
      val baselineTrashLoads = fakeStorage.listTrashCount

      File(storageRoot, "Pictures/Screenshots/MediaWhileOnTrash.png").writeText("media shot")
      fakeStorageObserver.emitExternalStorageChange()
      settle()

      assertThat(fakeStorage.scanCount).isEqualTo(baselineScans)
      assertThat(fakeStorage.listTrashCount).isEqualTo(baselineTrashLoads)

      vm.selectLens(FilesLens.TYPES)
      settle()
      assertThat(fakeStorage.scanCount).isEqualTo(baselineScans + 1)
      assertThat(vm.uiState.value.typeSummaries.first { it.bucket == FileTypeCategory.IMAGES }.fileCount)
        .isEqualTo(2)
    } finally {
      sub.cancel()
    }
  }

  @Test
  fun liveUpdates_unsubscribeGracePeriodAvoidsChurnOnBriefRotationAndReconcilesAfterTimeout() {
    fakeStorage.useSnapshotCaching = true
    val vm = createViewModel(liveSubscriptionStopTimeoutMillis = 5_000L)
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots").canonicalFile
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val firstSub = subscribeToUiState(vm)
    settle()
    val baselineScans = fakeStorage.scanCount
    val baselineStarts = fakeStorageObserver.watchStartCount(screenshotsDir)

    firstSub.cancel()
    ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(2_000L))
    assertThat(fakeStorageObserver.isExternalObserved).isTrue()
    assertThat(fakeStorageObserver.activeWatchedDirectories).containsExactly(screenshotsDir)

    val secondSub = subscribeToUiState(vm)
    settle()
    assertThat(fakeStorage.scanCount).isEqualTo(baselineScans)
    assertThat(fakeStorageObserver.watchStartCount(screenshotsDir)).isEqualTo(baselineStarts)

    secondSub.cancel()
    ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(5_000L))
    settle()
    assertThat(fakeStorageObserver.isExternalObserved).isFalse()
    assertThat(fakeStorageObserver.activeWatchedDirectories).isEmpty()

    File(screenshotsDir, "Screenshot_AfterTimeout.png").writeText("after timeout")
    val thirdSub = subscribeToUiState(vm)
    try {
      settle()
      assertThat(fakeStorage.scanCount).isEqualTo(baselineScans + 1)
      assertThat(vm.uiState.value.files.map { it.name }).contains("Screenshot_AfterTimeout.png")
    } finally {
      thirdSub.cancel()
    }
  }

  @Test
  fun liveUpdates_folderPickerWatchesTargetDirectoryGuardedAgainstStaleOverwriteAndRefreshesOnResubscribe() {
    val vm = createViewModel()
    val downloadDir = File(storageRoot, "Download").canonicalFile
    val screenshotsDir = File(storageRoot, "Pictures/Screenshots").canonicalFile
    vm.navigateToDirectory(downloadDir)
    settle()
    val lease = vm.uiState.value.files.first { it.name == "Lease_2027.pdf" }
    val notes = vm.uiState.value.files.first { it.name == "Notes.txt" }
    vm.navigateToDirectory(screenshotsDir)
    settle()

    val firstSub = subscribeToUiState(vm)
    settle()
    vm.openFolderPicker(lease, FolderPickerMode.MOVE)
    settle()
    assertThat(fakeStorageObserver.activeWatchedDirectories).containsAtLeast(screenshotsDir, downloadDir)

    File(downloadDir, "NewTargetDir").mkdirs()
    fakeStorageObserver.emitDirectoryChange(downloadDir)
    settle()
    assertThat(vm.uiState.value.folderPicker?.subdirectories?.map { it.name }).contains("NewTargetDir")

    // Stale overwrite guard: suspend in-flight picker refresh for lease, replace picker with notes, then resume.
    val gate = CompletableDeferred<Unit>()
    var gated = false
    fakeStorage.onBeforeListDirectory = { dir ->
      if (!gated && dir.canonicalFile == downloadDir) {
        gated = true
        gate.await()
      }
    }
    fakeStorageObserver.emitDirectoryChange(downloadDir)
    settle()
    assertThat(gated).isTrue()

    vm.dismissFolderPicker()
    vm.openFolderPicker(notes, FolderPickerMode.MOVE)
    settle()
    assertThat(vm.uiState.value.folderPicker?.sources?.map { it.name }).containsExactly("Notes.txt")

    gate.complete(Unit)
    settle()
    assertThat(vm.uiState.value.folderPicker?.sources?.map { it.name }).containsExactly("Notes.txt")

    // Resubscribe refreshes open folder picker.
    firstSub.cancel()
    settle()
    File(downloadDir, "AddedWhileAway").mkdirs()
    val secondSub = subscribeToUiState(vm)
    try {
      settle()
      assertThat(vm.uiState.value.folderPicker?.subdirectories?.map { it.name }).contains("AddedWhileAway")
    } finally {
      secondSub.cancel()
    }
  }

  @Test
  fun liveUpdates_externalRemovalInDossierDetailPrunesSelectionAndExitsSelectionMode() {
    val ticketId = DocumentId("Pictures/Screenshots/Ticket.png")
    val leaseId = DocumentId("Download/Lease_2027.pdf")
    val dossier = Dossier(id = "dos-shots", name = "Screenshots", documentIds = listOf(ticketId, leaseId))
    fakeDossiers.dossiersFlow.value = listOf(dossier)

    val vm = createViewModel()
    vm.selectLens(FilesLens.DOSSIERS)
    settle()
    vm.openDossier(dossier.id)
    settle()

    val ticketItem = vm.uiState.value.activeDossier!!.files.first { it.name == "Ticket.png" }
    vm.startSelection(ticketItem)
    assertThat(vm.uiState.value.isSelectionMode).isTrue()

    // Removing the selected file from the dossier exits selection mode cleanly.
    fakeDossiers.dossiersFlow.value = listOf(dossier.copy(documentIds = listOf(leaseId)))
    settle()
    assertThat(vm.uiState.value.selectedPaths).isEmpty()
    assertThat(vm.uiState.value.isSelectionMode).isFalse()

    // Removing the active dossier while a file is selected also clears selection and exits selection mode.
    val leaseItem = vm.uiState.value.activeDossier!!.files.first { it.name == "Lease_2027.pdf" }
    vm.startSelection(leaseItem)
    assertThat(vm.uiState.value.isSelectionMode).isTrue()
    fakeDossiers.dossiersFlow.value = emptyList()
    settle()
    assertThat(vm.uiState.value.activeDossierId).isNull()
    assertThat(vm.uiState.value.selectedPaths).isEmpty()
    assertThat(vm.uiState.value.isSelectionMode).isFalse()
  }

  private class FakeStorageChangeObserver : StorageChangeObserver {
    private val activeDirectoryChannels = HashMap<File, MutableList<Channel<Unit>>>()
    private val watchStartCounts = HashMap<File, Int>()
    private val externalFlow = MutableSharedFlow<Unit>(
      extraBufferCapacity = 16,
      onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val activeWatchedDirectories: Set<File>
      get() = activeDirectoryChannels.filterValues { it.isNotEmpty() }.keys.toSet()
    var isExternalObserved = false
      private set

    fun watchStartCount(directory: File): Int = watchStartCounts[directory.canonicalFile] ?: 0

    override fun observeDirectoryChanges(directory: File): Flow<Unit> = flow {
      val canonical = directory.canonicalFile
      if (!canonical.isDirectory) return@flow
      val channel = Channel<Unit>(Channel.UNLIMITED)
      watchStartCounts[canonical] = (watchStartCounts[canonical] ?: 0) + 1
      activeDirectoryChannels.getOrPut(canonical) { mutableListOf() }.add(channel)
      try {
        for (event in channel) {
          emit(event)
        }
      } finally {
        activeDirectoryChannels[canonical]?.let { channels ->
          channels.remove(channel)
          if (channels.isEmpty()) {
            activeDirectoryChannels.remove(canonical)
          }
        }
        channel.close()
      }
    }

    override fun observeExternalStorageChanges(): Flow<Unit> =
      externalFlow.asSharedFlow()
        .onStart { isExternalObserved = true }
        .onCompletion { isExternalObserved = false }

    fun emitDirectoryChange(directory: File) {
      activeDirectoryChannels[directory.canonicalFile]?.toList()?.forEach { it.trySend(Unit) }
    }

    fun emitDirectoryChangeAndClose(directory: File) {
      activeDirectoryChannels[directory.canonicalFile]?.toList()?.forEach { channel ->
        channel.trySend(Unit)
        channel.close()
      }
    }

    fun emitExternalStorageChange() {
      externalFlow.tryEmit(Unit)
    }
  }

  private class FakeDocumentIndexer : DocumentIndexer {
    private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
    override val progress: StateFlow<IndexProgress> = _progress
    var indexedMetadata: List<DocumentMetadata> = emptyList()

    fun emitProgress(next: IndexProgress) {
      _progress.value = next
    }

    override suspend fun getIndexedMetadata(): List<DocumentMetadata> = indexedMetadata

    override suspend fun sync(
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      syncMode: IndexSyncMode,
      ocrEnabled: Boolean,
      preferencesProvider: (suspend () -> UserPreferences)?,
      clockMillis: (() -> Long)?,
      onProgress: (IndexProgress) -> Unit,
    ): IndexProgress.Completed = IndexProgress.Completed(indexedCount = 0, skippedCount = 0, removedCount = 0)

    override suspend fun wipeIndex() = Unit
  }

  private class TempDirFileStorageRepository(private val root: File, private val trashDir: File) :
    FileStorageRepository {
    private val trashLock = Any()
    private val trashed = LinkedHashMap<DocumentId, Pair<TrashedDocument, File>>()
    private var cachedSnapshot: List<DocumentMetadata>? = null
    var useSnapshotCaching: Boolean = false

    @Volatile
    var scanCount: Int = 0
      private set

    @Volatile
    var listDirectoryCount: Int = 0
      private set

    @Volatile
    var listTrashCount: Int = 0
      private set

    @Volatile
    var emptyTrashCount: Int = 0
      private set
    var snapshotVersion: Long = 0L
    var onBeforeScan: (suspend () -> Unit)? = null
    var onBeforeListDirectory: (suspend (File) -> Unit)? = null
    var onBeforeListTrash: (suspend () -> Unit)? = null
    var onAfterListTrash: (suspend () -> Unit)? = null
    var onBeforeMove: ((File) -> Unit)? = null
    var onResolveFile: ((DocumentId) -> Unit)? = null
    var onBeforeTrash: ((DocumentId) -> Unit)? = null
    var onAfterTrash: ((DocumentId) -> Unit)? = null
    var onBeforeRestore: ((DocumentId) -> Unit)? = null
    var onAfterRestore: ((DocumentId) -> Unit)? = null
    var onBeforePurge: (() -> Unit)? = null
    var onAfterPurgeEntry: ((TrashedDocument) -> Unit)? = null
    var onAfterPurge: (() -> Unit)? = null

    fun injectExternalTrashEntry(document: TrashedDocument) {
      val payload = File(trashDir, document.displayName).apply {
        parentFile?.mkdirs()
        writeText("trashed")
      }
      synchronized(trashLock) {
        trashed[document.id] = document to payload
      }
    }

    override val scannedDocumentsVersion: Long
      get() = snapshotVersion

    override val hasFreshScanSnapshot: Boolean
      get() = useSnapshotCaching && cachedSnapshot != null

    override suspend fun getScannedDocuments(forceRefresh: Boolean): List<DocumentMetadata> {
      if (useSnapshotCaching && !forceRefresh) {
        cachedSnapshot?.let { return it }
      }
      return scanDocuments()
    }

    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> {
      scanCount += 1
      onBeforeScan?.invoke()
      val rootCanon = root.canonicalFile
      val results = mutableListOf<DocumentMetadata>()
      rootCanon.walkTopDown()
        .onEnter { dir -> dir == rootCanon || !dir.name.startsWith(".") }
        .filter { it.isFile && !it.name.startsWith(".") }
        .forEach { file ->
          val type = DocumentTypeResolver.resolve(file.name)
          val rel = file.canonicalFile.relativeTo(rootCanon).invariantSeparatorsPath
          if (excludedRelativeDirs.none { rel == it || rel.startsWith("$it/") }) {
            results.add(
              DocumentMetadata(DocumentId(rel), file.name, type, file.length(), file.lastModified()),
            )
          }
        }
      if (useSnapshotCaching) {
        cachedSnapshot = results
        snapshotVersion += 1L
      }
      return results
    }

    override fun resolveFile(id: DocumentId): File {
      onResolveFile?.invoke(id)
      return File(root.canonicalFile, id.relativePath).canonicalFile
    }
    override suspend fun computeSha256(id: DocumentId): String = "0"
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun listDirectory(directory: File): List<File> {
      listDirectoryCount += 1
      onBeforeListDirectory?.invoke(directory)
      return directory.listFiles()?.toList().orEmpty()
        .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    override suspend fun renameFile(file: File, newName: String): File? {
      val target = File(file.parentFile ?: return null, newName.trim())
      return if (file.renameTo(target)) target else null
    }

    override suspend fun moveFile(file: File, targetDirectory: File): File? {
      onBeforeMove?.invoke(file)
      val target = uniqueFile(targetDirectory, file.name)
      return if (file.renameTo(target)) target else null
    }

    override suspend fun copyFile(file: File, targetDirectory: File): File? {
      val target = uniqueFile(targetDirectory, file.name)
      if (file.isDirectory) {
        file.copyRecursively(target, overwrite = false)
      } else {
        file.copyTo(target)
      }
      return target
    }

    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument {
      onBeforeTrash?.invoke(id)
      val source = resolveFile(id)
      val payload = uniqueFile(trashDir, source.name)
      val isDirectory = source.isDirectory
      val size = if (isDirectory) {
        source.walkTopDown().filter { it.isFile }.sumOf { it.length().coerceAtLeast(0L) }
      } else {
        source.length()
      }
      source.renameTo(payload)
      val doc = TrashedDocument(id, source.name, id.relativePath, nowEpochMillis, size, isDirectory = isDirectory)
      synchronized(trashLock) {
        trashed[id] = doc to payload
      }
      onAfterTrash?.invoke(id)
      return doc
    }

    override suspend fun restoreDocument(id: DocumentId): Boolean {
      onBeforeRestore?.invoke(id)
      val entry = synchronized(trashLock) { trashed.remove(id) } ?: return false
      val target = resolveFile(id)
      target.parentFile?.mkdirs()
      val restored = entry.second.renameTo(target)
      onAfterRestore?.invoke(id)
      return restored
    }

    override suspend fun listTrashedDocuments(): List<TrashedDocument> {
      listTrashCount += 1
      onBeforeListTrash?.invoke()
      val snapshot = synchronized(trashLock) { trashed.values.map { it.first } }
      onAfterListTrash?.invoke()
      return snapshot
    }

    override suspend fun emptyTrash(): Int {
      emptyTrashCount += 1
      onBeforePurge?.invoke()
      val entries = synchronized(trashLock) { trashed.entries.map { it.key to it.value } }
      for ((id, pair) in entries) {
        pair.second.deleteRecursively()
        synchronized(trashLock) { trashed.remove(id) }
        onAfterPurgeEntry?.invoke(pair.first)
      }
      onAfterPurge?.invoke()
      return entries.size
    }

    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int {
      onBeforePurge?.invoke()
      val entries = synchronized(trashLock) {
        trashed.entries
          .filter { nowEpochMillis - it.value.first.trashedAtEpochMillis >= retentionMillis }
          .map { it.key to it.value }
      }
      for ((id, pair) in entries) {
        pair.second.deleteRecursively()
        synchronized(trashLock) { trashed.remove(id) }
        onAfterPurgeEntry?.invoke(pair.first)
      }
      onAfterPurge?.invoke()
      return entries.size
    }

    private fun uniqueFile(dir: File, name: String): File {
      val initial = File(dir, name)
      if (!initial.exists()) return initial
      val dot = name.lastIndexOf('.')
      val base = if (dot > 0) name.substring(0, dot) else name
      val ext = if (dot > 0) name.substring(dot) else ""
      var i = 1
      while (true) {
        val candidate = File(dir, "$base ($i)$ext")
        if (!candidate.exists()) return candidate
        i++
      }
    }
  }
}
