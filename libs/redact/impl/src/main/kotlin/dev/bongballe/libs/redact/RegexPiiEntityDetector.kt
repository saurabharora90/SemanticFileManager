package dev.bongballe.libs.redact

import dev.bongballe.libs.model.DocumentPage

internal class RegexPiiEntityDetector : PiiEntityDetector {

  override suspend fun detect(page: DocumentPage): List<RedactionRegion> {
    if (page.textBoxes.isEmpty()) return emptyList()
    val regions = mutableListOf<RedactionRegion>()

    for (box in page.textBoxes) {
      val matches = detectAllPii(box.text)
      for ((kind, matchedText) in matches) {
        regions.add(
          RedactionRegion(
            pageNumber = page.pageNumber,
            bounds = box.bounds,
            kind = kind,
            matchedText = matchedText,
          ),
        )
      }
    }
    return regions
  }

  internal fun detectAllPii(text: String): List<Pair<PiiKind, String>> =
    detectAllPiiSpans(text).map { it.kind to it.matchedText }

  internal fun detectAllPiiSpans(text: String): List<DetectedEntitySpan> {
    val results = mutableListOf<DetectedEntitySpan>()
    val matchedSpans = mutableListOf<IntRange>()

    fun record(kind: PiiKind, match: MatchResult) {
      val range = match.range
      if (matchedSpans.none { it.first <= range.last && range.first <= it.last }) {
        matchedSpans.add(range)
        results.add(
          DetectedEntitySpan(
            kind = kind,
            matchedText = match.value,
            startOffset = range.first,
            endOffset = range.last + 1,
            confidence = 1.0f,
          ),
        )
      }
    }

    SSN_REGEX.findAll(text).forEach { record(PiiKind.SSN, it) }

    for (candidate in CREDIT_CARD_REGEX.findAll(text)) {
      val digits = candidate.value.filter(Char::isDigit)
      if (digits.length in 13..19 && passesLuhn(digits)) {
        record(PiiKind.CREDIT_CARD, candidate)
      }
    }

    EMAIL_REGEX.findAll(text).forEach { record(PiiKind.EMAIL, it) }

    IBAN_REGEX.findAll(text).forEach { match ->
      val compact = match.value.filter(Char::isLetterOrDigit)
      if (compact.length in 15..34 && compact.count(Char::isDigit) >= 4) {
        record(PiiKind.ACCOUNT_OR_ROUTING, match)
      }
    }

    ACCOUNT_REGEX.findAll(text).forEach { match ->
      val label = match.groupValues[1].lowercase().replace(WHITESPACE_REGEX, " ")
      val idToken = match.groupValues[2].trim()
      if (isValidFinancialIdentifier(label, idToken)) {
        record(PiiKind.ACCOUNT_OR_ROUTING, match)
      }
    }

    NATIONAL_ID_REGEX.findAll(text).forEach { match ->
      val idToken = match.groupValues[1].trim()
      val compact = idToken.filter(Char::isLetterOrDigit)
      if (compact.length >= 6 && compact.count(Char::isDigit) >= 3) {
        record(PiiKind.NATIONAL_ID, match)
      }
    }

    PHONE_REGEX.findAll(text).forEach { record(PiiKind.PHONE, it) }

    INTL_PHONE_REGEX.findAll(text).forEach { match ->
      val digits = match.value.count(Char::isDigit)
      if (digits in 8..15) {
        record(PiiKind.PHONE, match)
      }
    }

    LABELED_PHONE_REGEX.findAll(text).forEach { match ->
      val candidate = match.groupValues[1].trim()
      val digits = candidate.count(Char::isDigit)
      if (digits in 8..15 && !ISO_DATE_REGEX.matches(candidate)) {
        record(PiiKind.PHONE, match)
      }
    }

    return results
  }

  private fun isValidFinancialIdentifier(label: String, idToken: String): Boolean {
    val compact = idToken.filter(Char::isLetterOrDigit).uppercase()
    return when (label) {
      "swift", "bic" -> SWIFT_BIC_REGEX.matches(compact)
      "ifsc" -> IFSC_REGEX.matches(compact)
      "sort code", "bsb" -> compact.length == 6 && compact.all(Char::isDigit)
      "transit" -> compact.length == 5 && compact.all(Char::isDigit)
      else -> {
        val digitCount = idToken.count(Char::isDigit)
        val nonSpaceCount = idToken.count { !it.isWhitespace() && it != '-' }
        digitCount >= 6 && nonSpaceCount > 0 && digitCount * 2 >= nonSpaceCount
      }
    }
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
    val WHITESPACE_REGEX = Regex("\\s+")
    val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    val SSN_REGEX = Regex("\\b(?!000|666|9\\d\\d)\\d{3}[-\\s](?!00)\\d{2}[-\\s](?!0000)\\d{4}\\b")
    val CREDIT_CARD_REGEX = Regex("\\b(?:\\d[ -]*?){13,19}\\b")
    val EMAIL_REGEX = Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")
    val PHONE_REGEX = Regex("(?<!\\d)(?:\\+?1[-.\\s]?)?(?:\\(\\d{3}\\)|\\d{3})[-.\\s]\\d{3}[-.\\s]\\d{4}(?!\\d)")
    val INTL_PHONE_REGEX = Regex("(?<!\\w)\\+[1-9]\\d{0,2}(?:[\\s.-]?\\(?\\d{1,4}\\)?){2,5}(?!\\d)")
    val LABELED_PHONE_REGEX = Regex(
      "(?i)\\b(?:tel|telephone|phone|mobile|mob|cell|fax|whatsapp)\\b\\.?\\s*:?\\s*" +
        "(\\+?(?:\\(?\\d{1,5}\\)?[\\s.-]?){2,5}\\d{2,5})\\b",
    )
    val IBAN_REGEX = Regex("\\b[A-Z]{2}\\d{2}(?:[\\s-]?[A-Z0-9]{4}){2,7}(?:[\\s-]?[A-Z0-9]{1,4})?\\b")
    val ACCOUNT_REGEX = Regex(
      "(?i)\\b(account|acct|routing|aba|iban|swift|bic|ifsc|sort\\s+code|bsb|transit)" +
        "\\s*(?:(?:no\\.?|number|#)\\s*)?:?\\s*" +
        "([A-Z0-9][A-Z0-9-]{4,21}|\\d{2}[\\s-]\\d{2}[\\s-]\\d{2}|\\d{3}[\\s-]\\d{3})\\b",
    )
    val NATIONAL_ID_REGEX = Regex(
      "(?i)\\b(?:passport|national\\s+id|aadhaar|aadhar|pan|nin|nino|sin|bsn|tax\\s+id|tin)" +
        "\\s*(?:(?:no\\.?|number|#)\\s*)?:?\\s*" +
        "([A-Z]{2}[\\s-]\\d{2}[\\s-]\\d{2}[\\s-]\\d{2}[\\s-][A-Z]|" +
        "\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}|" +
        "\\d{3}[\\s-]\\d{3}[\\s-]\\d{3}|" +
        "[A-Z0-9][A-Z0-9-]{4,18}[A-Z0-9])\\b",
    )
    val SWIFT_BIC_REGEX = Regex("^[A-Z]{6}[A-Z0-9]{2}(?:[A-Z0-9]{3})?$")
    val IFSC_REGEX = Regex("^[A-Z]{4}0[A-Z0-9]{6}$")
  }
}
