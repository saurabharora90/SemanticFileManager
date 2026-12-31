package dev.bongballe.features.now

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.DocumentCatalogRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierLabelContext
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchHit
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.model.UserPreferences
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NowViewModelTest {

  private val testDispatcher = UnconfinedTestDispatcher()
  private lateinit var appScope: CoroutineScope
  private lateinit var fakeIndexer: FakeDocumentIndexer
  private lateinit var fakeInsights: FakeInsightRepository
  private lateinit var fakeDossiers: FakeDossierRepository
  private lateinit var fakeCatalog: FakeDocumentCatalogRepository
  private lateinit var fakeSearch: FakeSearchRepository
  private lateinit var fakePrefs: FakeUserPreferencesRepository
  private lateinit var fakeTrigger: FakeIndexSyncTrigger
  private val nowEpochMillis: Long = LocalDate.of(2026, 11, 1)
    .atStartOfDay(ZoneId.systemDefault())
    .toInstant()
    .toEpochMilli()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    appScope = CoroutineScope(SupervisorJob() + testDispatcher)
    fakeIndexer = FakeDocumentIndexer()
    fakeInsights = FakeInsightRepository()
    fakeDossiers = FakeDossierRepository()
    fakeCatalog = FakeDocumentCatalogRepository()
    fakeSearch = FakeSearchRepository()
    fakePrefs = FakeUserPreferencesRepository()
    fakeTrigger = FakeIndexSyncTrigger()
  }

  @After
  fun tearDown() {
    appScope.cancel()
    Dispatchers.resetMain()
  }

  private fun createViewModel(): NowViewModel = NowViewModel(
    documentIndexer = fakeIndexer,
    insightRepository = fakeInsights,
    dossierRepository = fakeDossiers,
    documentCatalogRepository = fakeCatalog,
    searchRepository = fakeSearch,
    userPreferencesRepository = fakePrefs,
    fileStorage = FakeFileStorageRepository(),
    indexSyncTrigger = fakeTrigger,
    appScope = appScope,
    clockMillis = { nowEpochMillis },
    autoLoad = true,
  )

  @Test
  fun deadlines_sortedChronologicallyAndDismissAndCalendarActionsUpdateStatus() {
    val docA = metadata("Documents/Lease_2027.pdf", "Lease_2027.pdf", 2_000_000L, DocumentType.PDF)
    val docB = metadata("Download/Insurance.pdf", "Insurance.pdf", 1_500_000L, DocumentType.PDF)
    fakeCatalog.metadataById[docA.id] = docA
    fakeCatalog.metadataById[docB.id] = docB

    val later = Insight.Deadline(
      id = InsightId("deadline:later"),
      status = InsightStatus.NEW,
      documentIds = listOf(docB.id),
      createdAtEpochMillis = 2_000L,
      title = "Renew auto insurance",
      dueDateIso = "2026-11-20",
      contextSnippet = "Expires Nov 20",
    )
    val sooner = Insight.Deadline(
      id = InsightId("deadline:sooner"),
      status = InsightStatus.NEW,
      documentIds = listOf(docA.id),
      createdAtEpochMillis = 1_000L,
      title = "Sign apartment lease",
      dueDateIso = "2026-11-05",
      contextSnippet = "Due Nov 5",
    )
    fakeInsights.insightsFlow.value = listOf(later, sooner)

    val vm = createViewModel()
    val state = vm.uiState.value
    assertThat(state.loaded).isTrue()
    assertThat(state.deadlines.map { it.insightId.value })
      .containsExactly("deadline:sooner", "deadline:later")
      .inOrder()
    assertThat(state.deadlines[0].sourceFileName).isEqualTo("Lease_2027.pdf")
    assertThat(state.deadlines[1].sourceFileName).isEqualTo("Insurance.pdf")
    assertThat(state.deadlines[0].monthShort).isEqualTo("NOV")
    assertThat(state.deadlines[0].dayOfMonth).isEqualTo("5")

    val resolved = mutableListOf<InsightId>()
    vm.dismissDeadline(sooner.id) { resolved.addAll(it) }
    assertThat(fakeInsights.statusUpdates).containsEntry(sooner.id, InsightStatus.DISMISSED)
    assertThat(resolved).containsExactly(sooner.id)
    assertThat(vm.uiState.value.snackbarEvent).isNotNull()

    resolved.clear()
    vm.markDeadlineAddedToCalendar(later.id) { resolved.addAll(it) }
    assertThat(fakeInsights.statusUpdates).containsEntry(later.id, InsightStatus.DONE)
    assertThat(resolved).containsExactly(later.id)
  }

  @Test
  fun dossiers_sortedWithPinnedFirstAndActiveAlertDotComputed() {
    val leaseId = DocumentId("Documents/Lease.pdf")
    val receiptId = DocumentId("Download/Receipt.pdf")
    val photoId = DocumentId("DCIM/Photo.jpg")
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-unpinned", name = "Trips", documentIds = listOf(photoId, receiptId), isPinned = false),
      Dossier(id = "dos-pinned", name = "Apartment", documentIds = listOf(leaseId), isPinned = true),
    )
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("deadline:lease"),
        status = InsightStatus.NEW,
        documentIds = listOf(leaseId),
        createdAtEpochMillis = 1_000L,
        title = "Pay deposit",
        dueDateIso = "2026-11-10",
        contextSnippet = "Due Nov 10",
      ),
    )

    val vm = createViewModel()
    val state = vm.uiState.value
    assertThat(state.hasPinnedDossiers).isTrue()
    assertThat(state.dossiers.map { it.id }).containsExactly("dos-pinned", "dos-unpinned").inOrder()
    assertThat(state.dossiers.first().hasActiveAlert).isTrue()
    assertThat(state.dossiers.last().hasActiveAlert).isFalse()
  }

  @Test
  fun storageSavings_fallsBackToActiveDuplicatesWhenNoGlobalSavingsInsightExists() {
    val keep = metadata("Documents/Policy.pdf", "Policy.pdf", 4_000_000L, DocumentType.PDF)
    val dup = metadata("Download/Policy_copy.pdf", "Policy_copy.pdf", 4_000_000L, DocumentType.PDF)
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = InsightId("dup:policy"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = 1_000L,
        group = DuplicateGroup(
          kind = DuplicateKind.EXACT,
          suggestedKeepId = keep.id,
          members = listOf(keep, dup),
        ),
      ),
    )

    val vm = createViewModel()
    val savings = vm.uiState.value.storageSavings
    assertThat(savings).isNotNull()
    assertThat(savings!!.reclaimableBytes).isEqualTo(4_000_000L)
    assertThat(savings.duplicateGroupCount).isEqualTo(1)
    assertThat(savings.staleFileCount).isEqualTo(0)
    assertThat(savings.topDuplicateFileName).isEqualTo("Policy.pdf")
    assertThat(savings.topDuplicateLocations).isEqualTo("Download & Documents")
    assertThat(savings.topDuplicateType).isEqualTo(DocumentType.PDF)
  }

  @Test
  fun storageSavings_topDuplicatePreviewDisambiguatesSubfoldersAndAppendsRemainingCount() {
    val docA = metadata("Documents/2025/Lease.pdf", "Lease.pdf", 6_000_000L, DocumentType.PDF)
    val docB = metadata("Documents/2026/Lease.pdf", "Lease.pdf", 6_000_000L, DocumentType.PDF)
    val smallA = metadata("Download/Note.txt", "Note.txt", 1_000L, DocumentType.OTHER)
    val smallB = metadata("Documents/Note.txt", "Note.txt", 1_000L, DocumentType.OTHER)
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = InsightId("dup:small"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = 1_000L,
        group = DuplicateGroup(DuplicateKind.EXACT, smallA.id, listOf(smallA, smallB)),
      ),
      Insight.Duplicate(
        id = InsightId("dup:lease"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = 2_000L,
        group = DuplicateGroup(DuplicateKind.EXACT, docB.id, listOf(docB, docA)),
      ),
    )

    val vm = createViewModel()
    val savings = vm.uiState.value.storageSavings!!
    assertThat(savings.topDuplicateFileName).isEqualTo("Lease.pdf")
    assertThat(savings.topDuplicateLocations).isEqualTo("Documents/2025 & Documents/2026 · +1 more")
    assertThat(savings.topDuplicateType).isEqualTo(DocumentType.PDF)
  }

  @Test
  fun indexStatusAndEmptyState_hideIndexCardOnceUpToDateWithFeedContentAndTriggerScan() {
    val vm = createViewModel()
    assertThat(vm.uiState.value.showEmptyState).isTrue()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    fakeIndexer.progressFlow.value =
      IndexProgress.Indexing(processedCount = 1, totalCount = 5, currentDocumentName = "a.pdf")
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "Documents", documentIds = listOf(DocumentId("Download/a.pdf"))),
    )
    fakeIndexer.progressFlow.value = IndexProgress.Completed(indexedCount = 5, skippedCount = 0, removedCount = 0)
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isFalse()

    fakeIndexer.progressFlow.value = IndexProgress.Completed(
      indexedCount = 5,
      skippedCount = 0,
      removedCount = 0,
      deferredCameraCount = 12,
    )
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    vm.scanPhotosNow()
    assertThat(fakeTrigger.fullSyncCalls).isEqualTo(1)
  }

  @Test
  fun indexingEmptyState_showsDuringScanningAndIndexingUntilCompletedOrInsightsExist() {
    val doc = metadata("Download/a.pdf", "a.pdf", 1_024L, DocumentType.PDF)
    val vm = createViewModel()

    // Scanning with no feed content shows the waiting card immediately.
    fakeIndexer.progressFlow.value = IndexProgress.Scanning(discoveredCount = 5)
    assertThat(vm.uiState.value.showIndexingEmptyState).isTrue()
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    // Indexing keeps showing the waiting card while no insights or dossiers exist.
    fakeIndexer.progressFlow.value =
      IndexProgress.Indexing(processedCount = 1, totalCount = 5, currentDocumentName = "a.pdf")
    assertThat(vm.uiState.value.showIndexingEmptyState).isTrue()
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    // Once Completed with no insights, fall back to the empty state card.
    fakeIndexer.progressFlow.value = IndexProgress.Completed(indexedCount = 5, skippedCount = 0, removedCount = 0)
    assertThat(vm.uiState.value.showIndexingEmptyState).isFalse()
    assertThat(vm.uiState.value.showEmptyState).isTrue()

    // When insights or dossiers exist during Indexing, keep feed visible and hide waiting card.
    fakeIndexer.progressFlow.value =
      IndexProgress.Indexing(processedCount = 2, totalCount = 5, currentDocumentName = "b.pdf")
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("deadline:lease"),
        status = InsightStatus.NEW,
        documentIds = listOf(doc.id),
        createdAtEpochMillis = 1_000L,
        title = "Sign lease",
        dueDateIso = "2026-11-15",
        contextSnippet = "Due Nov 15",
      ),
    )
    assertThat(vm.uiState.value.showIndexingEmptyState).isFalse()
    assertThat(vm.uiState.value.showEmptyState).isFalse()

    fakeInsights.insightsFlow.value = listOf(
      Insight.StorageSavings(
        id = InsightId("savings:global"),
        status = InsightStatus.NEW,
        documentIds = listOf(doc.id),
        createdAtEpochMillis = 1_000L,
        reclaimableBytes = 0L,
        duplicateGroupCount = 0,
        staleFileCount = 2,
      ),
    )
    assertThat(vm.uiState.value.showIndexingEmptyState).isFalse()
    assertThat(vm.uiState.value.showEmptyState).isFalse()

    fakeInsights.insightsFlow.value = emptyList()
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "Apartment", documentIds = listOf(doc.id)),
    )
    assertThat(vm.uiState.value.showIndexingEmptyState).isFalse()
    assertThat(vm.uiState.value.showEmptyState).isFalse()
  }

  @Test
  fun focusInsight_includesDeadlineBeyondCapAndMarksHighlighted() {
    val docs = (1..6).map { idx ->
      metadata("Documents/doc_$idx.pdf", "doc_$idx.pdf", 1_000L, DocumentType.PDF)
    }
    docs.forEach { fakeCatalog.metadataById[it.id] = it }
    fakeInsights.insightsFlow.value = docs.mapIndexed { idx, doc ->
      Insight.Deadline(
        id = InsightId("deadline:$idx"),
        status = InsightStatus.NEW,
        documentIds = listOf(doc.id),
        createdAtEpochMillis = idx.toLong(),
        title = "Task ${idx + 1}",
        dueDateIso = "2026-11-${(idx + 5).toString().padStart(2, '0')}",
        contextSnippet = "Due soon",
      )
    }

    val vm = createViewModel()
    assertThat(vm.uiState.value.deadlines).hasSize(5)

    vm.setFocusInsightId("deadline:5")
    assertThat(vm.uiState.value.deadlines).hasSize(6)
    assertThat(vm.uiState.value.deadlines.last().isHighlighted).isTrue()
  }

  @Test
  fun indexProgressTicks_doNotRequeryMissingDeadlineMetadata() {
    val externalDoc = metadata("Documents/External.pdf", "External.pdf", 2_000L, DocumentType.PDF)
    fakeCatalog.metadataById[externalDoc.id] = externalDoc
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("deadline:ext"),
        status = InsightStatus.NEW,
        documentIds = listOf(externalDoc.id),
        createdAtEpochMillis = 1_000L,
        title = "Submit form",
        dueDateIso = "2026-11-12",
        contextSnippet = "Due Nov 12",
      ),
    )

    val vm = createViewModel()
    assertThat(fakeCatalog.getMetadataByIdsCalls).isEqualTo(1)

    fakeIndexer.progressFlow.value = IndexProgress.Indexing(1, 10, "a.pdf")
    fakeIndexer.progressFlow.value = IndexProgress.Indexing(2, 10, "b.pdf")
    fakeIndexer.progressFlow.value = IndexProgress.Completed(10, 0, 0)

    assertThat(fakeCatalog.getMetadataByIdsCalls).isEqualTo(1)
    assertThat(vm.uiState.value.indexProgress).isEqualTo(IndexProgress.Completed(10, 0, 0))
  }

  @Test
  fun resolveStorageSavings_derivesDuplicateMetricsLiveAndRetainsStaleCount() {
    val staleOnly = Insight.StorageSavings(
      id = InsightId("savings:global"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Download/old.mp4")),
      createdAtEpochMillis = 1_000L,
      reclaimableBytes = 99_000_000L,
      duplicateGroupCount = 3,
      staleFileCount = 0,
    )
    fakeInsights.insightsFlow.value = listOf(staleOnly)

    val vm = createViewModel()
    assertThat(vm.uiState.value.storageSavings).isNull()

    fakeInsights.insightsFlow.value = listOf(staleOnly.copy(staleFileCount = 2))
    val staleCard = vm.uiState.value.storageSavings
    assertThat(staleCard).isNotNull()
    assertThat(staleCard!!.reclaimableBytes).isEqualTo(0L)
    assertThat(staleCard.duplicateGroupCount).isEqualTo(0)
    assertThat(staleCard.staleFileCount).isEqualTo(2)
  }

  @Test
  fun deadlineActions_invokeOnResolvedEvenAfterViewModelStoreClear() {
    val dismissId = InsightId("deadline:dismiss")
    val calendarId = InsightId("deadline:cal")
    val gate = CompletableDeferred<Unit>()
    fakeInsights.updateGate = gate
    val store = ViewModelStore()
    val factory = viewModelFactory {
      initializer { createViewModel() }
    }
    val vm = ViewModelProvider(store, factory)[NowViewModel::class.java]
    val resolved = mutableListOf<InsightId>()

    vm.dismissDeadline(dismissId) { resolved.addAll(it) }
    vm.markDeadlineAddedToCalendar(calendarId) { resolved.addAll(it) }
    store.clear()
    gate.complete(Unit)

    assertThat(fakeInsights.statusUpdates).containsEntry(dismissId, InsightStatus.DISMISSED)
    assertThat(fakeInsights.statusUpdates).containsEntry(calendarId, InsightStatus.DONE)
    assertThat(resolved).containsExactly(dismissId, calendarId)
  }

  @Test
  fun resolveStorageSavings_threeCopyGroupFindsDistinctFolderAndFallsBackWhenSameFolder() {
    val keep = metadata("Documents/policy.pdf", "policy.pdf", 2_000_000L, DocumentType.PDF)
    val newerSameFolder = metadata("Documents/policy (1).pdf", "policy (1).pdf", 2_000_000L, DocumentType.PDF)
      .copy(lastModifiedEpochMillis = nowEpochMillis + 5_000L)
    val olderDifferentFolder = metadata("Download/policy.pdf", "policy.pdf", 2_000_000L, DocumentType.PDF)
      .copy(lastModifiedEpochMillis = nowEpochMillis - 5_000L)

    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = InsightId("dup:mixed-3"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowEpochMillis,
        group = DuplicateGroup(
          kind = DuplicateKind.EXACT,
          suggestedKeepId = keep.id,
          members = listOf(keep, newerSameFolder, olderDifferentFolder),
        ),
      ),
    )

    val vm = createViewModel()
    assertThat(vm.uiState.value.storageSavings?.topDuplicateLocations).isEqualTo("Download & Documents")

    val thirdSameFolder = metadata("Documents/policy (2).pdf", "policy (2).pdf", 2_000_000L, DocumentType.PDF)
    fakeInsights.insightsFlow.value = listOf(
      Insight.Duplicate(
        id = InsightId("dup:same-3"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = nowEpochMillis,
        group = DuplicateGroup(
          kind = DuplicateKind.EXACT,
          suggestedKeepId = keep.id,
          members = listOf(keep, newerSameFolder, thirdSameFolder),
        ),
      ),
    )
    assertThat(vm.uiState.value.storageSavings?.topDuplicateLocations).isEqualTo("3 copies in Documents")
  }

  @Test
  fun deadlines_filterPastAndFarFutureAndUpdateOnRefreshCurrentDate() {
    val today = LocalDate.of(2026, 11, 1)
    var currentMillis = today.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
    val pastDoc = metadata("Documents/old.pdf", "old.pdf", 1_000L, DocumentType.PDF)
    val todayDoc = metadata("Documents/today.pdf", "today.pdf", 1_000L, DocumentType.PDF)
    val edgeDoc = metadata("Documents/edge.pdf", "edge.pdf", 1_000L, DocumentType.PDF)
    val farDoc = metadata("Documents/far.pdf", "far.pdf", 1_000L, DocumentType.PDF)
    listOf(pastDoc, todayDoc, edgeDoc, farDoc).forEach { fakeCatalog.metadataById[it.id] = it }
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-past", name = "Old Bills", documentIds = listOf(pastDoc.id), isPinned = false),
      Dossier(id = "dos-today", name = "Due Today", documentIds = listOf(todayDoc.id), isPinned = false),
      Dossier(id = "dos-far", name = "Next Year", documentIds = listOf(farDoc.id), isPinned = false),
    )
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("deadline:old"),
        status = InsightStatus.NEW,
        documentIds = listOf(pastDoc.id),
        createdAtEpochMillis = 1_000L,
        title = "Old electric bill · Payment due",
        dueDateIso = today.minusYears(2).toString(),
        contextSnippet = "Payment due 2024-11-01",
      ),
      Insight.Deadline(
        id = InsightId("deadline:yesterday"),
        status = InsightStatus.NEW,
        documentIds = listOf(pastDoc.id),
        createdAtEpochMillis = 2_000L,
        title = "Yesterday bill",
        dueDateIso = today.minusDays(1).toString(),
        contextSnippet = "Payment due 2026-10-31",
      ),
      Insight.Deadline(
        id = InsightId("deadline:today"),
        status = InsightStatus.NEW,
        documentIds = listOf(todayDoc.id),
        createdAtEpochMillis = 3_000L,
        title = "Rent · Payment due",
        dueDateIso = today.toString(),
        contextSnippet = "Monthly rent due today",
      ),
      Insight.Deadline(
        id = InsightId("deadline:edge60"),
        status = InsightStatus.NEW,
        documentIds = listOf(edgeDoc.id),
        createdAtEpochMillis = 4_000L,
        title = "Annual policy renews",
        dueDateIso = today.plusDays(60).toString(),
        contextSnippet = "Renews in 60 days",
      ),
      Insight.Deadline(
        id = InsightId("deadline:far61"),
        status = InsightStatus.NEW,
        documentIds = listOf(farDoc.id),
        createdAtEpochMillis = 5_000L,
        title = "Far future filing",
        dueDateIso = today.plusDays(61).toString(),
        contextSnippet = "Due in 61 days",
      ),
    )

    val vm = NowViewModel(
      documentIndexer = fakeIndexer,
      insightRepository = fakeInsights,
      dossierRepository = fakeDossiers,
      documentCatalogRepository = fakeCatalog,
      searchRepository = fakeSearch,
      userPreferencesRepository = fakePrefs,
      fileStorage = FakeFileStorageRepository(),
      indexSyncTrigger = fakeTrigger,
      appScope = appScope,
      clockMillis = { currentMillis },
      autoLoad = true,
      zoneIdProvider = { ZoneId.of("UTC") },
    )

    assertThat(vm.uiState.value.deadlines.map { it.insightId.value })
      .containsExactly("deadline:today", "deadline:edge60")
      .inOrder()
    val alertByDossier = vm.uiState.value.dossiers.associate { it.id to it.hasActiveAlert }
    assertThat(alertByDossier["dos-past"]).isFalse()
    assertThat(alertByDossier["dos-today"]).isTrue()
    assertThat(alertByDossier["dos-far"]).isFalse()

    // Advance past midnight so deadline:today expires and deadline:far61 enters the 60-day window.
    currentMillis = today.plusDays(1).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
    vm.refreshCurrentDate()

    assertThat(vm.uiState.value.deadlines.map { it.insightId.value })
      .containsExactly("deadline:edge60", "deadline:far61")
      .inOrder()
    val updatedAlerts = vm.uiState.value.dossiers.associate { it.id to it.hasActiveAlert }
    assertThat(updatedAlerts["dos-today"]).isFalse()
    assertThat(updatedAlerts["dos-far"]).isTrue()
  }

  @Test
  fun imageViewer_opensDeadlineImageRejectsPdfAndSurvivesFeedEmissions() {
    val pdf = metadata("Documents/lease.pdf", "lease.pdf", 900_000L, DocumentType.PDF)
    val deadlineImg = metadata("DCIM/notice.jpg", "notice.jpg", 400_000L, DocumentType.IMAGE)
    fakeCatalog.metadataById[pdf.id] = pdf
    fakeCatalog.metadataById[deadlineImg.id] = deadlineImg
    fakeInsights.insightsFlow.value = listOf(
      Insight.Deadline(
        id = InsightId("deadline:pdf"),
        status = InsightStatus.NEW,
        documentIds = listOf(pdf.id),
        createdAtEpochMillis = 900L,
        title = "Sign lease",
        dueDateIso = "2026-11-12",
        contextSnippet = "Due Nov 12",
      ),
      Insight.Deadline(
        id = InsightId("deadline:img"),
        status = InsightStatus.NEW,
        documentIds = listOf(deadlineImg.id),
        createdAtEpochMillis = 1_000L,
        title = "Pay parking ticket",
        dueDateIso = "2026-11-10",
        contextSnippet = "Due Nov 10",
      ),
    )

    val vm = createViewModel()
    assertThat(vm.tryOpenDeadlineImage(pdf.id)).isFalse()
    assertThat(vm.uiState.value.imageViewer).isNull()

    assertThat(vm.tryOpenDeadlineImage(deadlineImg.id)).isTrue()
    val viewer = vm.uiState.value.imageViewer!!
    assertThat(viewer.items.map { it.key }).containsExactly(deadlineImg.id.relativePath)
    val item = viewer.items.single()
    assertThat(item.displayName).isEqualTo("notice.jpg")
    assertThat(item.sizeBytes).isEqualTo(400_000L)
    assertThat(item.lastModifiedEpochMillis).isEqualTo(nowEpochMillis)
    assertThat(item.subtitle).isEqualTo("${formatByteSize(400_000L)} · DCIM")
    assertThat(item.isSelectedForTrash).isNull()

    // Background index progress tick must not dismiss open viewer.
    fakeIndexer.progressFlow.value = IndexProgress.Indexing(processedCount = 1, totalCount = 5)
    assertThat(vm.uiState.value.imageViewer).isEqualTo(viewer)

    vm.dismissImageViewer()
    assertThat(vm.uiState.value.imageViewer).isNull()
  }

  @Test
  fun searchNudge_showsHeroWhenReadyWithSearchableDocsAndSuppressesIndexStatusCard() {
    fakeSearch.discoveryFlow.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 10,
      searchableImageCount = 2,
      suggestions = listOf(
        SearchSuggestion("Taxes", SearchSuggestionSource.COLLECTION),
        SearchSuggestion("receipt", SearchSuggestionSource.OCR_IMAGE),
      ),
    )
    fakeIndexer.progressFlow.value = IndexProgress.Completed(
      indexedCount = 12,
      skippedCount = 0,
      removedCount = 0,
      deferredCameraCount = 8,
      pendingOcrModelCount = 1,
    )

    val vm = createViewModel()
    val state = vm.uiState.value
    val nudge = checkNotNull(state.searchNudge)
    assertThat(nudge.searchableDocumentCount).isEqualTo(10)
    assertThat(nudge.searchableImageCount).isEqualTo(2)
    assertThat(nudge.totalSearchableCount).isEqualTo(12)
    assertThat(nudge.deferredCameraCount).isEqualTo(8)
    assertThat(nudge.pendingOcrModelCount).isEqualTo(1)
    assertThat(nudge.isCompact).isFalse()
    assertThat(state.showIndexStatusCard).isFalse()
    assertThat(state.showEmptyState).isFalse()
  }

  @Test
  fun searchNudge_usesCompactVariantWhenFeedHasContentAndHidesDuringIndexingOrFailure() {
    fakeSearch.discoveryFlow.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 8,
      searchableImageCount = 4,
      suggestions = listOf(SearchSuggestion("Lease", SearchSuggestionSource.DOCUMENT)),
    )
    fakeDossiers.dossiersFlow.value = listOf(
      Dossier(id = "dos-apt", name = "Apartment", documentIds = listOf(DocumentId("Documents/lease.pdf"))),
    )
    fakeIndexer.progressFlow.value = IndexProgress.Completed(indexedCount = 12, skippedCount = 0, removedCount = 0)

    val vm = createViewModel()
    assertThat(vm.uiState.value.searchNudge?.isCompact).isTrue()

    fakeIndexer.progressFlow.value = IndexProgress.Scanning(discoveredCount = 5)
    assertThat(vm.uiState.value.searchNudge).isNull()

    fakeIndexer.progressFlow.value =
      IndexProgress.Indexing(processedCount = 2, totalCount = 5, currentDocumentName = "a.pdf")
    assertThat(vm.uiState.value.searchNudge).isNull()

    fakeIndexer.progressFlow.value = IndexProgress.Failed(message = "Failed")
    assertThat(vm.uiState.value.searchNudge).isNull()
  }

  @Test
  fun searchNudge_hidesAfterDismissOrFirstSearchAndExposesUpToThreeEmptySuggestions() {
    fakeSearch.discoveryFlow.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 15,
      searchableImageCount = 5,
      suggestions = listOf(
        SearchSuggestion("Taxes", SearchSuggestionSource.COLLECTION),
        SearchSuggestion("receipt", SearchSuggestionSource.OCR_IMAGE),
        SearchSuggestion("warranty", SearchSuggestionSource.DOCUMENT),
        SearchSuggestion("passport", SearchSuggestionSource.OCR_IMAGE),
      ),
    )
    fakeIndexer.progressFlow.value = IndexProgress.Completed(indexedCount = 20, skippedCount = 0, removedCount = 0)

    val vm = createViewModel()
    assertThat(vm.uiState.value.searchNudge).isNotNull()

    vm.dismissSearchNudge()
    assertThat(fakePrefs.prefsFlow.value.searchNudgeDismissed).isTrue()
    assertThat(vm.uiState.value.searchNudge).isNull()
    assertThat(vm.uiState.value.showEmptyState).isTrue()
    assertThat(vm.uiState.value.emptyStateSuggestions).hasSize(3)

    fakePrefs.prefsFlow.value = UserPreferences(hasCompletedFirstSearch = true, searchNudgeDismissed = false)
    assertThat(vm.uiState.value.searchNudge).isNull()
    assertThat(vm.uiState.value.showEmptyState).isTrue()
    assertThat(vm.uiState.value.emptyStateSuggestions.map { it.query })
      .containsExactly("Taxes", "receipt", "warranty")
      .inOrder()
  }

  private fun metadata(
    path: String,
    name: String,
    sizeBytes: Long,
    type: DocumentType,
  ): DocumentMetadata = DocumentMetadata(
    id = DocumentId(path),
    displayName = name,
    type = type,
    sizeBytes = sizeBytes,
    lastModifiedEpochMillis = nowEpochMillis,
    sha256 = path,
    extractionStatus = ExtractionStatus.INDEXED,
    trashedAtEpochMillis = null,
  )

  private class FakeDocumentIndexer : DocumentIndexer {
    val progressFlow = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
    override val progress: StateFlow<IndexProgress> = progressFlow
    override suspend fun sync(
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      syncMode: IndexSyncMode,
      ocrEnabled: Boolean,
      preferencesProvider: (suspend () -> UserPreferences)?,
      clockMillis: (() -> Long)?,
      onProgress: (IndexProgress) -> Unit,
    ): IndexProgress.Completed = IndexProgress.Completed(0, 0, 0)
    override suspend fun wipeIndex() = Unit
  }

  private class FakeInsightRepository : InsightRepository {
    val insightsFlow = MutableStateFlow<List<Insight>>(emptyList())
    val statusUpdates = mutableMapOf<InsightId, InsightStatus>()
    var updateGate: CompletableDeferred<Unit>? = null

    override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> = insightsFlow

    override suspend fun updateStatus(id: InsightId, status: InsightStatus) {
      updateGate?.await()
      statusUpdates[id] = status
      insightsFlow.value = insightsFlow.value.filterNot { it.id == id && status != InsightStatus.SEEN }
    }

    override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) = Unit
  }

  private class FakeDossierRepository : DossierRepository {
    val dossiersFlow = MutableStateFlow<List<Dossier>>(emptyList())
    override fun observeDossiers(): Flow<List<Dossier>> = dossiersFlow
    override suspend fun renameDossier(id: String, newName: String) = Unit
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier = error("Unused")
    override suspend fun createDossier(name: String, documentIds: List<DocumentId>): Dossier = error("Unused")
    override suspend fun addDocumentToDossier(dossierId: String, documentId: DocumentId) = Unit
    override suspend fun removeDocumentFromDossier(dossierId: String, documentId: DocumentId) = Unit
    override suspend fun getLabelContext(
      documentIds: List<DocumentId>,
      maxDocs: Int,
      maxCharsPerDoc: Int,
    ): DossierLabelContext = DossierLabelContext(emptyList(), emptyList())
    override suspend fun applyEnrichedLabel(id: String, suggestedName: String): Boolean = false
    override suspend fun markEnrichmentAttempted(id: String) = Unit
  }

  private class FakeDocumentCatalogRepository : DocumentCatalogRepository {
    val metadataById = mutableMapOf<DocumentId, DocumentMetadata>()
    var getMetadataByIdsCalls = 0

    override suspend fun getMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata> {
      getMetadataByIdsCalls++
      return metadataById.filterKeys { it in ids }
    }
  }

  private class FakeSearchRepository : SearchRepository {
    val discoveryFlow = MutableStateFlow(SearchDiscoverySnapshot())
    override suspend fun instantSearch(
      query: String,
      limit: Int,
      dossierId: String?,
    ): List<DocumentMetadata> = emptyList()
    override suspend fun search(
      query: String,
      limit: Int,
      minScore: Float,
      dossierId: String?,
    ): List<SearchHit> = emptyList()
    override fun observeSearchDiscovery(maxSuggestions: Int): Flow<SearchDiscoverySnapshot> = discoveryFlow
  }

  private class FakeUserPreferencesRepository : UserPreferencesRepository {
    val prefsFlow = MutableStateFlow(UserPreferences())
    override val preferences: Flow<UserPreferences> = prefsFlow
    override suspend fun getPreferences(): UserPreferences = prefsFlow.value
    override suspend fun addExcludedDir(relativeDir: String) = Unit
    override suspend fun removeExcludedDir(relativeDir: String) = Unit
    override suspend fun setOcrEnabled(enabled: Boolean) = Unit
    override suspend fun setSmartDossierLabelsEnabled(enabled: Boolean) = Unit
    override suspend fun setDeadlineRemindersEnabled(enabled: Boolean) = Unit
    override suspend fun setDuplicateAlertsEnabled(enabled: Boolean) = Unit
    override suspend fun setWeeklyStorageDigestEnabled(enabled: Boolean) = Unit
    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit
    override suspend fun setLastStorageDigestNotifiedEpochMillis(epochMillis: Long) = Unit
    override suspend fun setHasCompletedFirstSearch(completed: Boolean) {
      prefsFlow.value = prefsFlow.value.copy(hasCompletedFirstSearch = completed)
    }
    override suspend fun setSearchNudgeDismissed(dismissed: Boolean) {
      prefsFlow.value = prefsFlow.value.copy(searchNudgeDismissed = dismissed)
    }
  }

  private class FakeIndexSyncTrigger : IndexSyncTrigger {
    var fullSyncCalls = 0
    override fun requestImmediateSync() = Unit
    override fun requestFullSync() {
      fullSyncCalls++
    }
  }

  private class FakeFileStorageRepository : FileStorageRepository {
    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = File("/tmp", id.relativePath)
    override suspend fun computeSha256(id: DocumentId): String = "0"
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument = error("Unused")
    override suspend fun restoreDocument(id: DocumentId): Boolean = false
    override suspend fun listTrashedDocuments(): List<TrashedDocument> = emptyList()
    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int = 0
    override suspend fun listDirectory(directory: File): List<File> = emptyList()
    override suspend fun renameFile(file: File, newName: String): File? = file
    override suspend fun moveFile(file: File, targetDirectory: File): File? = file
    override suspend fun copyFile(file: File, targetDirectory: File): File? = file
  }
}
