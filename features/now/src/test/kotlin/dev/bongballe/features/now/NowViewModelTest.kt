package dev.bongballe.features.now

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.model.UserPreferences
import dev.bongballe.libs.testing.fakes.FakeDocumentCatalogRepository
import dev.bongballe.libs.testing.fakes.FakeDocumentIndexer
import dev.bongballe.libs.testing.fakes.FakeDossierRepository
import dev.bongballe.libs.testing.fakes.FakeFileStorageRepository
import dev.bongballe.libs.testing.fakes.FakeIndexSyncTrigger
import dev.bongballe.libs.testing.fakes.FakeInsightRepository
import dev.bongballe.libs.testing.fakes.FakeSearchRepository
import dev.bongballe.libs.testing.fakes.FakeUserPreferencesRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
  private lateinit var fakeInsights: GatedInsightRepository
  private lateinit var fakeDossiers: FakeDossierRepository
  private lateinit var fakeCatalog: CountingCatalogRepository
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
    fakeInsights = GatedInsightRepository()
    fakeDossiers = FakeDossierRepository()
    fakeCatalog = CountingCatalogRepository()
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
    fakeInsights.insights.value = listOf(later, sooner)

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
    assertThat(fakeInsights.statusUpdates).contains(sooner.id to InsightStatus.DISMISSED)
    assertThat(resolved).containsExactly(sooner.id)
    assertThat(vm.uiState.value.snackbarEvent).isNotNull()

    resolved.clear()
    vm.markDeadlineAddedToCalendar(later.id) { resolved.addAll(it) }
    assertThat(fakeInsights.statusUpdates).contains(later.id to InsightStatus.DONE)
    assertThat(resolved).containsExactly(later.id)
  }

  @Test
  fun dossiers_sortedWithPinnedFirstAndActiveAlertDotComputed() {
    val leaseId = DocumentId("Documents/Lease.pdf")
    val receiptId = DocumentId("Download/Receipt.pdf")
    val photoId = DocumentId("DCIM/Photo.jpg")
    fakeDossiers.dossiers.value = listOf(
      Dossier(id = "dos-unpinned", name = "Trips", documentIds = listOf(photoId, receiptId), isPinned = false),
      Dossier(id = "dos-pinned", name = "Apartment", documentIds = listOf(leaseId), isPinned = true),
    )
    fakeInsights.insights.value = listOf(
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
    fakeInsights.insights.value = listOf(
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
    fakeInsights.insights.value = listOf(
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

    fakeIndexer.mutableProgress.value =
      IndexProgress.Indexing(processedCount = 1, totalCount = 5, currentDocumentName = "a.pdf")
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    fakeDossiers.dossiers.value = listOf(
      Dossier(id = "dos-1", name = "Documents", documentIds = listOf(DocumentId("Download/a.pdf"))),
    )
    fakeIndexer.mutableProgress.value = IndexProgress.Completed(indexedCount = 5, skippedCount = 0, removedCount = 0)
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isFalse()

    fakeIndexer.mutableProgress.value = IndexProgress.Completed(
      indexedCount = 5,
      skippedCount = 0,
      removedCount = 0,
      deferredCameraCount = 12,
    )
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    vm.scanPhotosNow()
    assertThat(fakeTrigger.fullSyncRequests).isEqualTo(1)
  }

  @Test
  fun indexingEmptyState_showsDuringScanningAndIndexingUntilCompletedOrInsightsExist() {
    val doc = metadata("Download/a.pdf", "a.pdf", 1_024L, DocumentType.PDF)
    val vm = createViewModel()

    // Scanning with no feed content shows the waiting card immediately.
    fakeIndexer.mutableProgress.value = IndexProgress.Scanning(discoveredCount = 5)
    assertThat(vm.uiState.value.showIndexingEmptyState).isTrue()
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    // Indexing keeps showing the waiting card while no insights or dossiers exist.
    fakeIndexer.mutableProgress.value =
      IndexProgress.Indexing(processedCount = 1, totalCount = 5, currentDocumentName = "a.pdf")
    assertThat(vm.uiState.value.showIndexingEmptyState).isTrue()
    assertThat(vm.uiState.value.showEmptyState).isFalse()
    assertThat(vm.uiState.value.showIndexStatusCard).isTrue()

    // Once Completed with no insights, fall back to the empty state card.
    fakeIndexer.mutableProgress.value = IndexProgress.Completed(indexedCount = 5, skippedCount = 0, removedCount = 0)
    assertThat(vm.uiState.value.showIndexingEmptyState).isFalse()
    assertThat(vm.uiState.value.showEmptyState).isTrue()

    // When insights or dossiers exist during Indexing, keep feed visible and hide waiting card.
    fakeIndexer.mutableProgress.value =
      IndexProgress.Indexing(processedCount = 2, totalCount = 5, currentDocumentName = "b.pdf")
    fakeInsights.insights.value = listOf(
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

    fakeInsights.insights.value = listOf(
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

    fakeInsights.insights.value = emptyList()
    fakeDossiers.dossiers.value = listOf(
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
    fakeInsights.insights.value = docs.mapIndexed { idx, doc ->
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
    fakeInsights.insights.value = listOf(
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

    fakeIndexer.mutableProgress.value = IndexProgress.Indexing(1, 10, "a.pdf")
    fakeIndexer.mutableProgress.value = IndexProgress.Indexing(2, 10, "b.pdf")
    fakeIndexer.mutableProgress.value = IndexProgress.Completed(10, 0, 0)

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
    fakeInsights.insights.value = listOf(staleOnly)

    val vm = createViewModel()
    assertThat(vm.uiState.value.storageSavings).isNull()

    fakeInsights.insights.value = listOf(staleOnly.copy(staleFileCount = 2))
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

    assertThat(fakeInsights.statusUpdates).contains(dismissId to InsightStatus.DISMISSED)
    assertThat(fakeInsights.statusUpdates).contains(calendarId to InsightStatus.DONE)
    assertThat(resolved).containsExactly(dismissId, calendarId)
  }

  @Test
  fun resolveStorageSavings_threeCopyGroupFindsDistinctFolderAndFallsBackWhenSameFolder() {
    val keep = metadata("Documents/policy.pdf", "policy.pdf", 2_000_000L, DocumentType.PDF)
    val newerSameFolder = metadata("Documents/policy (1).pdf", "policy (1).pdf", 2_000_000L, DocumentType.PDF)
      .copy(lastModifiedEpochMillis = nowEpochMillis + 5_000L)
    val olderDifferentFolder = metadata("Download/policy.pdf", "policy.pdf", 2_000_000L, DocumentType.PDF)
      .copy(lastModifiedEpochMillis = nowEpochMillis - 5_000L)

    fakeInsights.insights.value = listOf(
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
    fakeInsights.insights.value = listOf(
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
    fakeDossiers.dossiers.value = listOf(
      Dossier(id = "dos-past", name = "Old Bills", documentIds = listOf(pastDoc.id), isPinned = false),
      Dossier(id = "dos-today", name = "Due Today", documentIds = listOf(todayDoc.id), isPinned = false),
      Dossier(id = "dos-far", name = "Next Year", documentIds = listOf(farDoc.id), isPinned = false),
    )
    fakeInsights.insights.value = listOf(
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
    fakeInsights.insights.value = listOf(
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
    assertThat(item.isSelected).isNull()

    // Background index progress tick must not dismiss open viewer.
    fakeIndexer.mutableProgress.value = IndexProgress.Indexing(processedCount = 1, totalCount = 5)
    assertThat(vm.uiState.value.imageViewer).isEqualTo(viewer)

    vm.dismissImageViewer()
    assertThat(vm.uiState.value.imageViewer).isNull()
  }

  @Test
  fun searchNudge_showsHeroWhenReadyWithSearchableDocsAndSuppressesIndexStatusCard() {
    fakeSearch.discovery.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 10,
      searchableImageCount = 2,
      suggestions = listOf(
        SearchSuggestion("Taxes", SearchSuggestionSource.COLLECTION),
        SearchSuggestion("receipt", SearchSuggestionSource.OCR_IMAGE),
      ),
    )
    fakeIndexer.mutableProgress.value = IndexProgress.Completed(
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
    fakeSearch.discovery.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 8,
      searchableImageCount = 4,
      suggestions = listOf(SearchSuggestion("Lease", SearchSuggestionSource.DOCUMENT)),
    )
    fakeDossiers.dossiers.value = listOf(
      Dossier(id = "dos-apt", name = "Apartment", documentIds = listOf(DocumentId("Documents/lease.pdf"))),
    )
    fakeIndexer.mutableProgress.value = IndexProgress.Completed(indexedCount = 12, skippedCount = 0, removedCount = 0)

    val vm = createViewModel()
    assertThat(vm.uiState.value.searchNudge?.isCompact).isTrue()

    fakeIndexer.mutableProgress.value = IndexProgress.Scanning(discoveredCount = 5)
    assertThat(vm.uiState.value.searchNudge).isNull()

    fakeIndexer.mutableProgress.value =
      IndexProgress.Indexing(processedCount = 2, totalCount = 5, currentDocumentName = "a.pdf")
    assertThat(vm.uiState.value.searchNudge).isNull()

    fakeIndexer.mutableProgress.value = IndexProgress.Failed(message = "Failed")
    assertThat(vm.uiState.value.searchNudge).isNull()
  }

  @Test
  fun searchNudge_hidesAfterDismissOrFirstSearchAndExposesUpToThreeEmptySuggestions() {
    fakeSearch.discovery.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 15,
      searchableImageCount = 5,
      suggestions = listOf(
        SearchSuggestion("Taxes", SearchSuggestionSource.COLLECTION),
        SearchSuggestion("receipt", SearchSuggestionSource.OCR_IMAGE),
        SearchSuggestion("warranty", SearchSuggestionSource.DOCUMENT),
        SearchSuggestion("passport", SearchSuggestionSource.OCR_IMAGE),
      ),
    )
    fakeIndexer.mutableProgress.value = IndexProgress.Completed(indexedCount = 20, skippedCount = 0, removedCount = 0)

    val vm = createViewModel()
    assertThat(vm.uiState.value.searchNudge).isNotNull()

    vm.dismissSearchNudge()
    assertThat(fakePrefs.state.value.searchNudgeDismissed).isTrue()
    assertThat(vm.uiState.value.searchNudge).isNull()
    assertThat(vm.uiState.value.showEmptyState).isTrue()
    assertThat(vm.uiState.value.emptyStateSuggestions).hasSize(3)

    fakePrefs.state.value = UserPreferences(hasCompletedFirstSearch = true, searchNudgeDismissed = false)
    assertThat(vm.uiState.value.searchNudge).isNull()
    assertThat(vm.uiState.value.showEmptyState).isTrue()
    assertThat(vm.uiState.value.emptyStateSuggestions.map { it.query })
      .containsExactly("Taxes", "receipt", "warranty")
      .inOrder()
  }

  @Test
  fun markVisibleInsightsSeen_marksOnlyNewVisibleInsightsAndDeduplicatesInFlight() {
    val doc = metadata("Documents/lease.pdf", "lease.pdf", 1_000L, DocumentType.PDF)
    val visibleNewDeadlines = (0 until 4).map { idx ->
      Insight.Deadline(
        id = InsightId("deadline:new:$idx"),
        status = InsightStatus.NEW,
        documentIds = listOf(doc.id),
        createdAtEpochMillis = idx.toLong(),
        title = "Renew lease $idx",
        dueDateIso = "2026-11-${(10 + idx).toString().padStart(2, '0')}",
        contextSnippet = "Due Nov ${10 + idx}",
      )
    }
    val visibleAlreadySeen = Insight.Deadline(
      id = InsightId("deadline:seen"),
      status = InsightStatus.SEEN,
      documentIds = listOf(doc.id),
      createdAtEpochMillis = 5L,
      title = "Already seen",
      dueDateIso = "2026-11-14",
      contextSnippet = "Due Nov 14",
    )
    val overflowNewDeadline = Insight.Deadline(
      id = InsightId("deadline:overflow"),
      status = InsightStatus.NEW,
      documentIds = listOf(doc.id),
      createdAtEpochMillis = 6L,
      title = "Overflow task",
      dueDateIso = "2026-11-20",
      contextSnippet = "Due Nov 20",
    )
    val savings = Insight.StorageSavings(
      id = InsightId("savings:global"),
      status = InsightStatus.NEW,
      documentIds = listOf(doc.id),
      createdAtEpochMillis = 1_000L,
      reclaimableBytes = 0L,
      duplicateGroupCount = 0,
      staleFileCount = 2,
    )
    fakeInsights.insights.value = visibleNewDeadlines + listOf(visibleAlreadySeen, overflowNewDeadline, savings)

    val vm = createViewModel()
    val state = vm.uiState.value
    assertThat(state.deadlines).hasSize(5)
    val expectedIds = visibleNewDeadlines.map { it.id } + savings.id
    assertThat(state.unseenInsightIds).containsExactlyElementsIn(expectedIds)

    val gate = CompletableDeferred<Unit>()
    fakeInsights.seenGate = gate
    vm.markVisibleInsightsSeen()
    // Repeated call while in-flight must not emit duplicate status updates.
    vm.markVisibleInsightsSeen()
    gate.complete(Unit)

    assertThat(fakeInsights.statusUpdates).containsExactlyElementsIn(expectedIds.map { it to InsightStatus.SEEN })
    assertThat(vm.uiState.value.unseenInsightIds).isEmpty()
  }

  @Test
  fun markVisibleInsightsSeen_doesNotRegressConcurrentDismissOrDoneBackToSeen() {
    val doc = metadata("Documents/lease.pdf", "lease.pdf", 1_000L, DocumentType.PDF)
    val deadlineA = Insight.Deadline(
      id = InsightId("deadline:a"),
      status = InsightStatus.NEW,
      documentIds = listOf(doc.id),
      createdAtEpochMillis = 1L,
      title = "Renew lease",
      dueDateIso = "2026-11-10",
      contextSnippet = "Due Nov 10",
    )
    val deadlineB = deadlineA.copy(id = InsightId("deadline:b"), title = "Pay bill")
    fakeInsights.insights.value = listOf(deadlineA, deadlineB)

    val vm = createViewModel()
    val seenGate = CompletableDeferred<Unit>()
    fakeInsights.seenGate = seenGate

    vm.markVisibleInsightsSeen()
    vm.dismissDeadline(deadlineA.id)
    vm.markDeadlineAddedToCalendar(deadlineB.id)
    seenGate.complete(Unit)

    val byId = fakeInsights.insights.value.associateBy { it.id }
    assertThat(byId.getValue(deadlineA.id).status).isEqualTo(InsightStatus.DISMISSED)
    assertThat(byId.getValue(deadlineB.id).status).isEqualTo(InsightStatus.DONE)
    assertThat(fakeInsights.statusUpdates).doesNotContain(deadlineA.id to InsightStatus.SEEN)
    assertThat(fakeInsights.statusUpdates).doesNotContain(deadlineB.id to InsightStatus.SEEN)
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

  private class GatedInsightRepository : FakeInsightRepository() {
    var updateGate: CompletableDeferred<Unit>? = null
    var seenGate: CompletableDeferred<Unit>? = null

    override suspend fun updateStatus(id: InsightId, status: InsightStatus) {
      updateGate?.await()
      super.updateStatus(id, status)
    }

    override suspend fun markInsightsSeen(ids: Collection<InsightId>) {
      seenGate?.await()
      super.markInsightsSeen(ids)
    }
  }

  private class CountingCatalogRepository : FakeDocumentCatalogRepository() {
    val metadataById = mutableMapOf<DocumentId, DocumentMetadata>()
    var getMetadataByIdsCalls = 0

    override suspend fun getMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata> {
      getMetadataByIdsCalls++
      return metadataById.filterKeys { it in ids }
    }
  }
}
