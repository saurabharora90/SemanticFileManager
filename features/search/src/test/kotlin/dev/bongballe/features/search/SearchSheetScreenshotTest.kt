package dev.bongballe.features.search

import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.model.A2uiAction
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.A2uiComparisonRow
import dev.bongballe.libs.model.A2uiTimelineItem
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.Citation
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h740dp-xhdpi")
class SearchSheetScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun search_sheet_zero_query_suggestions() {
    val state = SearchUiState(
      discovery = SearchDiscoverySnapshot(
        searchableDocumentCount = 48,
        searchableImageCount = 94,
        suggestions = listOf(
          SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
          SearchSuggestion("password", SearchSuggestionSource.OCR_IMAGE),
          SearchSuggestion("Japan Trip", SearchSuggestionSource.COLLECTION),
          SearchSuggestion("warranty", SearchSuggestionSource.DOCUMENT),
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
        SearchSheetContent(
          uiState = state,
          onQueryChange = {},
          onSubmitQuery = {},
          onClearQuery = {},
          onClearScope = {},
          onSelectSuggestion = {},
          onAskOnDevice = {},
          onOpenDocument = {},
          onDone = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun search_sheet_hybrid_results() {
    val state = SearchUiState(
      query = "warranty",
      llmAvailability = LlmAvailability.Ready("gemini-nano"),
      contentHits = listOf(
        SearchResultItemUiModel(
          documentId = DocumentId("Downloads/espresso-manual.pdf"),
          displayName = "espresso-manual.pdf",
          documentType = DocumentType.PDF,
          sourceLabel = "Downloads",
          pageNumber = 4,
          snippet = "...24-month limited warranty covers boiler and pump replacement...",
          isContentMatch = true,
          sizeBytes = 3_200_000L,
        ),
        SearchResultItemUiModel(
          documentId = DocumentId("Screenshots/IMG_receipt_scan.jpg"),
          displayName = "IMG_receipt_scan.jpg",
          documentType = DocumentType.IMAGE,
          sourceLabel = "Screenshots",
          pageNumber = 1,
          snippet = "...Espresso machine receipt · 24-month warranty included...",
          isContentMatch = true,
          sizeBytes = 620_000L,
        ),
      ),
      instantHits = listOf(
        SearchResultItemUiModel(
          documentId = DocumentId("Documents/warranty-notes.txt"),
          displayName = "warranty-notes.txt",
          documentType = DocumentType.TEXT,
          sourceLabel = "Documents",
          pageNumber = null,
          snippet = null,
          isContentMatch = false,
          sizeBytes = 4_096L,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
        SearchSheetContent(
          uiState = state,
          onQueryChange = {},
          onSubmitQuery = {},
          onClearQuery = {},
          onClearScope = {},
          onSelectSuggestion = {},
          onAskOnDevice = {},
          onOpenDocument = {},
          onDone = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun search_sheet_ask_answer() {
    val leaseId = DocumentId("Documents/Lease_2027_Renewal.pdf")
    val state = SearchUiState(
      query = "When does my lease renew?",
      scopedDossierId = "lease-1",
      scopedDossierName = "Apartment Lease",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Renewal signature is requested before Nov 15, 2026.",
          cards = listOf(
            A2uiCard.Summary(
              title = "Key renewal terms",
              summary = "",
              highlights = listOf(
                "Sign before Nov 15, 2026",
                "Security deposit: $2,400 refundable within 21 days",
              ),
              citations = listOf(1),
              actions = listOf(
                A2uiAction.RedactAndShare(leaseId, label = "Share clean"),
              ),
            ),
          ),
          citations = listOf(
            Citation(1, leaseId, "Lease_2027_Renewal.pdf", pageNumber = 2, excerpt = "Nov 15, 2026"),
          ),
          isGrounded = true,
        ),
      ),
      contentHits = listOf(
        SearchResultItemUiModel(
          documentId = leaseId,
          displayName = "Lease_2027_Renewal.pdf",
          documentType = DocumentType.PDF,
          sourceLabel = "Documents",
          pageNumber = 2,
          snippet = "Renewal signature requested before Nov 15, 2026. Security deposit $2,400.",
          isContentMatch = true,
          sizeBytes = 1_850_000L,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
        SearchSheetContent(
          uiState = state,
          onQueryChange = {},
          onSubmitQuery = {},
          onClearQuery = {},
          onClearScope = {},
          onSelectSuggestion = {},
          onAskOnDevice = {},
          onOpenDocument = {},
          onDone = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun search_sheet_ask_fact_and_timeline() {
    val leaseId = DocumentId("Documents/Lease_2027_Renewal.pdf")
    val state = SearchUiState(
      query = "What is my new rent and renewal deadline?",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Monthly rent is $2,400 and your renewal signature is due Nov 15, 2026 [1].",
          cards = listOf(
            A2uiCard.FactCallout(
              title = "Monthly rent",
              value = "$2,400",
              subtitle = "Effective Jan 1, 2027",
              citations = listOf(1),
              actions = listOf(
                A2uiAction.RedactAndShare(leaseId, label = "Share clean"),
              ),
            ),
            A2uiCard.Timeline(
              title = "Key renewal dates",
              items = listOf(
                A2uiTimelineItem("Nov 15, 2026", "Sign renewal addendum", isoDate = "2026-11-15"),
                A2uiTimelineItem("Jan 1, 2027", "New term begins"),
              ),
              citations = listOf(1),
              actions = listOf(
                A2uiAction.AddDeadlineReminder(
                  title = "Sign renewal addendum",
                  dueDateIso = "2026-11-15",
                  documentId = leaseId,
                  label = "Add to calendar",
                ),
              ),
            ),
          ),
          citations = listOf(
            Citation(1, leaseId, "Lease_2027_Renewal.pdf", pageNumber = 2, excerpt = "$2,400"),
          ),
          isGrounded = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
        SearchSheetContent(
          uiState = state,
          onQueryChange = {},
          onSubmitQuery = {},
          onClearQuery = {},
          onClearScope = {},
          onSelectSuggestion = {},
          onAskOnDevice = {},
          onOpenDocument = {},
          onDone = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun search_sheet_ask_comparison_table() {
    val prevId = DocumentId("Documents/Lease_2025.pdf")
    val latestId = DocumentId("Documents/Lease_2026.pdf")
    val state = SearchUiState(
      query = "How did my lease change from 2025 to 2026?",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Rent increased by $150/mo and the pet fee rose by $15/mo [1, 2].",
          cards = listOf(
            A2uiCard.ComparisonTable(
              title = "Lease changes",
              columnA = "2025",
              columnB = "2026",
              rows = listOf(
                A2uiComparisonRow("Rent", "$2,250/mo", "$2,400/mo"),
                A2uiComparisonRow("Parking", "Included", "Included"),
                A2uiComparisonRow("Pet fee", "$35/mo", "$50/mo"),
              ),
              citations = listOf(1, 2),
              actions = listOf(
                A2uiAction.CompareDocuments(prevId, latestId, label = "Compare versions"),
              ),
            ),
          ),
          citations = listOf(
            Citation(1, prevId, "Lease_2025.pdf", pageNumber = 1, excerpt = "$2,250"),
            Citation(2, latestId, "Lease_2026.pdf", pageNumber = 1, excerpt = "$2,400"),
          ),
          isGrounded = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
        SearchSheetContent(
          uiState = state,
          onQueryChange = {},
          onSubmitQuery = {},
          onClearQuery = {},
          onClearScope = {},
          onSelectSuggestion = {},
          onAskOnDevice = {},
          onOpenDocument = {},
          onDone = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun search_sheet_ask_version_comparison() {
    val prevId = DocumentId("Documents/Lease_2025.pdf")
    val latestId = DocumentId("Documents/Lease_2026.pdf")
    val state = SearchUiState(
      query = "Compare my 2025 and 2026 leases",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Rent increased by $150/mo between your 2025 and 2026 lease versions.",
          citations = emptyList(),
          isGrounded = true,
        ),
        comparisonState = SearchComparisonUiState(
          comparison = DocumentComparison(
            previousDocumentId = prevId,
            latestDocumentId = latestId,
            summary = "Monthly rent rose from $2,250 to $2,400 and the pet fee increased by $15.",
            keyChanges = listOf(
              "Rent: $2,250/mo -> $2,400/mo",
              "Pet fee: $35/mo -> $50/mo",
              "Security deposit unchanged at $2,400",
            ),
            citations = listOf(
              Citation(1, prevId, "Lease_2025.pdf", pageNumber = 1, excerpt = "$2,250"),
              Citation(2, latestId, "Lease_2026.pdf", pageNumber = 1, excerpt = "$2,400"),
            ),
          ),
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
        SearchSheetContent(
          uiState = state,
          onQueryChange = {},
          onSubmitQuery = {},
          onClearQuery = {},
          onClearScope = {},
          onSelectSuggestion = {},
          onAskOnDevice = {},
          onOpenDocument = {},
          onDone = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
