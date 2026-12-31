package dev.bongballe.features.cleanup

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.CleanupRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CleanupViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var appScope: CoroutineScope

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    appScope = CoroutineScope(SupervisorJob() + testDispatcher)
  }

  @After
  fun tearDown() {
    appScope.cancel()
    Dispatchers.resetMain()
  }

  @Test
  fun defaults_preselectNonKeepDuplicatesAndLeaveLargeFilesUnchecked() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo)

    advanceUntilIdle()
    val state = vm.uiState.value
    assertThat(state.loaded).isTrue()
    assertThat(state.showFilterChips).isTrue()
    assertThat(state.selectedCount).isEqualTo(2)
    assertThat(state.selectedBytes).isEqualTo(4_800_000L)
    assertThat(state.largeFiles.single().isSelectedForTrash).isFalse()

    // Option A allows selecting all copies in a group without blocking on the last copy.
    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docKeep.id)
    assertThat(vm.uiState.value.snackbarQueue).isEmpty()
    assertThat(vm.uiState.value.duplicateGroups.single().allSelectedForTrash).isTrue()
    assertThat(vm.uiState.value.selectedCount).isEqualTo(3)
    assertThat(vm.uiState.value.selectedBytes).isEqualTo(docKeep.sizeBytes + docCopyA.sizeBytes + docCopyB.sizeBytes)

    // Unchecking docCopyA keeps that copy and clears the all-selected state.
    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docCopyA.id)
    val members = vm.uiState.value.duplicateGroups.single().members
    assertThat(vm.uiState.value.duplicateGroups.single().allSelectedForTrash).isFalse()
    assertThat(members.first { it.documentId == docKeep.id }.isSelectedForTrash).isTrue()
    assertThat(members.first { it.documentId == docCopyA.id }.isSelectedForTrash).isFalse()

    vm.toggleLargeFileForTrash(sampleLargeFile.id)
    assertThat(vm.uiState.value.largeFiles.single().isSelectedForTrash).isTrue()
  }

  @Test
  fun moveSelectedToTrash_survivesViewModelStoreClearInvokesOnResolvedAndUndoRestoresInsights() {
    runBlocking {
      val trashStarted = CompletableDeferred<Unit>()
      val trashGate = CompletableDeferred<Unit>()
      val fileStorage = FakeFileStorageRepository(
        onTrashStarted = { trashStarted.complete(Unit) },
        trashGate = trashGate,
      )
      val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
      val syncTrigger = RecordingIndexSyncTrigger()
      val resolved = mutableListOf<InsightId>()
      val store = ViewModelStore()
      val factory = viewModelFactory {
        initializer {
          createViewModel(
            insightRepo = insightRepo,
            fileStorage = fileStorage,
            syncTrigger = syncTrigger,
          )
        }
      }
      val vm = ViewModelProvider(store, factory)[CleanupViewModel::class.java]
      testDispatcher.scheduler.advanceUntilIdle()

      vm.moveSelectedToTrash(onResolved = { resolved.addAll(it) })
      testDispatcher.scheduler.runCurrent()
      assertThat(trashStarted.isCompleted).isTrue()

      store.clear()
      trashGate.complete(Unit)
      testDispatcher.scheduler.advanceUntilIdle()

      assertThat(fileStorage.trashedIds).containsExactly(docCopyA.id, docCopyB.id)
      assertThat(insightRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.DONE)
      assertThat(resolved).containsExactly(sampleDuplicateInsight.id)
      assertThat(syncTrigger.immediateSyncCount).isEqualTo(1)

      val vm2 = createViewModel(
        insightRepo = insightRepo,
        fileStorage = fileStorage,
        syncTrigger = syncTrigger,
      )
      testDispatcher.scheduler.advanceUntilIdle()
      vm2.undoTrash(
        trashedItems = listOf(docCopyA.id to docCopyA.displayName, docCopyB.id to docCopyB.displayName),
        resolvedInsightIds = listOf(sampleDuplicateInsight.id),
      )
      testDispatcher.scheduler.advanceUntilIdle()

      assertThat(fileStorage.restoredIds).containsExactly(docCopyA.id, docCopyB.id)
      assertThat(insightRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.SEEN)
      assertThat(syncTrigger.immediateSyncCount).isEqualTo(2)
    }
  }

  @Test
  fun ignoreDuplicateGroup_marksDismissedAndNotifiesCallback() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val vm = createViewModel(insightRepo = insightRepo)
    advanceUntilIdle()

    val resolved = mutableListOf<InsightId>()
    vm.ignoreDuplicateGroup(sampleDuplicateInsight.id) { resolved.addAll(it) }
    advanceUntilIdle()

    assertThat(insightRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.DISMISSED)
    assertThat(resolved).containsExactly(sampleDuplicateInsight.id)
    assertThat(vm.uiState.value.duplicateGroups).isEmpty()
  }

  @Test
  fun activeFilter_scopesSelectedCountsAndTrashActionToVisibleItemsOnly() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val fileStorage = FakeFileStorageRepository()
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo, fileStorage = fileStorage)
    advanceUntilIdle()

    vm.selectFilter(CleanupFilter.LargeAndOld)
    assertThat(vm.uiState.value.selectedCount).isEqualTo(0)
    assertThat(vm.uiState.value.selectedBytes).isEqualTo(0L)

    vm.moveSelectedToTrash()
    advanceUntilIdle()
    assertThat(fileStorage.trashedIds).isEmpty()

    vm.toggleLargeFileForTrash(sampleLargeFile.id)
    assertThat(vm.uiState.value.selectedCount).isEqualTo(1)
    assertThat(vm.uiState.value.selectedBytes).isEqualTo(sampleLargeFile.sizeBytes)

    vm.moveSelectedToTrash()
    advanceUntilIdle()
    assertThat(fileStorage.trashedIds).containsExactly(sampleLargeFile.id)
  }

  @Test
  fun optimisticTrash_hidesPartialDuplicateAndLargeFilePreservesUndoAndRefreshesOnCompletion() =
    runTest(testDispatcher) {
      val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
      val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
      val indexer = FakeDocumentIndexer()
      val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo, indexer = indexer)
      advanceUntilIdle()

      // Deselect docCopyB so only 1 copy of the 3-copy group is trashed alongside the large file.
      vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docCopyB.id)
      vm.toggleLargeFileForTrash(sampleLargeFile.id)
      vm.moveSelectedToTrash()
      advanceUntilIdle()

      val afterTrash = vm.uiState.value
      assertThat(afterTrash.largeFiles).isEmpty()
      assertThat(afterTrash.duplicateGroups.single().members.map { it.documentId })
        .containsExactly(docKeep.id, docCopyB.id)
      assertThat(afterTrash.snackbarQueue.firstOrNull()).isInstanceOf(CleanupSnackbarEvent.UndoTrash::class.java)

      // A follow-up message must queue behind UndoTrash instead of replacing it.
      vm.showMessage("Queued info")
      assertThat(vm.uiState.value.snackbarQueue).hasSize(2)
      assertThat(vm.uiState.value.snackbarQueue.first()).isInstanceOf(CleanupSnackbarEvent.UndoTrash::class.java)
      assertThat(vm.uiState.value.snackbarQueue.last()).isInstanceOf(CleanupSnackbarEvent.Message::class.java)

      // Completing indexing re-queries large files.
      cleanupRepo.largeFiles = emptyList()
      indexer.emitProgress(IndexProgress.Completed(indexedCount = 0, skippedCount = 0, removedCount = 1))
      advanceUntilIdle()
      assertThat(cleanupRepo.findLargeCalls).isEqualTo(2)
    }

  @Test
  fun formatGroupRationale_comparesParentDirectoriesNotSourceLabels() = runTest(testDispatcher) {
    val subA = DocumentMetadata(
      id = DocumentId("Documents/2025/policy.pdf"),
      displayName = "policy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 1_000L,
      lastModifiedEpochMillis = 1_767_000_000_000L,
    )
    val subB = DocumentMetadata(
      id = DocumentId("Documents/2026/policy.pdf"),
      displayName = "policy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 1_000L,
      lastModifiedEpochMillis = 1_766_900_000_000L,
    )
    val exactInsight = Insight.Duplicate(
      id = InsightId("dup:EXACT:policy"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_767_000_000_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = subA.id,
        members = listOf(subA, subB),
      ),
    )
    val vm = createViewModel(insightRepo = FakeInsightRepository(listOf(exactInsight)))
    advanceUntilIdle()

    assertThat(vm.uiState.value.duplicateGroups.single().rationale).isEqualTo("Identical file in 2 folders")
    assertThat(vm.uiState.value.duplicateGroups.single().members.map { it.sourceLabel })
      .containsExactly("Documents/2025", "Documents/2026")
  }

  @Test
  fun trashAllCopiesInDuplicateGroup_movesAllMarksDoneAndUndoRestoresAllAndReopensInsight() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val fileStorage = FakeFileStorageRepository()
    val resolved = mutableListOf<InsightId>()
    val vm = createViewModel(insightRepo = insightRepo, fileStorage = fileStorage)
    advanceUntilIdle()

    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docKeep.id)
    assertThat(vm.uiState.value.duplicateGroups.single().allSelectedForTrash).isTrue()

    vm.moveSelectedToTrash(onResolved = { resolved.addAll(it) })
    advanceUntilIdle()

    assertThat(fileStorage.trashedIds).containsExactly(docKeep.id, docCopyA.id, docCopyB.id)
    assertThat(insightRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.DONE)
    assertThat(resolved).containsExactly(sampleDuplicateInsight.id)

    val undoEvent = vm.uiState.value.snackbarQueue.first() as CleanupSnackbarEvent.UndoTrash
    vm.undoTrash(undoEvent.trashedItems, undoEvent.resolvedInsightIds)
    advanceUntilIdle()

    assertThat(fileStorage.restoredIds).containsExactly(docKeep.id, docCopyA.id, docCopyB.id)
    assertThat(insightRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.SEEN)
  }

  private fun createViewModel(
    insightRepo: FakeInsightRepository = FakeInsightRepository(),
    cleanupRepo: FakeCleanupRepository = FakeCleanupRepository(),
    fileStorage: FakeFileStorageRepository = FakeFileStorageRepository(),
    syncTrigger: RecordingIndexSyncTrigger = RecordingIndexSyncTrigger(),
    indexer: FakeDocumentIndexer = FakeDocumentIndexer(),
  ): CleanupViewModel = CleanupViewModel(
    insightRepository = insightRepo,
    cleanupRepository = cleanupRepo,
    fileStorage = fileStorage,
    indexSyncTrigger = syncTrigger,
    documentIndexer = indexer,
    appScope = appScope,
    clockMillis = { 1_767_139_200_000L },
    autoLoad = true,
  )

  private class FakeInsightRepository(initial: List<Insight> = emptyList()) : InsightRepository {
    private val state = MutableStateFlow(initial)
    val statusById = mutableMapOf<InsightId, InsightStatus>()

    init {
      initial.forEach { statusById[it.id] = it.status }
    }

    override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> =
      state.map { list ->
        if (includeDismissed) {
          list
        } else {
          list.filter { it.status != InsightStatus.DISMISSED && it.status != InsightStatus.DONE }
        }
      }

    override suspend fun updateStatus(id: InsightId, status: InsightStatus) {
      statusById[id] = status
      state.update { list ->
        list.map { insight ->
          if (insight.id == id && insight is Insight.Duplicate) {
            insight.copy(status = status)
          } else {
            insight
          }
        }
      }
    }

    override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) = Unit
  }

  private class FakeCleanupRepository(var largeFiles: List<DocumentMetadata> = emptyList()) : CleanupRepository {
    var findLargeCalls = 0
    override suspend fun findDuplicates(): List<DuplicateGroup> = emptyList()

    override suspend fun findLargeAndStaleFiles(
      nowEpochMillis: Long,
      minSizeBytes: Long,
      staleDurationMillis: Long,
    ): List<DocumentMetadata> {
      findLargeCalls++
      return largeFiles
    }

    override suspend fun totalReclaimableBytes(): Long = 0L
  }

  private class FakeFileStorageRepository(
    private val onTrashStarted: (() -> Unit)? = null,
    private val trashGate: CompletableDeferred<Unit>? = null,
  ) : FileStorageRepository {
    val trashedIds = mutableListOf<DocumentId>()
    val restoredIds = mutableListOf<DocumentId>()

    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = File("/tmp/${id.relativePath}")
    override suspend fun computeSha256(id: DocumentId): String = ""
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun listDirectory(directory: File): List<File> = emptyList()
    override suspend fun renameFile(file: File, newName: String): File? = null
    override suspend fun moveFile(file: File, targetDirectory: File): File? = null
    override suspend fun copyFile(file: File, targetDirectory: File): File? = null

    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument {
      onTrashStarted?.invoke()
      trashGate?.await()
      trashedIds.add(id)
      return TrashedDocument(
        id = id,
        originalPath = id.relativePath,
        displayName = id.relativePath.substringAfterLast('/'),
        sizeBytes = 2_400_000L,
        trashedAtEpochMillis = nowEpochMillis,
      )
    }

    override suspend fun restoreDocument(id: DocumentId): Boolean {
      restoredIds.add(id)
      return true
    }

    override suspend fun listTrashedDocuments(): List<TrashedDocument> = emptyList()
    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int = 0
  }

  private class RecordingIndexSyncTrigger : IndexSyncTrigger {
    var immediateSyncCount = 0
    override fun requestImmediateSync() {
      immediateSyncCount++
    }
    override fun requestFullSync() = Unit
  }

  private class FakeDocumentIndexer : DocumentIndexer {
    private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
    override val progress: StateFlow<IndexProgress> = _progress

    fun emitProgress(next: IndexProgress) {
      _progress.value = next
    }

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

  private companion object {
    val docKeep = DocumentMetadata(
      id = DocumentId("Documents/Lease_2027_Signed.pdf"),
      displayName = "Lease_2027_Signed.pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_400_000L,
      lastModifiedEpochMillis = 1_767_000_000_000L,
    )
    val docCopyA = DocumentMetadata(
      id = DocumentId("Download/Lease_2027_final.pdf"),
      displayName = "Lease_2027_final.pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_400_000L,
      lastModifiedEpochMillis = 1_766_900_000_000L,
    )
    val docCopyB = DocumentMetadata(
      id = DocumentId("Android/media/com.whatsapp/WhatsApp/Lease_2027 (1).pdf"),
      displayName = "Lease_2027 (1).pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_400_000L,
      lastModifiedEpochMillis = 1_766_800_000_000L,
    )
    val sampleDuplicateInsight = Insight.Duplicate(
      id = InsightId("dup:VERSION_CHAIN:lease"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_767_000_000_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.VERSION_CHAIN,
        suggestedKeepId = docKeep.id,
        members = listOf(docKeep, docCopyA, docCopyB),
      ),
    )
    val sampleLargeFile = DocumentMetadata(
      id = DocumentId("Download/Conference_Recording_2025.mp4"),
      displayName = "Conference_Recording_2025.mp4",
      type = DocumentType.OTHER,
      sizeBytes = 42_000_000L,
      lastModifiedEpochMillis = 1_750_000_000_000L,
    )
  }
}
