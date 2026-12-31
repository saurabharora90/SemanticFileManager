package dev.bongballe.features.now

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class NowUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun nowScreen_triggersCalendarSourceDismissReviewAndDossierActions() {
    val deadlineId = InsightId("deadline:lease")
    val leaseDoc = DocumentId("Documents/Lease_2027.pdf")
    var calendarClicked = false
    var dismissedId: InsightId? = null
    val openedDocs = mutableListOf<DocumentId>()
    var reviewClicked = false
    var openedDossierId: String? = null
    var seeAllClicked = false

    val state = NowUiState(
      loaded = true,
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = deadlineId,
          title = "Sign apartment lease",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = leaseDoc,
          sourceFileName = "Lease_2027.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "Due Nov 15",
          isHighlighted = false,
        ),
      ),
      storageSavings = NowStorageSavingsUiModel(
        insightId = InsightId("savings:global"),
        reclaimableBytes = 12L * 1_024L * 1_024L,
        duplicateGroupCount = 2,
        staleFileCount = 1,
        topDuplicateFileName = "Policy.pdf",
        topDuplicateLocations = "WhatsApp & Documents · +1 more",
        topDuplicateType = DocumentType.PDF,
      ),
      dossiers = listOf(
        NowDossierCardUiModel(
          id = "dos-apt",
          name = "Apartment",
          fileCount = 4,
          isPinned = true,
          hasActiveAlert = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = { calendarClicked = true },
        onOpenDocument = { openedDocs.add(it) },
        onDismissDeadline = { dismissedId = it },
        onReviewCleanup = { reviewClicked = true },
        onOpenDossier = { openedDossierId = it },
        onSeeAllDossiers = { seeAllClicked = true },
      )
    }

    composeTestRule.onNodeWithText("Offline Verified").assertDoesNotExist()
    composeTestRule.onNodeWithText("Due Nov 15").assertIsDisplayed()
    composeTestRule.onNodeWithText("Add to calendar").performClick()
    assertThat(calendarClicked).isTrue()

    composeTestRule.onNodeWithText("Lease_2027.pdf").performClick()
    assertThat(openedDocs).contains(leaseDoc)

    composeTestRule.onNodeWithText("Ignore").performClick()
    assertThat(dismissedId).isEqualTo(deadlineId)

    composeTestRule.onNodeWithText("Policy.pdf")
      .performScrollTo()
      .assertIsDisplayed()
    composeTestRule.onNodeWithText("WhatsApp & Documents · +1 more")
      .performScrollTo()
      .assertIsDisplayed()
    composeTestRule.onNodeWithText("Review & clean").performScrollTo().performClick()
    assertThat(reviewClicked).isTrue()

    composeTestRule.onNodeWithText("Always undoable", substring = true, ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("Pinned collections").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Apartment").performScrollTo().performClick()
    assertThat(openedDossierId).isEqualTo("dos-apt")

    composeTestRule.onNodeWithText("See all").performScrollTo().performClick()
    assertThat(seeAllClicked).isTrue()
  }

  @Test
  fun deadlineCard_omitsRedundantSubtitleMatchingTitle() {
    val state = NowUiState(
      loaded = true,
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = InsightId("deadline:dup-sub"),
          title = "Payment due",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = DocumentId("Documents/bill.pdf"),
          sourceFileName = "bill.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "payment due.",
          isHighlighted = false,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
      )
    }

    composeTestRule.onNodeWithText("Payment due").assertIsDisplayed()
    composeTestRule.onNodeWithText("payment due.").assertDoesNotExist()
  }

  @Test
  fun indexStatusCard_showsDeferredCameraCopyAndTriggersScanNow() {
    var scanClicks = 0
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(
        indexedCount = 12,
        skippedCount = 3,
        removedCount = 0,
        deferredCameraCount = 47,
        pendingOcrModelCount = 2,
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = { scanClicks++ },
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
      )
    }

    composeTestRule.onNodeWithText("Documents up to date").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "47 camera photos queued to scan while charging and idle. " +
        "2 files waiting for an on-device OCR model download.",
    ).assertIsDisplayed()
    composeTestRule.onNodeWithText("Scan photos now").performClick()
    assertThat(scanClicks).isEqualTo(1)
  }

  @Test
  fun indexingWithoutInsights_notificationsEnabled_showsWaitingCardAndExploresFiles() {
    var exploreClicks = 0
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(processedCount = 12, totalCount = 40, currentDocumentName = "a.pdf"),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
        notificationsEnabled = true,
        onExploreFiles = { exploreClicks++ },
      )
    }

    composeTestRule.onNodeWithText("Preparing intelligent insights").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "Deadlines, duplicate cleanup, and collections will appear here once indexing completes. " +
        "We'll notify you when it's ready. In the meantime, you can explore your files in the Files tab.",
    ).assertIsDisplayed()
    composeTestRule.onNodeWithText("Enable notifications").assertDoesNotExist()
    composeTestRule.onNodeWithText("Explore files").performClick()
    assertThat(exploreClicks).isEqualTo(1)
  }

  @Test
  fun indexingWithoutInsights_notificationsDisabled_offersEnableAndExploreActions() {
    var enableClicks = 0
    var exploreClicks = 0
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(processedCount = 5, totalCount = 20, currentDocumentName = "a.pdf"),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
        notificationsEnabled = false,
        onEnableNotifications = { enableClicks++ },
        onExploreFiles = { exploreClicks++ },
      )
    }

    composeTestRule.onNodeWithText("Preparing intelligent insights").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "Deadlines, duplicate cleanup, and collections will appear here once indexing completes. " +
        "Enable notifications to know when it's ready, or check back later. " +
        "In the meantime, you can explore your files in the Files tab.",
    ).assertIsDisplayed()
    composeTestRule.onNodeWithText("Enable notifications").performClick()
    composeTestRule.onNodeWithText("Explore files").performClick()
    assertThat(enableClicks).isEqualTo(1)
    assertThat(exploreClicks).isEqualTo(1)
  }

  @Test
  fun indexingWithExistingInsights_keepsInsightsVisible() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(processedCount = 3, totalCount = 10, currentDocumentName = "new.pdf"),
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = InsightId("deadline:lease"),
          title = "Sign apartment lease",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = DocumentId("Documents/Lease_2027.pdf"),
          sourceFileName = "Lease_2027.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "Due Nov 15",
          isHighlighted = false,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
      )
    }

    composeTestRule.onNodeWithText("Preparing intelligent insights").assertDoesNotExist()
    composeTestRule.onNodeWithText("Sign apartment lease").assertIsDisplayed()
  }
}
