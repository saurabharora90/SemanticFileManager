package dev.bongballe.libs.redact

import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * Offline PII entity detector that maps sensitive spans onto OCR [DocumentPage.textBoxes].
 * Structured IDs (SSN, Luhn cards, routing/account numbers, email, phone) are detected via
 * [RegexPiiEntityDetector]; unstructured entities (addresses, names) can be layered via Android's
 * on-device `TextClassifier` behind this interface.
 */
interface PiiEntityDetector {
  fun detect(page: DocumentPage): List<RedactionRegion>
}

@ContributesBinding(AppScope::class)
@Inject
internal class CompositePiiEntityDetector(
  private val regexDetector: RegexPiiEntityDetector,
  private val systemEntityClassifier: SystemEntityClassifier,
) : PiiEntityDetector {

  override fun detect(page: DocumentPage): List<RedactionRegion> {
    if (page.textBoxes.isEmpty()) return emptyList()
    val regions = mutableListOf<RedactionRegion>()

    for (box in page.textBoxes) {
      val regexMatch = regexDetector.detectFirstPii(box.text)
      if (regexMatch != null) {
        regions.add(
          RedactionRegion(
            pageNumber = page.pageNumber,
            bounds = box.bounds,
            kind = regexMatch.first,
            matchedText = regexMatch.second,
          ),
        )
      } else {
        val systemMatch = systemEntityClassifier.classify(box.text).maxByOrNull { it.confidence }
        if (systemMatch != null && systemMatch.confidence >= AndroidTextEntityClassifier.MIN_CONFIDENCE) {
          regions.add(
            RedactionRegion(
              pageNumber = page.pageNumber,
              bounds = box.bounds,
              kind = systemMatch.kind,
              matchedText = systemMatch.matchedText,
            ),
          )
        }
      }
    }
    return regions
  }
}

@Inject
internal class RegexPiiEntityDetector : PiiEntityDetector {

  override fun detect(page: DocumentPage): List<RedactionRegion> {
    if (page.textBoxes.isEmpty()) return emptyList()
    val regions = mutableListOf<RedactionRegion>()

    for (box in page.textBoxes) {
      val match = detectFirstPii(box.text) ?: continue
      regions.add(
        RedactionRegion(
          pageNumber = page.pageNumber,
          bounds = box.bounds,
          kind = match.first,
          matchedText = match.second,
        ),
      )
    }
    return regions
  }

  internal fun detectFirstPii(text: String): Pair<PiiKind, String>? {
    SSN_REGEX.find(text)?.let { return PiiKind.SSN to it.value }

    for (candidate in CREDIT_CARD_REGEX.findAll(text)) {
      val digits = candidate.value.filter(Char::isDigit)
      if (digits.length in 13..19 && passesLuhn(digits)) {
        return PiiKind.CREDIT_CARD to candidate.value
      }
    }

    EMAIL_REGEX.find(text)?.let { return PiiKind.EMAIL to it.value }
    ACCOUNT_REGEX.find(text)?.let { return PiiKind.ACCOUNT_OR_ROUTING to it.value }
    PHONE_REGEX.find(text)?.let { return PiiKind.PHONE to it.value }

    return null
  }

  internal fun passesLuhn(digits: String): Boolean {
    var sum = 0
    var doubleNext = false
    for (i in digits.length - 1 downTo 0) {
      var d = digits[i] - '0'
      if (d !in 0..9) return false
      if (doubleNext) {
        d *= 2
        if (d > 9) d -= 9
      }
      sum += d
      doubleNext = !doubleNext
    }
    return sum % 10 == 0
  }

  private companion object {
    val SSN_REGEX = Regex("\\b(?!000|666|9\\d\\d)\\d{3}[-\\s](?!00)\\d{2}[-\\s](?!0000)\\d{4}\\b")
    val CREDIT_CARD_REGEX = Regex("\\b(?:\\d[ -]*?){13,19}\\b")
    val EMAIL_REGEX = Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")
    val PHONE_REGEX = Regex("(?<!\\d)(?:\\+?1[-.\\s]?)?(?:\\(\\d{3}\\)|\\d{3})[-.\\s]\\d{3}[-.\\s]\\d{4}(?!\\d)")
    val ACCOUNT_REGEX = Regex(
      "(?i)\\b(?:account|acct|routing|aba|iban)\\s*(?:(?:no\\.?|number|#)\\s*)?:?\\s*[A-Z0-9-]{8,22}\\b",
    )
  }
}
