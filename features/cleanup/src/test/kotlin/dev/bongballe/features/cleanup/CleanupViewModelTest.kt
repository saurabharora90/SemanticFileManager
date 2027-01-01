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
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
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
  fun defaults_preselectNonKeepPerCardPopulateFilesAndLeaveLargeFilesUnchecked() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo)

    advanceUntilIdle()
    val state = vm.uiState.value
    assertThat(state.loaded).isTrue()
    assertThat(state.showFilterChips).isTrue()
    assertThat(state.availableFilters).containsExactly(
      CleanupFilter.Versions,
      CleanupFilter.LargeAndOld,
    ).inOrder()
    assertThat(state.activeFilter).isEqualTo(CleanupFilter.Versions)
    assertThat(state.duplicateGroups.single().selectedCount).isEqualTo(2)
    assertThat(state.duplicateGroups.single().selectedBytes).isEqualTo(4_800_000L)
    assertThat(state.duplicateGroups.single().members.all { it.file != null }).isTrue()
    assertThat(state.duplicateGroups.single().members.first { it.documentId == docKeep.id }.lastModifiedEpochMillis)
      .isEqualTo(docKeep.lastModifiedEpochMillis)
    assertThat(state.largeFiles.single().isSelectedForTrash).isFalse()
    assertThat(state.largeFiles.single().file).isNotNull()
    assertThat(state.selectedLargeCount).isEqualTo(0)

    // Selecting all copies on a card toggles allSelectedForTrash without blocking.
    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docKeep.id)
    assertThat(vm.uiState.value.snackbarQueue).isEmpty()
    assertThat(vm.uiState.value.duplicateGroups.single().allSelectedForTrash).isTrue()
    assertThat(vm.uiState.value.duplicateGroups.single().selectedCount).isEqualTo(3)
    assertThat(vm.uiState.value.duplicateGroups.single().selectedBytes)
      .isEqualTo(docKeep.sizeBytes + docCopyA.sizeBytes + docCopyB.sizeBytes)

    // Unchecking docCopyA keeps that copy and clears allSelectedForTrash.
    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docCopyA.id)
    val members = vm.uiState.value.duplicateGroups.single().members
    assertThat(vm.uiState.value.duplicateGroups.single().allSelectedForTrash).isFalse()
    assertThat(members.first { it.documentId == docKeep.id }.isSelectedForTrash).isTrue()
    assertThat(members.first { it.documentId == docCopyA.id }.isSelectedForTrash).isFalse()

    vm.selectFilter(CleanupFilter.LargeAndOld)
    vm.toggleLargeFileForTrash(sampleLargeFile.id)
    assertThat(vm.uiState.value.largeFiles.single().isSelectedForTrash).isTrue()
    assertThat(vm.uiState.value.selectedLargeCount).isEqualTo(1)
  }

  @Test
  fun trashDuplicateGroup_trashesOnlyTargetGroupSurvivesStoreClearAndUndoRestores() {
    runBlocking {
      val trashStarted = CompletableDeferred<Unit>()
      val trashGate = CompletableDeferred<Unit>()
      val fileStorage = FakeFileStorageRepository(
        onTrashStarted = { trashStarted.complete(Unit) },
        trashGate = trashGate,
      )
      val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight, sampleExactInsight))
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

      vm.trashDuplicateGroup(sampleDuplicateInsight.id, onResolved = { resolved.addAll(it) })
      testDispatcher.scheduler.runCurrent()
      assertThat(trashStarted.isCompleted).isTrue()

      store.clear()
      trashGate.complete(Unit)
      testDispatcher.scheduler.advanceUntilIdle()

      // Only sampleDuplicateInsight's selected copies were trashed; sampleExactInsight is untouched.
      assertThat(fileStorage.trashedIds).containsExactly(docCopyA.id, docCopyB.id)
      assertThat(insightRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.DONE)
      assertThat(insightRepo.statusById[sampleExactInsight.id]).isEqualTo(InsightStatus.NEW)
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
  fun splitFilters_filterByKindAutoAdvanceOnEmptyBucketAndFocusOverride() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight, sampleExactInsight, sampleSimilarInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val fileStorage = FakeFileStorageRepository()
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo, fileStorage = fileStorage)
    advanceUntilIdle()

    assertThat(vm.uiState.value.availableFilters).containsExactly(
      CleanupFilter.Duplicates,
      CleanupFilter.Similar,
      CleanupFilter.Versions,
      CleanupFilter.LargeAndOld,
    ).inOrder()
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Duplicates)
    assertThat(vm.uiState.value.filterCount(CleanupFilter.Duplicates)).isEqualTo(1)
    assertThat(vm.uiState.value.filterCount(CleanupFilter.Similar)).isEqualTo(1)
    assertThat(vm.uiState.value.filterCount(CleanupFilter.Versions)).isEqualTo(1)
    assertThat(vm.uiState.value.filterCount(CleanupFilter.LargeAndOld)).isEqualTo(1)

    assertThat(vm.uiState.value.visibleDuplicateGroups.map { it.insightId }).containsExactly(sampleExactInsight.id)
    assertThat(vm.uiState.value.visibleLargeFiles).isEmpty()

    // Focusing an insight switches directly to its bucket.
    vm.setFocusInsightId(sampleSimilarInsight.id.value)
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Similar)

    // Dismissing the sole Duplicates group while Duplicates is selected auto-advances to Similar.
    vm.selectFilter(CleanupFilter.Duplicates)
    vm.ignoreDuplicateGroup(sampleExactInsight.id)
    advanceUntilIdle()
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Similar)

    // Large-file bottom bar trash action only trashes checked visible large files.
    vm.selectFilter(CleanupFilter.LargeAndOld)
    vm.moveSelectedLargeFilesToTrash()
    advanceUntilIdle()
    assertThat(fileStorage.trashedIds).isEmpty()

    vm.toggleLargeFileForTrash(sampleLargeFile.id)
    assertThat(vm.uiState.value.selectedLargeCount).isEqualTo(1)
    assertThat(vm.uiState.value.selectedLargeBytes).isEqualTo(sampleLargeFile.sizeBytes)

    vm.moveSelectedLargeFilesToTrash()
    advanceUntilIdle()
    assertThat(fileStorage.trashedIds).containsExactly(sampleLargeFile.id)
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Similar)
  }

  @Test
  fun optimisticTrash_hidesPartialDuplicateAndLargeFilePreservesUndoAndRefreshesOnCompletion() =
    runTest(testDispatcher) {
      val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
      val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
      val indexer = FakeDocumentIndexer()
      val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo, indexer = indexer)
      advanceUntilIdle()

      // Deselect docCopyB so only 1 copy of the 3-copy group is trashed.
      vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docCopyB.id)
      vm.trashDuplicateGroup(sampleDuplicateInsight.id)
      advanceUntilIdle()

      val afterDupTrash = vm.uiState.value
      assertThat(afterDupTrash.duplicateGroups.single().members.map { it.documentId })
        .containsExactly(docKeep.id, docCopyB.id)
      assertThat(afterDupTrash.snackbarQueue.firstOrNull()).isInstanceOf(CleanupSnackbarEvent.UndoTrash::class.java)

      // Trash the large file separately.
      vm.selectFilter(CleanupFilter.LargeAndOld)
      vm.toggleLargeFileForTrash(sampleLargeFile.id)
      vm.moveSelectedLargeFilesToTrash()
      advanceUntilIdle()
      assertThat(vm.uiState.value.largeFiles).isEmpty()

      // A follow-up message must queue behind UndoTrash instead of replacing it.
      vm.showMessage("Queued info")
      assertThat(vm.uiState.value.snackbarQueue.first()).isInstanceOf(CleanupSnackbarEvent.UndoTrash::class.java)
      assertThat(vm.uiState.value.snackbarQueue.last()).isInstanceOf(CleanupSnackbarEvent.Message::class.java)

      // Completing indexing re-queries large files.
      cleanupRepo.largeFiles = emptyList()
      indexer.emitProgress(IndexProgress.Completed(indexedCount = 0, skippedCount = 0, removedCount = 1))
      advanceUntilIdle()
      assertThat(cleanupRepo.findLargeCalls).isEqualTo(2)
    }

  @Test
  fun duplicateMembers_disambiguateSubfolderSourceLabelsAndCountDistinctFolders() = runTest(testDispatcher) {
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

    assertThat(vm.uiState.value.duplicateGroups.single().rationale).contains("2")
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

    vm.trashDuplicateGroup(sampleDuplicateInsight.id, onResolved = { resolved.addAll(it) })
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

  @Test
  fun setFocusInsightId_switchesFilterOnceAndAllowsUserFilterChangesAfterward() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight, sampleExactInsight, sampleSimilarInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo)
    advanceUntilIdle()

    vm.selectFilter(CleanupFilter.Duplicates)
    vm.setFocusInsightId(sampleSimilarInsight.id.value)
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Similar)

    // After switching away, toggling a member must not bounce back to Similar.
    vm.selectFilter(CleanupFilter.Versions)
    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docKeep.id)
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Versions)

    // Re-emitting the same focusInsightId must not force a reset either.
    vm.setFocusInsightId(sampleSimilarInsight.id.value)
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Versions)
  }

  @Test
  fun hiddenFilterChips_selectRemainingBucketWhenSingleBucketRemains() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleExactInsight, sampleSimilarInsight))
    val vm = createViewModel(insightRepo = insightRepo)
    advanceUntilIdle()

    vm.selectFilter(CleanupFilter.Similar)
    assertThat(vm.uiState.value.showFilterChips).isTrue()

    vm.ignoreDuplicateGroup(sampleSimilarInsight.id)
    advanceUntilIdle()

    assertThat(vm.uiState.value.showFilterChips).isFalse()
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Duplicates)

    val vm2 = createViewModel(insightRepo = FakeInsightRepository(listOf(sampleExactInsight, sampleSimilarInsight)))
    advanceUntilIdle()
    vm2.ignoreDuplicateGroup(sampleExactInsight.id)
    advanceUntilIdle()

    assertThat(vm2.uiState.value.showFilterChips).isFalse()
    assertThat(vm2.uiState.value.activeFilter).isEqualTo(CleanupFilter.Similar)
  }

  @Test
  fun ignoreBusyLock_blocksConcurrentActionsAndTrashRemovesOptimistically() = runTest(testDispatcher) {
    val updateGate = CompletableDeferred<Unit>()
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight), updateGate = updateGate)
    val fileStorage = FakeFileStorageRepository()
    val vm = createViewModel(insightRepo = insightRepo, fileStorage = fileStorage)
    advanceUntilIdle()

    // While ignore is in flight, isBusy is true and toggles/trash/duplicate ignores are blocked.
    vm.ignoreDuplicateGroup(sampleDuplicateInsight.id)
    assertThat(vm.uiState.value.duplicateGroups.single().isBusy).isTrue()
    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docKeep.id)
    assertThat(
      vm.uiState.value.duplicateGroups.single().members.first { it.documentId == docKeep.id }.isSelectedForTrash,
    ).isFalse()
    vm.trashDuplicateGroup(sampleDuplicateInsight.id)
    vm.ignoreDuplicateGroup(sampleDuplicateInsight.id)
    updateGate.complete(Unit)
    advanceUntilIdle()
    assertThat(insightRepo.updateCalls).isEqualTo(1)
    assertThat(fileStorage.trashedIds).isEmpty()

    // trashDuplicateGroup removes the group optimistically before disk I/O finishes.
    val trashGate = CompletableDeferred<Unit>()
    val gatedStorage = FakeFileStorageRepository(trashGate = trashGate)
    val dupRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm2 = createViewModel(insightRepo = dupRepo, cleanupRepo = cleanupRepo, fileStorage = gatedStorage)
    advanceUntilIdle()

    vm2.trashDuplicateGroup(sampleDuplicateInsight.id)
    assertThat(vm2.uiState.value.duplicateGroups).isEmpty()
    assertThat(gatedStorage.trashedIds).isEmpty()
    trashGate.complete(Unit)
    advanceUntilIdle()
    assertThat(dupRepo.statusById[sampleDuplicateInsight.id]).isEqualTo(InsightStatus.DONE)
    assertThat(gatedStorage.trashedIds).containsExactly(docCopyA.id, docCopyB.id)

    // moveSelectedLargeFilesToTrash removes the selected file optimistically before disk I/O finishes.
    val largeGate = CompletableDeferred<Unit>()
    val largeStorage = FakeFileStorageRepository(trashGate = largeGate)
    val vm3 = createViewModel(cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile)), fileStorage = largeStorage)
    advanceUntilIdle()
    vm3.selectFilter(CleanupFilter.LargeAndOld)
    vm3.toggleLargeFileForTrash(sampleLargeFile.id)
    vm3.moveSelectedLargeFilesToTrash()
    assertThat(vm3.uiState.value.largeFiles).isEmpty()
    assertThat(largeStorage.trashedIds).isEmpty()
    largeGate.complete(Unit)
    advanceUntilIdle()
    assertThat(largeStorage.trashedIds).containsExactly(sampleLargeFile.id)
  }

  @Test
  fun visibleReclaimableBytes_tracksNonKeepDuplicateBytesAndSwitchesToLargeTotal() = runTest(testDispatcher) {
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo)
    advanceUntilIdle()

    val expectedDupReclaimable = docCopyA.sizeBytes + docCopyB.sizeBytes
    assertThat(vm.uiState.value.visibleReclaimableBytes).isEqualTo(expectedDupReclaimable)

    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docCopyA.id)
    assertThat(vm.uiState.value.visibleReclaimableBytes).isEqualTo(expectedDupReclaimable)

    vm.selectFilter(CleanupFilter.LargeAndOld)
    assertThat(vm.uiState.value.visibleReclaimableBytes).isEqualTo(sampleLargeFile.sizeBytes)
  }

  @Test
  fun toggles_preserveInstanceIdentityOfUntouchedGroupsAndLargeFiles() = runTest(testDispatcher) {
    val largeB = sampleLargeFile.copy(
      id = DocumentId("Download/Archive_2024.zip"),
      displayName = "Archive_2024.zip",
    )
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight, sampleExactInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile, largeB))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo)
    advanceUntilIdle()

    val before = vm.uiState.value
    val exactBefore = before.duplicateGroups.first { it.insightId == sampleExactInsight.id }
    val versionBefore = before.duplicateGroups.first { it.insightId == sampleDuplicateInsight.id }
    val largeABefore = before.largeFiles.first { it.documentId == sampleLargeFile.id }
    val largeBBefore = before.largeFiles.first { it.documentId == largeB.id }

    vm.toggleDuplicateMemberForTrash(sampleDuplicateInsight.id, docKeep.id)
    val afterDupToggle = vm.uiState.value
    val exactAfter = afterDupToggle.duplicateGroups.first { it.insightId == sampleExactInsight.id }
    val versionAfter = afterDupToggle.duplicateGroups.first { it.insightId == sampleDuplicateInsight.id }
    assertThat(exactAfter).isSameInstanceAs(exactBefore)
    assertThat(versionAfter).isNotSameInstanceAs(versionBefore)
    assertThat(versionAfter.members.first { it.documentId == docCopyA.id })
      .isSameInstanceAs(versionBefore.members.first { it.documentId == docCopyA.id })
    assertThat(afterDupToggle.largeFiles).isSameInstanceAs(before.largeFiles)

    vm.toggleLargeFileForTrash(sampleLargeFile.id)
    val afterLargeToggle = vm.uiState.value
    assertThat(afterLargeToggle.duplicateGroups).isSameInstanceAs(afterDupToggle.duplicateGroups)
    assertThat(afterLargeToggle.largeFiles.first { it.documentId == sampleLargeFile.id })
      .isNotSameInstanceAs(largeABefore)
    assertThat(afterLargeToggle.largeFiles.first { it.documentId == largeB.id })
      .isSameInstanceAs(largeBBefore)
  }

  @Test
  fun setFocusInsightId_duringInFlightInitialRebuild_stillResetsNonMatchingFilterOnPublish() = runTest(testDispatcher) {
    val queueingDispatcher = QueueingDispatcher()
    val insightRepo = FakeInsightRepository(listOf(sampleDuplicateInsight, sampleExactInsight))
    val vm = createViewModel(
      insightRepo = insightRepo,
      defaultDispatcher = queueingDispatcher,
    )

    testDispatcher.scheduler.runCurrent()
    assertThat(queueingDispatcher.pendingCount).isGreaterThan(0)
    assertThat(vm.uiState.value.loaded).isFalse()

    vm.selectFilter(CleanupFilter.Duplicates)
    vm.setFocusInsightId(sampleDuplicateInsight.id.value)

    queueingDispatcher.drainAll()
    advanceUntilIdle()

    val state = vm.uiState.value
    assertThat(state.loaded).isTrue()
    assertThat(state.activeFilter).isEqualTo(CleanupFilter.Versions)
    assertThat(state.duplicateGroups.first { it.insightId == sampleDuplicateInsight.id }.isHighlighted).isTrue()
  }

  @Test
  fun inFlightRebuild_dropsStaleGenerationAndPreservesInterleavedTogglesAndFocus() = runTest(testDispatcher) {
    val largeB = sampleLargeFile.copy(
      id = DocumentId("Download/Archive_2024.zip"),
      displayName = "Archive_2024.zip",
    )
    val queueingDispatcher = QueueingDispatcher()
    val insightRepo = FakeInsightRepository(listOf(sampleExactInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val indexer = FakeDocumentIndexer()
    val vm = createViewModel(
      insightRepo = insightRepo,
      cleanupRepo = cleanupRepo,
      indexer = indexer,
      defaultDispatcher = queueingDispatcher,
    )

    testDispatcher.scheduler.runCurrent()
    queueingDispatcher.drainAll()
    advanceUntilIdle()
    assertThat(vm.uiState.value.loaded).isTrue()

    // Queue rebuild generation A (adds largeB).
    cleanupRepo.largeFiles = listOf(sampleLargeFile, largeB)
    indexer.emitProgress(IndexProgress.Completed(indexedCount = 0, skippedCount = 0, removedCount = 0))
    testDispatcher.scheduler.runCurrent()

    // Queue rebuild generation B (adds sampleSimilarInsight).
    insightRepo.setInsights(listOf(sampleExactInsight, sampleSimilarInsight))
    testDispatcher.scheduler.runCurrent()
    assertThat(queueingDispatcher.pendingCount).isEqualTo(2)

    // Interleave toggles, filter selection, and focus while both rebuilds are in flight.
    vm.toggleDuplicateMemberForTrash(sampleExactInsight.id, exactA.id)
    vm.toggleLargeFileForTrash(sampleLargeFile.id)
    vm.selectFilter(CleanupFilter.Duplicates)
    vm.setFocusInsightId(sampleSimilarInsight.id.value)

    // Complete generation B first.
    queueingDispatcher.runLast()
    testDispatcher.scheduler.runCurrent()

    val afterGenB = vm.uiState.value
    assertThat(afterGenB.duplicateGroups.map { it.insightId })
      .containsExactly(sampleExactInsight.id, sampleSimilarInsight.id)
    assertThat(afterGenB.largeFiles.map { it.documentId })
      .containsExactly(sampleLargeFile.id, largeB.id)
    assertThat(
      afterGenB.duplicateGroups
        .first { it.insightId == sampleExactInsight.id }
        .members
        .first { it.documentId == exactA.id }
        .isSelectedForTrash,
    ).isTrue()
    assertThat(afterGenB.largeFiles.first { it.documentId == sampleLargeFile.id }.isSelectedForTrash).isTrue()
    assertThat(afterGenB.activeFilter).isEqualTo(CleanupFilter.Similar)
    assertThat(afterGenB.duplicateGroups.first { it.insightId == sampleSimilarInsight.id }.isHighlighted).isTrue()

    // Complete stale generation A second; it must be dropped without overwriting state.
    queueingDispatcher.runNext()
    testDispatcher.scheduler.runCurrent()

    val afterStaleGenA = vm.uiState.value
    assertThat(afterStaleGenA.duplicateGroups.map { it.insightId })
      .containsExactly(sampleExactInsight.id, sampleSimilarInsight.id)
    assertThat(
      afterStaleGenA.duplicateGroups
        .first { it.insightId == sampleExactInsight.id }
        .members
        .first { it.documentId == exactA.id }
        .isSelectedForTrash,
    ).isTrue()
    assertThat(afterStaleGenA.largeFiles.first { it.documentId == sampleLargeFile.id }.isSelectedForTrash).isTrue()
    assertThat(afterStaleGenA.activeFilter).isEqualTo(CleanupFilter.Similar)
  }

  @Test
  fun defaultFilter_prefersDuplicatesOverLargeFilesWhenLargeFilesLoadFirst() = runTest(testDispatcher) {
    val queueingDispatcher = QueueingDispatcher()
    val insightRepo = FakeInsightRepository()
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm = createViewModel(
      insightRepo = insightRepo,
      cleanupRepo = cleanupRepo,
      defaultDispatcher = queueingDispatcher,
    )

    testDispatcher.scheduler.runCurrent()
    queueingDispatcher.drainAll()
    testDispatcher.scheduler.runCurrent()
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.LargeAndOld)

    insightRepo.setInsights(listOf(sampleExactInsight, sampleSimilarInsight))
    testDispatcher.scheduler.runCurrent()
    queueingDispatcher.drainAll()
    advanceUntilIdle()
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Duplicates)
  }

  @Test
  fun bulkDuplicateSelectAllAndTrashSelectedDuplicates_keepsSuggestedCopyAndUndoRestores() = runTest(testDispatcher) {
    val exact2A = DocumentMetadata(
      id = DocumentId("Documents/Tax_2026.pdf"),
      displayName = "Tax_2026.pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_000_000L,
      lastModifiedEpochMillis = 1_767_000_000_000L,
    )
    val exact2B = DocumentMetadata(
      id = DocumentId("Download/Tax_2026.pdf"),
      displayName = "Tax_2026.pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_000_000L,
      lastModifiedEpochMillis = 1_766_900_000_000L,
    )
    val sampleExactInsight2 = Insight.Duplicate(
      id = InsightId("dup:EXACT:tax"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_767_000_000_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = exact2A.id,
        members = listOf(exact2A, exact2B),
      ),
    )
    val insightRepo = FakeInsightRepository(listOf(sampleExactInsight, sampleExactInsight2, sampleSimilarInsight))
    val fileStorage = FakeFileStorageRepository()
    val resolved = mutableListOf<InsightId>()
    val vm = createViewModel(insightRepo = insightRepo, fileStorage = fileStorage)
    advanceUntilIdle()

    val initial = vm.uiState.value
    assertThat(initial.activeFilter).isEqualTo(CleanupFilter.Duplicates)
    assertThat(initial.showBulkDuplicateControls).isTrue()
    assertThat(initial.allDefaultDuplicateCopiesSelected).isTrue()
    assertThat(initial.selectedDuplicateCopyCount).isEqualTo(2)

    // First toggle clears all EXACT selections while leaving Similar untouched.
    vm.toggleSelectAllVisibleDuplicates()
    val cleared = vm.uiState.value
    assertThat(cleared.selectedDuplicateCopyCount).isEqualTo(0)
    assertThat(cleared.allDefaultDuplicateCopiesSelected).isFalse()
    assertThat(
      cleared.duplicateGroups
        .first { it.insightId == sampleSimilarInsight.id }
        .members
        .first { it.documentId == simB.id }
        .isSelectedForTrash,
    ).isTrue()

    // Second toggle selects all non-keep copies in EXACT without ever selecting suggestedKeep.
    vm.toggleSelectAllVisibleDuplicates()
    val reselected = vm.uiState.value
    assertThat(reselected.selectedDuplicateCopyCount).isEqualTo(2)
    assertThat(reselected.allDefaultDuplicateCopiesSelected).isTrue()
    assertThat(reselected.bulkHasAllCopiesSelectedGroup).isFalse()
    reselected.visibleDuplicateGroups.forEach { group ->
      assertThat(group.members.first { it.isSuggestedKeep }.isSelectedForTrash).isFalse()
    }

    vm.trashSelectedDuplicates(onResolved = { resolved.addAll(it) })
    // Removed immediately and auto-advanced to Similar before advanceUntilIdle completes async I/O.
    assertThat(vm.uiState.value.duplicateGroups.map { it.insightId }).containsExactly(sampleSimilarInsight.id)
    assertThat(vm.uiState.value.activeFilter).isEqualTo(CleanupFilter.Similar)

    advanceUntilIdle()
    assertThat(fileStorage.trashedIds).containsExactly(exactB.id, exact2B.id)
    assertThat(insightRepo.statusById[sampleExactInsight.id]).isEqualTo(InsightStatus.DONE)
    assertThat(insightRepo.statusById[sampleExactInsight2.id]).isEqualTo(InsightStatus.DONE)
    assertThat(insightRepo.statusById[sampleSimilarInsight.id]).isEqualTo(InsightStatus.NEW)
    assertThat(resolved).containsExactly(sampleExactInsight.id, sampleExactInsight2.id)

    val undoEvent = vm.uiState.value.snackbarQueue.first() as CleanupSnackbarEvent.UndoTrash
    assertThat(undoEvent.trashedItems).hasSize(2)
    vm.undoTrash(undoEvent.trashedItems, undoEvent.resolvedInsightIds)
    advanceUntilIdle()

    assertThat(fileStorage.restoredIds).containsExactly(exactB.id, exact2B.id)
    assertThat(insightRepo.statusById[sampleExactInsight.id]).isEqualTo(InsightStatus.SEEN)
    assertThat(insightRepo.statusById[sampleExactInsight2.id]).isEqualTo(InsightStatus.SEEN)
  }

  @Test
  fun optimisticTrash_rollsBackGroupAndLargeFileOnIoFailurePreservingSelection() = runTest(testDispatcher) {
    val trashGate = CompletableDeferred<Unit>()
    val failStorage = FakeFileStorageRepository(
      trashGate = trashGate,
      failIds = setOf(exactB.id, sampleLargeFile.id),
    )
    val insightRepo = FakeInsightRepository(listOf(sampleExactInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo, fileStorage = failStorage)
    advanceUntilIdle()

    vm.trashDuplicateGroup(sampleExactInsight.id)
    assertThat(vm.uiState.value.duplicateGroups).isEmpty()

    trashGate.complete(Unit)
    advanceUntilIdle()

    val afterDupRollback = vm.uiState.value
    assertThat(afterDupRollback.duplicateGroups.map { it.insightId }).containsExactly(sampleExactInsight.id)
    assertThat(
      afterDupRollback.duplicateGroups.single().members.first { it.documentId == exactB.id }.isSelectedForTrash,
    ).isTrue()
    assertThat(insightRepo.statusById[sampleExactInsight.id]).isEqualTo(InsightStatus.NEW)
    assertThat((afterDupRollback.snackbarQueue.last() as CleanupSnackbarEvent.Message).text)
      .isEqualTo("Could not move selected files to Trash.")

    val largeGate = CompletableDeferred<Unit>()
    val failLargeStorage = FakeFileStorageRepository(
      trashGate = largeGate,
      failIds = setOf(sampleLargeFile.id),
    )
    val vm2 = createViewModel(
      cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile)),
      fileStorage = failLargeStorage,
    )
    advanceUntilIdle()

    vm2.selectFilter(CleanupFilter.LargeAndOld)
    vm2.toggleLargeFileForTrash(sampleLargeFile.id)
    vm2.moveSelectedLargeFilesToTrash()
    assertThat(vm2.uiState.value.largeFiles).isEmpty()

    largeGate.complete(Unit)
    advanceUntilIdle()

    val afterLargeRollback = vm2.uiState.value
    assertThat(afterLargeRollback.largeFiles.map { it.documentId }).containsExactly(sampleLargeFile.id)
    assertThat(afterLargeRollback.largeFiles.single().isSelectedForTrash).isTrue()
    assertThat((afterLargeRollback.snackbarQueue.last() as CleanupSnackbarEvent.Message).text)
      .isEqualTo("Could not move selected files to Trash.")
  }

  @Test
  fun duplicateImageViewer_scopesToGroupImagesSyncsSelectionAndAutoDismissesOnIgnore() = runTest(testDispatcher) {
    val pdfMember = DocumentMetadata(
      id = DocumentId("Documents/receipt_notes.pdf"),
      displayName = "receipt_notes.pdf",
      type = DocumentType.PDF,
      sizeBytes = 500_000L,
      lastModifiedEpochMillis = 1_767_000_000_000L,
    )
    val mixedImageGroup = sampleSimilarInsight.copy(
      group = sampleSimilarInsight.group.copy(members = listOf(simA, simB, pdfMember)),
    )
    val otherImageGroup = Insight.Duplicate(
      id = InsightId("dup:EXACT:other_photo"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_767_000_000_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = DocumentId("DCIM/unrelated.jpg"),
        members = listOf(
          DocumentMetadata(
            id = DocumentId("DCIM/unrelated.jpg"),
            displayName = "unrelated.jpg",
            type = DocumentType.IMAGE,
            sizeBytes = 800_000L,
            lastModifiedEpochMillis = 1_767_000_000_000L,
          ),
          DocumentMetadata(
            id = DocumentId("Download/unrelated_copy.jpg"),
            displayName = "unrelated_copy.jpg",
            type = DocumentType.IMAGE,
            sizeBytes = 800_000L,
            lastModifiedEpochMillis = 1_766_900_000_000L,
          ),
        ),
      ),
    )
    val largeImage = DocumentMetadata(
      id = DocumentId("Pictures/huge_raw_export.png"),
      displayName = "huge_raw_export.png",
      type = DocumentType.IMAGE,
      sizeBytes = 25_000_000L,
      lastModifiedEpochMillis = 1_750_000_000_000L,
    )
    val insightRepo = FakeInsightRepository(listOf(mixedImageGroup, otherImageGroup, sampleExactInsight))
    val cleanupRepo = FakeCleanupRepository(listOf(sampleLargeFile, largeImage))
    val vm = createViewModel(insightRepo = insightRepo, cleanupRepo = cleanupRepo)
    advanceUntilIdle()

    // Non-image PDFs return false and keep viewer closed.
    assertThat(vm.tryOpenDuplicateImageViewer(mixedImageGroup.id, pdfMember.id)).isFalse()
    assertThat(vm.uiState.value.resolvedImageViewer).isNull()

    // Opening an image from a duplicate card scopes pager strictly to that group's images.
    assertThat(vm.tryOpenDuplicateImageViewer(mixedImageGroup.id, simB.id)).isTrue()
    val viewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(vm.uiState.value.resolvedImageViewer).isSameInstanceAs(viewer)
    assertThat(viewer.duplicateInsightId).isEqualTo(mixedImageGroup.id)
    assertThat(viewer.initialKey).isEqualTo(simB.id.relativePath)
    assertThat(viewer.items.map { it.key }).containsExactly(simA.id.relativePath, simB.id.relativePath).inOrder()
    assertThat(viewer.items.map { it.isSelectedForTrash }).containsExactly(false, true).inOrder()
    assertThat(viewer.allSelectedForTrash).isFalse()

    // Toggling selection syncs live between duplicateGroups and resolvedImageViewer.
    vm.toggleDuplicateMemberForTrash(mixedImageGroup.id, simA.id)
    val syncedAfterToggle = vm.uiState.value.resolvedImageViewer!!
    assertThat(syncedAfterToggle.items.map { it.isSelectedForTrash }).containsExactly(true, true).inOrder()
    // pdfMember stays selected (default non-keep) so allSelectedForTrash becomes true.
    assertThat(syncedAfterToggle.allSelectedForTrash).isTrue()

    // Ignoring the active duplicate group clears the viewer automatically.
    vm.ignoreDuplicateGroup(mixedImageGroup.id)
    advanceUntilIdle()
    assertThat(vm.uiState.value.imageViewerTarget).isNull()
    assertThat(vm.uiState.value.resolvedImageViewer).isNull()

    // Large files viewer skips non-image MP4 and syncs large file selection.
    vm.selectFilter(CleanupFilter.LargeAndOld)
    assertThat(vm.tryOpenLargeFileImageViewer(sampleLargeFile.id)).isFalse()
    assertThat(vm.tryOpenLargeFileImageViewer(largeImage.id)).isTrue()
    val largeViewer = vm.uiState.value.resolvedImageViewer!!
    assertThat(largeViewer.duplicateInsightId).isNull()
    assertThat(largeViewer.items.map { it.key }).containsExactly(largeImage.id.relativePath)
    assertThat(largeViewer.items.single().isSelectedForTrash).isFalse()

    vm.toggleLargeFileForTrash(largeImage.id)
    assertThat(vm.uiState.value.resolvedImageViewer!!.items.single().isSelectedForTrash).isTrue()

    vm.dismissImageViewer()
    assertThat(vm.uiState.value.resolvedImageViewer).isNull()
  }

  private fun createViewModel(
    insightRepo: FakeInsightRepository = FakeInsightRepository(),
    cleanupRepo: FakeCleanupRepository = FakeCleanupRepository(),
    fileStorage: FakeFileStorageRepository = FakeFileStorageRepository(),
    syncTrigger: RecordingIndexSyncTrigger = RecordingIndexSyncTrigger(),
    indexer: FakeDocumentIndexer = FakeDocumentIndexer(),
    defaultDispatcher: CoroutineDispatcher = testDispatcher,
  ): CleanupViewModel = CleanupViewModel(
    insightRepository = insightRepo,
    cleanupRepository = cleanupRepo,
    fileStorage = fileStorage,
    indexSyncTrigger = syncTrigger,
    documentIndexer = indexer,
    appScope = appScope,
    clockMillis = { 1_767_139_200_000L },
    autoLoad = true,
    ioDispatcher = testDispatcher,
    defaultDispatcher = defaultDispatcher,
  )

  private class QueueingDispatcher : CoroutineDispatcher() {
    private val queue = ArrayDeque<Runnable>()

    val pendingCount: Int
      get() = queue.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
      queue.addLast(block)
    }

    fun runNext() {
      queue.removeFirst().run()
    }

    fun runLast() {
      queue.removeLast().run()
    }

    fun drainAll() {
      while (queue.isNotEmpty()) {
        queue.removeFirst().run()
      }
    }
  }

  private class FakeInsightRepository(
    initial: List<Insight> = emptyList(),
    private val updateGate: CompletableDeferred<Unit>? = null,
  ) : InsightRepository {
    private val state = MutableStateFlow(initial)
    val statusById = mutableMapOf<InsightId, InsightStatus>()
    var updateCalls = 0

    init {
      initial.forEach { statusById[it.id] = it.status }
    }

    fun setInsights(insights: List<Insight>) {
      insights.forEach { statusById.putIfAbsent(it.id, it.status) }
      state.value = insights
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
      updateCalls++
      updateGate?.await()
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
    private val failIds: Set<DocumentId> = emptySet(),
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
      if (id in failIds) {
        throw IOException("Simulated failure for ${id.relativePath}")
      }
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
    val exactA = DocumentMetadata(
      id = DocumentId("Documents/Policy.pdf"),
      displayName = "Policy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 1_500_000L,
      lastModifiedEpochMillis = 1_767_000_000_000L,
    )
    val exactB = DocumentMetadata(
      id = DocumentId("Download/Policy.pdf"),
      displayName = "Policy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 1_500_000L,
      lastModifiedEpochMillis = 1_766_900_000_000L,
    )
    val sampleExactInsight = Insight.Duplicate(
      id = InsightId("dup:EXACT:policy"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_767_000_000_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = exactA.id,
        members = listOf(exactA, exactB),
      ),
    )
    val simA = DocumentMetadata(
      id = DocumentId("DCIM/photo_1.jpg"),
      displayName = "photo_1.jpg",
      type = DocumentType.IMAGE,
      sizeBytes = 1_000_000L,
      lastModifiedEpochMillis = 1_767_000_000_000L,
    )
    val simB = DocumentMetadata(
      id = DocumentId("Pictures/photo_1_wa.jpg"),
      displayName = "photo_1_wa.jpg",
      type = DocumentType.IMAGE,
      sizeBytes = 900_000L,
      lastModifiedEpochMillis = 1_766_900_000_000L,
    )
    val sampleSimilarInsight = Insight.Duplicate(
      id = InsightId("dup:NEAR:photo"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_767_000_000_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.NEAR,
        suggestedKeepId = simA.id,
        members = listOf(simA, simB),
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
