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
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.CleanupRepository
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
  private lateinit var fakeInsights: FakeInsightRepository
  private lateinit var fakeDossiers: FakeDossierRepository
  private lateinit var fakeIndexer: FakeDocumentIndexer
  private lateinit var testAppScope: CoroutineScope
  private lateinit var fakeCleanup: FakeCleanupRepository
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
    fakeInsights = FakeInsightRepository()
    fakeDossiers = FakeDossierRepository()
    fakeIndexer = FakeDocumentIndexer()
    testAppScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    fakeCleanup = FakeCleanupRepository(reclaimable = 340L * 1_024L * 1_024L)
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
  ): FilesViewModel = FilesViewModel(
    fileStorage = fileStorage,
    storageRootProvider = object : StorageRootProvider {
      override val externalStorageRoot: File = storageRoot
      override val trashDirectory: File = trashDir
    },
    insightRepository = fakeInsights,
    dossierRepository = fakeDossiers,
    cleanupRepository = fakeCleanup,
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
    assertThat(rootState.folders.map { it.name }).doesNotContain(".semantic_file_manager_trash")
    assertThat(rootState.folders.map { it.name }).containsExactly("Documents", "Download", "Pictures")
    assertThat(rootState.storageSummary?.freeLabel).isEqualTo("42.0 GB free")
    assertThat(rootState.storageSummary?.usageLabel).isEqualTo("86.0 GB used of 128.0 GB")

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
      .inOrder()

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
    assertThat(leaseItem.badge).isEqualTo(FileBadge("Due in 12d", FileBadgeKind.DEADLINE))
    assertThat(leaseItem.dossierName).isEqualTo("Apartment")
    assertThat(copyItem.badge).isEqualTo(FileBadge("Duplicate", FileBadgeKind.DUPLICATE))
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
    assertThat(vm.uiState.value.reclaimableBytes).isEqualTo(340L * 1_024L * 1_024L)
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
  fun formatters_formatSizesDatesAndTrashCountdown() {
    assertThat(formatByteSize(512L)).isEqualTo("512 B")
    assertThat(formatByteSize(840L * 1_024L)).isEqualTo("840 KB")
    assertThat(formatByteSize((2.4 * 1_024 * 1_024).toLong())).isEqualTo("2.4 MB")
    assertThat(formatTrashDeletedAgo(nowMillis, nowMillis)).isEqualTo("Deleted today")
    assertThat(formatTrashDeletedAgo(nowMillis - TimeUnit.DAYS.toMillis(14), nowMillis)).isEqualTo("Deleted 14d ago")
    assertThat(computeTrashDaysRemaining(nowMillis - TimeUnit.DAYS.toMillis(14), nowMillis)).isEqualTo(16)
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
    val snackbar = vm.uiState.value.snackbarEvent as FilesSnackbarEvent.Message
    assertThat(snackbar.text).isEqualTo("Could not move items to Trash")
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

    // Default NAME sort.
    assertThat(vm.uiState.value.folders.map { it.name })
      .containsExactly("Android", "Documents", "Download", "EmptyFolder", "Pictures")
      .inOrder()

    // NEWEST sort with alphabetical tie-breaker (Documents before Download).
    vm.setSortOrder(FilesSortOrder.NEWEST)
    assertThat(vm.uiState.value.folders.map { it.name })
      .containsExactly("Documents", "Download", "EmptyFolder", "Android", "Pictures")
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

  private class FakeInsightRepository : InsightRepository {
    val insightsFlow = MutableStateFlow<List<Insight>>(emptyList())
    override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> = insightsFlow
    override suspend fun updateStatus(id: InsightId, status: InsightStatus) = Unit
    override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) = Unit
  }

  private class FakeCleanupRepository(private val reclaimable: Long) : CleanupRepository {
    override suspend fun findDuplicates(): List<DuplicateGroup> = emptyList()
    override suspend fun findLargeAndStaleFiles(
      nowEpochMillis: Long,
      minSizeBytes: Long,
      staleDurationMillis: Long,
    ): List<DocumentMetadata> = emptyList()
    override suspend fun totalReclaimableBytes(): Long = reclaimable
  }

  private class FakeDossierRepository : DossierRepository {
    val dossiersFlow = MutableStateFlow<List<Dossier>>(emptyList())
    var onBeforeCreate: (() -> Unit)? = null
    var onAfterCreate: (() -> Unit)? = null
    override fun observeDossiers(): Flow<List<Dossier>> = dossiersFlow
    override suspend fun renameDossier(id: String, newName: String) {
      dossiersFlow.value = dossiersFlow.value.map {
        if (it.id == id) it.copy(name = newName, isUserRenamed = true) else it
      }
    }
    override suspend fun setPinned(id: String, pinned: Boolean) {
      dossiersFlow.value = dossiersFlow.value.map { if (it.id == id) it.copy(isPinned = pinned) else it }
    }
    override suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier =
      error("Not used in test")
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
  fun dossierParentLabels_mapWhatsAppSentAndPrivateToWhatsApp() {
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

    assertThat(resolveDisplayParentLabel(sentImgPath, "WhatsApp")).isEqualTo("WhatsApp")
    assertThat(resolveDisplayParentLabel(privateDocPath, "WhatsApp")).isEqualTo("WhatsApp")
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
    assertThat(dossier.files.map { it.parentLabel }).containsExactly("WhatsApp", "WhatsApp")
    assertThat(dossier.sourceLabels).containsExactly("WhatsApp")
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
    private val trashed = LinkedHashMap<DocumentId, Pair<TrashedDocument, File>>()
    private var cachedSnapshot: List<DocumentMetadata>? = null
    var useSnapshotCaching: Boolean = false
    var scanCount: Int = 0
      private set
    var snapshotVersion: Long = 0L
    var onBeforeScan: (suspend () -> Unit)? = null
    var onBeforeListTrash: (suspend () -> Unit)? = null
    var onBeforeMove: ((File) -> Unit)? = null
    var onResolveFile: ((DocumentId) -> Unit)? = null
    var onBeforeTrash: ((DocumentId) -> Unit)? = null
    var onAfterTrash: ((DocumentId) -> Unit)? = null
    var onBeforeRestore: ((DocumentId) -> Unit)? = null
    var onAfterRestore: ((DocumentId) -> Unit)? = null
    var onBeforePurge: (() -> Unit)? = null
    var onAfterPurge: (() -> Unit)? = null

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
    override suspend fun listDirectory(directory: File): List<File> =
      directory.listFiles()?.toList().orEmpty()
        .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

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
      val payload = File(trashDir, source.name)
      val isDirectory = source.isDirectory
      val size = if (isDirectory) {
        source.walkTopDown().filter { it.isFile }.sumOf { it.length().coerceAtLeast(0L) }
      } else {
        source.length()
      }
      source.renameTo(payload)
      val doc = TrashedDocument(id, source.name, id.relativePath, nowEpochMillis, size, isDirectory = isDirectory)
      trashed[id] = doc to payload
      onAfterTrash?.invoke(id)
      return doc
    }

    override suspend fun restoreDocument(id: DocumentId): Boolean {
      onBeforeRestore?.invoke(id)
      val entry = trashed.remove(id) ?: return false
      val target = resolveFile(id)
      target.parentFile?.mkdirs()
      val restored = entry.second.renameTo(target)
      onAfterRestore?.invoke(id)
      return restored
    }

    override suspend fun listTrashedDocuments(): List<TrashedDocument> {
      onBeforeListTrash?.invoke()
      return trashed.values.map { it.first }
    }

    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int {
      onBeforePurge?.invoke()
      val count = trashed.size
      trashed.values.forEach { it.second.deleteRecursively() }
      trashed.clear()
      onAfterPurge?.invoke()
      return count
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
