package dev.bongballe.features.search

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.Citation
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class SearchUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun zeroQuery_showsSuggestionsWithOcrBadgeAndDispatchesSelection() {
    var selected: String? = null
    val state = SearchUiState(
      discovery = SearchDiscoverySnapshot(
        searchableDocumentCount = 14,
        searchableImageCount = 6,
        suggestions = listOf(
          SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
          SearchSuggestion("password", SearchSuggestionSource.OCR_IMAGE),
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = state,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = { selected = it },
        onAskOnDevice = {},
        onOpenDocument = {},
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Try searching inside your files").assertIsDisplayed()
    composeTestRule.onNodeWithText("OCR").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "Searches inside 14 PDFs & docs and 6 screenshots on-device. Nothing leaves your phone.",
    ).assertIsDisplayed()

    composeTestRule.onNodeWithText("password").performClick()
    assertThat(selected).isEqualTo("password")
  }

  @Test
  fun resultsAndAsk_dispatchesAskAndCitationAndDocumentClicks() {
    val pdfId = DocumentId("Documents/espresso-manual.pdf")
    val imgId = DocumentId("Screenshots/espresso-receipt.jpg")
    val txtId = DocumentId("Downloads/espresso-notes.txt")
    var openedDoc: DocumentId? = null
    var askClicked = false

    val state = SearchUiState(
      query = "espresso",
      llmAvailability = LlmAvailability.Ready("gemini-nano"),
      contentHits = listOf(
        SearchResultItemUiModel(
          documentId = pdfId,
          displayName = "espresso-manual.pdf",
          documentType = DocumentType.PDF,
          sourceLabel = "Documents",
          pageNumber = 4,
          snippet = "24-month limited warranty covers boiler.",
          isContentMatch = true,
          sizeBytes = 3_200L,
        ),
        SearchResultItemUiModel(
          documentId = imgId,
          displayName = "espresso-receipt.jpg",
          documentType = DocumentType.IMAGE,
          sourceLabel = "Screenshots",
          pageNumber = 1,
          snippet = "Receipt espresso order 489.",
          isContentMatch = true,
          sizeBytes = 620L,
        ),
      ),
      instantHits = listOf(
        SearchResultItemUiModel(
          documentId = txtId,
          displayName = "espresso-notes.txt",
          documentType = DocumentType.TEXT,
          sourceLabel = "Downloads",
          pageNumber = null,
          snippet = null,
          isContentMatch = false,
          sizeBytes = 512L,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = state,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = {},
        onAskOnDevice = { askClicked = true },
        onOpenDocument = { openedDoc = it },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Page 4").assertIsDisplayed()
    composeTestRule.onNodeWithText("OCR").assertIsDisplayed()
    composeTestRule.onNodeWithText("Filename matches").assertIsDisplayed()

    composeTestRule.onNodeWithText("Ask on-device AI").performClick()
    assertThat(askClicked).isTrue()

    composeTestRule.onNodeWithText("espresso-receipt.jpg").performClick()
    assertThat(openedDoc).isEqualTo(imgId)
  }

  @Test
  fun askAnswerAndScopeAndNoMatches_interactionsWork() {
    val leaseId = DocumentId("Documents/Lease_2027_Renewal.pdf")
    var openedDoc: DocumentId? = null
    var scopeCleared = false
    var queryCleared = false

    val stateWithAnswer = SearchUiState(
      query = "When does lease renew?",
      scopedDossierId = "d1",
      scopedDossierName = "Apartment Lease",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Your lease renewal signature is due Nov 15.",
          citations = listOf(
            Citation(1, leaseId, "Lease_2027_Renewal.pdf", pageNumber = 2, excerpt = "Nov 15"),
          ),
          isGrounded = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = stateWithAnswer,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = { queryCleared = true },
        onClearScope = { scopeCleared = true },
        onSelectSuggestion = {},
        onAskOnDevice = {},
        onOpenDocument = { openedDoc = it },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("In: Apartment Lease").performClick()
    assertThat(scopeCleared).isTrue()

    composeTestRule.onNodeWithContentDescription("Clear search").performClick()
    assertThat(queryCleared).isTrue()

    composeTestRule.onNodeWithText("Lease_2027_Renewal.pdf · p.2").performClick()
    assertThat(openedDoc).isEqualTo(leaseId)
  }

  @Test
  fun emptyResults_showsNoMatchesCard() {
    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = SearchUiState(query = "nonexistent"),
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

    composeTestRule.onNodeWithText("No matches found").assertIsDisplayed()
  }
}
