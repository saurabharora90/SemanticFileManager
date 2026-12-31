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
  fun nowScreen_triggersCalendarSourceDismissReviewDossierAndRecentActions() {
    val now = 1_793_491_200_000L // Nov 1, 2026
    val deadlineId = InsightId("deadline:lease")
    val leaseDoc = DocumentId("Documents/Lease_2027.pdf")
    val recentDoc = DocumentId("WhatsApp/Media/Receipt.jpg")
    var calendarClicked = false
    var dismissedId: InsightId? = null
    var openedDocs = mutableListOf<DocumentId>()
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
      recentFiles = listOf(
        NowRecentFileUiModel(
          documentId = recentDoc,
          displayName = "Receipt.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 640L * 1_024L,
          lastModifiedEpochMillis = now,
          sourceLabel = "WhatsApp",
        ),
      ),
      nowEpochMillis = now,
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

    composeTestRule.onNodeWithText("Receipt.jpg").performScrollTo().performClick()
    assertThat(openedDocs).contains(recentDoc)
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
}
