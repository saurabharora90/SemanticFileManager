package dev.bongballe.features.search

import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.Citation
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
}
