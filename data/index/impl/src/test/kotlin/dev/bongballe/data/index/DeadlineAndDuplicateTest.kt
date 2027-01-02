package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import org.junit.Test

class DeadlineAndDuplicateTest {

  private val deadlineExtractor = DeadlineExtractor()
  private val duplicateDetector = DuplicateDetector()

  @Test
  fun deadlineExtractor_preservesAbbreviatedMonthsAndDecimalAmounts() {
    val page = DocumentPage(
      pageNumber = 1,
      text = "Amount due is $84.20 by Jan. 15, 2027. Date of birth: 1991-04-12.",
    )
    val deadlines = deadlineExtractor.extract(
      documentId = DocumentId("Documents/electric.pdf"),
      displayName = "electric.pdf",
      pages = listOf(page),
      nowEpochMillis = 1_000L,
    )

    assertThat(deadlines).hasSize(1)
    assertThat(deadlines[0].dueDateIso).isEqualTo("2027-01-15")
    assertThat(deadlines[0].contextSnippet).contains("$84.20")
    assertThat(deadlines[0].contextSnippet).contains("Jan. 15, 2027")
  }

  @Test
  fun duplicateDetector_keepsFixedAmountRecurringMonthlyBillsSeparate() {
    val vec = VectorMath.l2Normalize(FloatArray(256) { if (it == 0) 1f else 0f })
    val janBill = IndexedDocument(
      metadata = meta("Documents/rent-jan.pdf", sha256 = "sha_jan"),
      documentVector = vec,
      extractedNumbers = DuplicateDetector.extractDistinctiveNumbers("Rent due $2,450.00 for January 1, 2026"),
    )
    val febBill = IndexedDocument(
      metadata = meta("Documents/rent-feb.pdf", sha256 = "sha_feb"),
      documentVector = vec,
      extractedNumbers = DuplicateDetector.extractDistinctiveNumbers("Rent due $2,450.00 for February 1, 2026"),
    )

    assertThat(duplicateDetector.detect(listOf(janBill, febBill))).isEmpty()
    assertThat(DuplicateDetector.numbersAndMonthsMatch(emptySet(), emptySet())).isFalse()
  }

  @Test
  fun duplicateDetector_requiresContentSimilarityForVersionChains() {
    val vecA = VectorMath.l2Normalize(FloatArray(256) { if (it == 0) 1f else 0f })
    val vecB = VectorMath.l2Normalize(FloatArray(256) { if (it == 1) 1f else 0f })
    val receipt1 = IndexedDocument(
      metadata = meta("Documents/receipt.pdf", sha256 = "sha_1"),
      documentVector = vecA,
    )
    val unrelatedReceipt = IndexedDocument(
      metadata = meta("Download/receipt (1).pdf", sha256 = "sha_2"),
      documentVector = vecB,
    )
    assertThat(duplicateDetector.detect(listOf(receipt1, unrelatedReceipt))).isEmpty()

    val similarReceipt = IndexedDocument(
      metadata = meta("Download/receipt (1).pdf", sha256 = "sha_3", modified = 2_000L),
      documentVector = vecA,
    )
    val groups = duplicateDetector.detect(listOf(receipt1, similarReceipt))
    assertThat(groups).hasSize(1)
    assertThat(groups[0].kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups[0].suggestedKeepId).isEqualTo(similarReceipt.metadata.id)
  }

  @Test
  fun deadlineExtractor_supportsInternationalDatesLocalesAndClauseScoping() {
    val germanExtractor = DeadlineExtractor(localeProvider = { java.util.Locale.GERMANY })
    val germanPage = DocumentPage(
      pageNumber = 1,
      text = "Zahlung fällig bis 15. März 2027. Der Vertrag beginnt am 01.02.2026 und endet am 31.07.2027.",
    )
    val germanDates = germanExtractor.extract(
      documentId = DocumentId("Documents/vertrag.pdf"),
      displayName = "vertrag.pdf",
      pages = listOf(germanPage),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(germanDates).containsExactly("2027-03-15", "2027-07-31")

    val ukExtractor = DeadlineExtractor(localeProvider = { java.util.Locale.UK })
    val ukPage = DocumentPage(1, "Renewal due 03/08/2027. Invoice date 01/02/2027.")
    val ukDates = ukExtractor.extract(
      documentId = DocumentId("Documents/uk_policy.pdf"),
      displayName = "uk_policy.pdf",
      pages = listOf(ukPage),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(ukDates).containsExactly("2027-08-03")

    val usExtractor = DeadlineExtractor(localeProvider = { java.util.Locale.US })
    val usDates = usExtractor.extract(
      documentId = DocumentId("Documents/us_policy.pdf"),
      displayName = "us_policy.pdf",
      pages = listOf(DocumentPage(1, "Renewal due 03/08/2027.")),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(usDates).containsExactly("2027-03-08")

    val frenchExtractor = DeadlineExtractor(localeProvider = { java.util.Locale.FRANCE })
    val frDates = frenchExtractor.extract(
      documentId = DocumentId("Documents/fr_notice.pdf"),
      displayName = "fr_notice.pdf",
      pages = listOf(DocumentPage(1, "Échéance le 15 février 2027. Valable jusqu'au mars 2028.")),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(frDates).containsExactly("2027-02-15", "2028-03-31")

    // Sentence boundaries must still split after years and currency amounts.
    val splitAfterYear = usExtractor.extract(
      documentId = DocumentId("Documents/policy_split.pdf"),
      displayName = "policy_split.pdf",
      pages = listOf(
        DocumentPage(1, "Policy issued Jan 1, 2026. Payment due 2027-04-01. Rent is $2,400. Lease ends 2027-06-30."),
      ),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(splitAfterYear).containsExactly("2027-04-01", "2027-06-30")
  }

  @Test
  fun duplicateDetector_chainsTextlessFilesOnlyWithinSameParentFolder() {
    val sameA = IndexedDocument(meta("Projects/report.pdf", sha256 = "a", modified = 1_000L), documentVector = null)
    val sameB = IndexedDocument(meta("Projects/report (1).pdf", sha256 = "b", modified = 2_000L), documentVector = null)
    val otherFolder =
      IndexedDocument(meta("Archive/report (2).pdf", sha256 = "c", modified = 3_000L), documentVector = null)

    val groups = duplicateDetector.detect(listOf(sameA, sameB, otherFolder))
    assertThat(groups).hasSize(1)
    assertThat(groups[0].kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups[0].members.map { it.id.relativePath })
      .containsExactly("Projects/report.pdf", "Projects/report (1).pdf")
    assertThat(groups[0].suggestedKeepId).isEqualTo(sameB.metadata.id)
  }

  @Test
  fun duplicateDetector_mergesExactImagePairsWithMatchingDHashIntoOneNearGroup() {
    val pairA1 = IndexedDocument(
      metadata = imageMeta(
        relativePath = "WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg",
        sha256 = "sha_1000kb",
        sizeBytes = 1_000_000L,
        dHash = 0b1010_1100L,
        widthPx = 1280,
        heightPx = 960,
      ),
      documentVector = null,
    )
    val pairA2 = IndexedDocument(
      metadata = imageMeta(
        relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg",
        sha256 = "sha_1000kb",
        sizeBytes = 1_000_000L,
        dHash = 0b1010_1100L,
        widthPx = 1280,
        heightPx = 960,
      ),
      documentVector = null,
    )
    val pairB1 = IndexedDocument(
      metadata = imageMeta(
        relativePath = "WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0002.jpg",
        sha256 = "sha_982kb",
        sizeBytes = 982_000L,
        dHash = 0b1010_1110L, // hamming distance 1
        widthPx = 1280,
        heightPx = 960,
      ),
      documentVector = null,
    )
    val pairB2 = IndexedDocument(
      metadata = imageMeta(
        relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0002.jpg",
        sha256 = "sha_982kb",
        sizeBytes = 982_000L,
        dHash = 0b1010_1110L,
        widthPx = 1280,
        heightPx = 960,
      ),
      documentVector = null,
    )

    val groups = duplicateDetector.detect(listOf(pairA1, pairA2, pairB1, pairB2))
    assertThat(groups).hasSize(1)
    assertThat(groups.single().kind).isEqualTo(DuplicateKind.NEAR)
    assertThat(groups.single().members.map { it.id.relativePath }).containsExactly(
      pairA1.metadata.id.relativePath,
      pairA2.metadata.id.relativePath,
      pairB1.metadata.id.relativePath,
      pairB2.metadata.id.relativePath,
    )
    assertThat(groups.single().suggestedKeepId).isEqualTo(pairA1.metadata.id)
  }

  @Test
  fun duplicateDetector_mergesExactPairWithSingleNearMatchAndKeepsStandaloneExactPair() {
    val pairA1 = IndexedDocument(
      metadata = imageMeta("DCIM/photo1.jpg", "sha_a", 2_000_000L, dHash = 0xFF00L, widthPx = 2000, heightPx = 1500),
      documentVector = null,
    )
    val pairA2 = IndexedDocument(
      metadata = imageMeta("Download/photo1.jpg", "sha_a", 2_000_000L, dHash = null, widthPx = 2000, heightPx = 1500),
      documentVector = null,
    )
    val reencoded = IndexedDocument(
      metadata = imageMeta(
        "Pictures/photo1_wa.jpg",
        "sha_b",
        500_000L,
        dHash = 0xFF01L,
        widthPx = 1000,
        heightPx = 750,
      ),
      documentVector = null,
    )
    val soloExact1 = IndexedDocument(
      metadata = imageMeta("DCIM/unique.jpg", "sha_u", 800_000L, dHash = 0x0000_0000_FFFF_FFFFL, 1000, 1000),
      documentVector = null,
    )
    val soloExact2 = IndexedDocument(
      metadata = imageMeta("Download/unique.jpg", "sha_u", 800_000L, dHash = 0x0000_0000_FFFF_FFFFL, 1000, 1000),
      documentVector = null,
    )

    val groups = duplicateDetector.detect(listOf(pairA1, pairA2, reencoded, soloExact1, soloExact2))
    assertThat(groups).hasSize(2)
    val nearGroup = groups.single { it.kind == DuplicateKind.NEAR }
    assertThat(nearGroup.members.map { it.id.relativePath })
      .containsExactly("DCIM/photo1.jpg", "Download/photo1.jpg", "Pictures/photo1_wa.jpg")
    assertThat(nearGroup.suggestedKeepId).isEqualTo(pairA1.metadata.id)

    val exactGroup = groups.single { it.kind == DuplicateKind.EXACT }
    assertThat(exactGroup.members.map { it.id.relativePath })
      .containsExactly("DCIM/unique.jpg", "Download/unique.jpg")
  }

  @Test
  fun duplicateDetector_mergesExactDocumentPairWithNewerVersionChainCopy() {
    val vec = VectorMath.l2Normalize(FloatArray(256) { if (it == 0) 1f else 0f })
    val exact1 =
      IndexedDocument(meta("Documents/lease.pdf", sha256 = "sha_v1", modified = 1_000L), documentVector = vec)
    val exact2 = IndexedDocument(meta("Download/lease.pdf", sha256 = "sha_v1", modified = 1_000L), documentVector = vec)
    val newerVersion = IndexedDocument(
      meta("Documents/lease_final.pdf", sha256 = "sha_v2", modified = 2_000L),
      documentVector = vec,
    )

    val groups = duplicateDetector.detect(listOf(exact1, exact2, newerVersion))
    assertThat(groups).hasSize(1)
    assertThat(groups.single().kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups.single().members.map { it.id.relativePath })
      .containsExactly("Documents/lease.pdf", "Download/lease.pdf", "Documents/lease_final.pdf")
    assertThat(groups.single().suggestedKeepId).isEqualTo(newerVersion.metadata.id)
  }

  @Test
  fun duplicateDetector_doesNotMergeUnrelatedImagesIntoVersionChain() {
    val exact1 = IndexedDocument(
      metadata = imageMeta("DCIM/photo.jpg", "sha_p1", 1_500_000L, dHash = 0x0000L, widthPx = 1200, heightPx = 900),
      documentVector = null,
    )
    val exact2 = IndexedDocument(
      metadata = imageMeta(
        "Download/photo.jpg",
        "sha_p1",
        1_500_000L,
        dHash = 0x0000L,
        widthPx = 1200,
        heightPx = 900,
      ),
      documentVector = null,
    )
    val unrelated = IndexedDocument(
      metadata = imageMeta(
        "DCIM/photo (1).jpg",
        "sha_p2",
        1_600_000L,
        dHash = 0x0000_FFFF_FFFF_0000L,
        widthPx = 1200,
        heightPx = 900,
        modified = 2_000L,
      ),
      documentVector = null,
    )

    val groups = duplicateDetector.detect(listOf(exact1, exact2, unrelated))
    assertThat(groups).hasSize(1)
    assertThat(groups.single().kind).isEqualTo(DuplicateKind.EXACT)
    assertThat(groups.single().members.map { it.id.relativePath })
      .containsExactly("DCIM/photo.jpg", "Download/photo.jpg")
  }

  @Test
  fun duplicateDetector_chainsTextlessExactPairWithVersionInAnyMemberFolder() {
    val exactDocs = IndexedDocument(meta("Documents/lease.pdf", sha256 = "sha_l1", modified = 1_000L), null)
    val exactDownload = IndexedDocument(meta("Download/lease.pdf", sha256 = "sha_l1", modified = 1_000L), null)
    val newerDownload = IndexedDocument(
      meta("Download/lease_final.pdf", sha256 = "sha_l2", modified = 2_000L),
      documentVector = null,
    )
    val unrelatedArchive = IndexedDocument(
      meta("Archive/lease (2).pdf", sha256 = "sha_l3", modified = 3_000L),
      documentVector = null,
    )

    val groups = duplicateDetector.detect(listOf(exactDocs, exactDownload, newerDownload, unrelatedArchive))
    assertThat(groups).hasSize(1)
    assertThat(groups.single().kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups.single().members.map { it.id.relativePath })
      .containsExactly("Documents/lease.pdf", "Download/lease.pdf", "Download/lease_final.pdf")
    assertThat(groups.single().suggestedKeepId).isEqualTo(newerDownload.metadata.id)
  }

  @Test
  fun deadlineExtractor_rejectsPastDatesAndAcceptsTodayAndFuture() {
    val today = java.time.LocalDate.of(2026, 12, 30)
    val nowMillis = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    val extractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.US },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )
    val page = DocumentPage(
      pageNumber = 1,
      text = "Old invoice payment due 2024-05-10.\n" +
        "Yesterday bill payment due 2026-12-29.\n" +
        "Current bill payment due 2026-12-30.\n" +
        "Next bill payment due 2027-01-15.",
    )
    val deadlines = extractor.extract(
      documentId = DocumentId("Documents/bills.txt"),
      displayName = "bills.txt",
      pages = listOf(page),
      nowEpochMillis = nowMillis,
    )

    assertThat(deadlines.map { it.dueDateIso }).containsExactly("2026-12-30", "2027-01-15").inOrder()
  }

  @Test
  fun deadlineExtractor_buildsContextualTitlesAndEnrichesSnippetsWithoutOpaqueFilenames() {
    val today = java.time.LocalDate.of(2026, 10, 1)
    val nowMillis = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    val usExtractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.US },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )

    val electric = usExtractor.extract(
      documentId = DocumentId("DCIM/IMG_20261001_123456.jpg"),
      displayName = "IMG_20261001_123456.jpg",
      pages = listOf(
        DocumentPage(
          1,
          "PACIFIC POWER & LIGHT - MONTHLY ELECTRIC STATEMENT\n" +
            "Statement Date: September 15, 2026\n" +
            "Amount Due: \$84.20\n" +
            "Payment due 10/15/2026.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(electric.title).isEqualTo("Pacific Power & Light · Payment due")
    assertThat(electric.contextSnippet).isEqualTo("Amount Due: \$84.20 · Payment due 10/15/2026.")
    assertThat(electric.title).doesNotContain("IMG_")

    val dental = usExtractor.extract(
      documentId = DocumentId("Download/dental-appointment-confirmation.txt"),
      displayName = "dental-appointment-confirmation.txt",
      pages = listOf(
        DocumentPage(
          1,
          "PEARL DISTRICT DENTAL CLINIC\n" +
            "Patient: Jordan Rivera\n" +
            "Routine cleaning and X-ray appointment January 18, 2027 at 9:30 AM.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(dental.title).isEqualTo("Routine cleaning and X-ray appointment")
    assertThat(dental.contextSnippet).startsWith("Pearl District Dental Clinic · Routine cleaning")

    val passport = usExtractor.extract(
      documentId = DocumentId("Documents/passport-renewal-notice.txt"),
      displayName = "passport-renewal-notice.txt",
      pages = listOf(
        DocumentPage(
          1,
          "U.S. PASSPORT INFORMATION SUMMARY\n" +
            "Issue Date: August 10, 2017\n" +
            "Passport expires August 9, 2027.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(passport.title).isEqualTo("Passport expires")
    assertThat(passport.contextSnippet).isEqualTo("Passport expires August 9, 2027.")

    val dmv = usExtractor.extract(
      documentId = DocumentId("Documents/dmv-vehicle-registration.txt"),
      displayName = "dmv-vehicle-registration.txt",
      pages = listOf(
        DocumentPage(
          1,
          "OREGON DMV VEHICLE REGISTRATION\n" +
            "Vehicle: 2023 Honda Civic EX\n" +
            "Registration expires March 31, 2027.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(dmv.title).isEqualTo("Oregon DMV Vehicle Registration expires")
    assertThat(dmv.contextSnippet).isEqualTo("Vehicle: 2023 Honda Civic EX · Registration expires March 31, 2027.")

    val hotel = usExtractor.extract(
      documentId = DocumentId("Download/hotel-reservation-kyoto.txt"),
      displayName = "hotel-reservation-kyoto.txt",
      pages = listOf(
        DocumentPage(
          1,
          "HOTEL RESERVATION CONFIRMATION\n" +
            "Confirmation #: KYO-992814\n" +
            "Free cancellation valid until March 28, 2027.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(hotel.title).isEqualTo("Hotel Reservation Confirmation · Free cancellation ends")
    assertThat(hotel.contextSnippet).contains("Confirmation #: KYO-992814")

    val withHint = usExtractor.extract(
      documentId = DocumentId("Documents/scan_01.pdf"),
      displayName = "scan_01.pdf",
      pages = listOf(DocumentPage(2, "Payment due 2027-02-01.")),
      nowEpochMillis = nowMillis,
      documentSubjectHint = "City Water Utility",
    ).single()
    assertThat(withHint.title).isEqualTo("City Water Utility · Payment due")

    val opaqueOnly = usExtractor.extract(
      documentId = DocumentId("DCIM/IMG_20261001.jpg"),
      displayName = "IMG_20261001.jpg",
      pages = listOf(DocumentPage(1, "9:41\n5G 87%\nPayment due 2027-02-01.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(opaqueOnly.title).isEqualTo("Payment due")
    assertThat(opaqueOnly.title).doesNotContain("IMG_")
    assertThat(opaqueOnly.contextSnippet).isEqualTo("Payment due 2027-02-01.")
  }

  @Test
  fun deadlineExtractor_guardsFalsePositivesAndCentersLongSnippets() {
    val today = java.time.LocalDate.of(2026, 10, 1)
    val nowMillis = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    val extractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.US },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )

    val falsePositives = extractor.extract(
      documentId = DocumentId("Documents/memo.txt"),
      displayName = "memo.txt",
      pages = listOf(
        DocumentPage(
          1,
          "Due to recent policy changes announced on 2027-03-15, office hours are updated.\n" +
            "2027-01-15 issued date before renewal.",
        ),
      ),
      nowEpochMillis = nowMillis,
    )
    assertThat(falsePositives).isEmpty()

    val longPrefix = "This comprehensive annual coverage summary describes standard terms and conditions " +
      "including liability limits, deductible structures, multi-vehicle discounts, and claim procedures "
    val longSuffix = " at the address listed in your policy declaration booklet for all covered drivers " +
      "unless canceled in writing prior to the effective date shown in your online portal account."
    val longPage = DocumentPage(1, "${longPrefix}renewal due 2027-04-20$longSuffix")
    val longDeadline = extractor.extract(
      documentId = DocumentId("Documents/policy_long.txt"),
      displayName = "policy_long.txt",
      pages = listOf(longPage),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(longDeadline.contextSnippet.length).isAtMost(180)
    assertThat(longDeadline.contextSnippet).contains("2027-04-20")
    assertThat(longDeadline.contextSnippet).startsWith("…")
    assertThat(longDeadline.contextSnippet).endsWith("…")
  }

  @Test
  fun deadlineExtractor_handlesNoiseShortenedHeadersSpaceAfterDateTokensAndAcronyms() {
    val today = java.time.LocalDate.of(2026, 10, 1)
    val nowMillis = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    val usExtractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.US },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )
    val deExtractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.GERMANY },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )
    val frExtractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.FRANCE },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )

    val shortenedHeader = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_001.pdf"),
      displayName = "IMG_001.pdf",
      pages = listOf(
        DocumentPage(1, "PACIFIC POWER & LIGHT - MONTHLY ELECTRIC BILL STATEMENT\nPayment due 2027-02-01."),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(shortenedHeader.title).isEqualTo("Pacific Power & Light · Payment due")
    assertThat(shortenedHeader.contextSnippet).isEqualTo("Payment due 2027-02-01.")

    val markdownHeading = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_002.pdf"),
      displayName = "IMG_002.pdf",
      pages = listOf(DocumentPage(1, "# Apartment Lease\nPayment due 2027-02-01.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(markdownHeading.contextSnippet).isEqualTo("Payment due 2027-02-01.")

    val pageAndUrl = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_003.pdf"),
      displayName = "IMG_003.pdf",
      pages = listOf(DocumentPage(1, "Page 1 of 3\nhttps://example.com\nPayment due 2027-02-01.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(pageAndUrl.contextSnippet).isEqualTo("Payment due 2027-02-01.")

    val isAfterDate = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_004.pdf"),
      displayName = "IMG_004.pdf",
      pages = listOf(DocumentPage(1, "2027-03-15 is the payment due date.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(isAfterDate.title).doesNotMatch("(?i)^is\\s.*")
    assertThat(isAfterDate.title).contains("Payment due date")

    val dashAfterDate = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_005.pdf"),
      displayName = "IMG_005.pdf",
      pages = listOf(DocumentPage(1, "March 15, 2027 - Renewal due")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(dashAfterDate.title).doesNotMatch("^-.*")
    assertThat(dashAfterDate.title).contains("Renewal due")

    val currencyBefore = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_006.pdf"),
      displayName = "IMG_006.pdf",
      pages = listOf(
        DocumentPage(
          1,
          "Per your apartment lease agreement, your remaining balance of \$1,250.00 has payment due on 2027-05-15.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(currencyBefore.title).contains("\$1,250.00")

    val timeBefore = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_007.pdf"),
      displayName = "IMG_007.pdf",
      pages = listOf(
        DocumentPage(
          1,
          "Following your recent dental exam, your follow-up cleaning at 9:30 AM has an appointment on 2027-05-20.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(timeBefore.title).contains("9:30 AM")

    val euDecimalBefore = deExtractor.extract(
      documentId = DocumentId("Documents/IMG_008.pdf"),
      displayName = "IMG_008.pdf",
      pages = listOf(
        DocumentPage(
          1,
          "Gemäß Ihrem Vertrag, beträgt die offene Rechnung 1.250,00 EUR zahlbar bis 15.05.2027.",
        ),
      ),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(euDecimalBefore.title).contains("1.250,00")

    val taxCaps = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_009.pdf"),
      displayName = "IMG_009.pdf",
      pages = listOf(DocumentPage(1, "ANNUAL TAX RETURN\nPayment due 2027-04-15.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(taxCaps.title).contains("Annual Tax Return")

    val gasCaps = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_010.pdf"),
      displayName = "IMG_010.pdf",
      pages = listOf(DocumentPage(1, "MONTHLY GAS BILL\nPayment due 2027-04-15.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(gasCaps.title).contains("Monthly Gas Bill")

    val irsCaps = usExtractor.extract(
      documentId = DocumentId("Documents/IMG_011.pdf"),
      displayName = "IMG_011.pdf",
      pages = listOf(DocumentPage(1, "IRS TAX NOTICE\nPayment due 2027-04-15.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(irsCaps.title).contains("IRS Tax Notice")

    val derCaps = deExtractor.extract(
      documentId = DocumentId("Documents/IMG_012.pdf"),
      displayName = "IMG_012.pdf",
      pages = listOf(DocumentPage(1, "DER VERTRAG\nZahlbar bis 15.04.2027.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(derCaps.title).contains("Der Vertrag")

    val lesCaps = frExtractor.extract(
      documentId = DocumentId("Documents/IMG_013.pdf"),
      displayName = "IMG_013.pdf",
      pages = listOf(DocumentPage(1, "LES FACTURES\nÉchéance le 15/04/2027.")),
      nowEpochMillis = nowMillis,
    ).single()
    assertThat(lesCaps.title).contains("Les Factures")

    val noFallback = usExtractor.extract(
      documentId = DocumentId("Documents/scan_02.pdf"),
      displayName = "scan_02.pdf",
      pages = listOf(DocumentPage(26, "SECTION 26 APPENDIX\nPayment due 2027-02-01.")),
      nowEpochMillis = nowMillis,
      documentSubjectHint = null,
      fallbackToPageSubject = false,
    ).single()
    assertThat(noFallback.title).isEqualTo("Payment due")
  }

  @Test
  fun deadlineExtractor_supportsMultilineCjkAndYmdDates() {
    val today = java.time.LocalDate.of(2026, 10, 1)
    val nowMillis = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    val extractor = DeadlineExtractor(
      localeProvider = { java.util.Locale.JAPAN },
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )

    val multiline = extractor.extract(
      documentId = DocumentId("Documents/multiline.txt"),
      displayName = "multiline.txt",
      pages = listOf(
        DocumentPage(1, "Payment due:\n2027-04-15\nIssue date:\n2027-05-01"),
      ),
      nowEpochMillis = nowMillis,
    )
    assertThat(multiline.map { it.dueDateIso }).containsExactly("2027-04-15")

    val cjkAndYmd = extractor.extract(
      documentId = DocumentId("Documents/cjk_notice.txt"),
      displayName = "cjk_notice.txt",
      pages = listOf(
        DocumentPage(
          1,
          "支払期限2027年3月15日。請求日2026年10月1日。截止2027/04/20；마감 2027.05.30。",
        ),
      ),
      nowEpochMillis = nowMillis,
    )
    assertThat(cjkAndYmd.map { it.dueDateIso }).containsExactly("2027-03-15", "2027-04-20", "2027-05-30")
  }

  @Test
  fun duplicateDetector_handlesMultiSeedVersionChainsAndMihDHashBands() {
    val vecA = VectorMath.l2Normalize(FloatArray(256) { if (it == 0) 1f else 0f })
    val vecB = VectorMath.l2Normalize(FloatArray(256) { if (it == 1) 1f else 0f })
    val a1 = IndexedDocument(meta("Documents/report.pdf", sha256 = "a1", modified = 1_000L), documentVector = vecA)
    val a2 = IndexedDocument(meta("Download/report (1).pdf", sha256 = "a2", modified = 2_000L), documentVector = vecA)
    val b1 = IndexedDocument(meta("Work/report_v1.pdf", sha256 = "b1", modified = 3_000L), documentVector = vecB)
    val b2 = IndexedDocument(meta("Archive/report_v2.pdf", sha256 = "b2", modified = 4_000L), documentVector = vecB)
    val n1 = IndexedDocument(meta("Notes/report_draft.pdf", sha256 = "n1", modified = 5_000L), documentVector = null)
    val n2 = IndexedDocument(meta("Notes/report_final.pdf", sha256 = "n2", modified = 6_000L), documentVector = null)

    val chainGroups = duplicateDetector.detect(listOf(a1, a2, b1, b2, n1, n2))
    assertThat(chainGroups).hasSize(3)
    assertThat(chainGroups.map { it.members.map { m -> m.id.relativePath }.toSet() }).containsExactly(
      setOf("Documents/report.pdf", "Download/report (1).pdf"),
      setOf("Work/report_v1.pdf", "Archive/report_v2.pdf"),
      setOf("Notes/report_draft.pdf", "Notes/report_final.pdf"),
    )

    // Flip 8 bits spread across 8 distinct bands so only the 9th band matches (pigeonhole proof).
    val baseHash = 0L
    val spread8Bits = (1L shl 0) or (1L shl 7) or (1L shl 14) or (1L shl 21) or
      (1L shl 28) or (1L shl 35) or (1L shl 42) or (1L shl 49)
    val far9Bits = spread8Bits or (1L shl 56)
    val img1 = IndexedDocument(
      metadata = imageMeta("DCIM/img1.jpg", "ih1", 1_000L, dHash = baseHash, widthPx = 1000, heightPx = 1000),
      documentVector = null,
    )
    val img2 = IndexedDocument(
      metadata = imageMeta("DCIM/img2.jpg", "ih2", 900L, dHash = spread8Bits, widthPx = 900, heightPx = 900),
      documentVector = null,
    )
    val img3 = IndexedDocument(
      metadata = imageMeta("DCIM/img3.jpg", "ih3", 800L, dHash = far9Bits, widthPx = 800, heightPx = 800),
      documentVector = null,
    )
    val dhashGroups = duplicateDetector.detect(listOf(img1, img2, img3))
    assertThat(dhashGroups).hasSize(1)
    assertThat(dhashGroups.single().members.map { it.id.relativePath })
      .containsExactly("DCIM/img1.jpg", "DCIM/img2.jpg")
  }

  private fun meta(
    relativePath: String,
    sha256: String,
    modified: Long = 1_000L,
  ) = DocumentMetadata(
    id = DocumentId(relativePath),
    displayName = relativePath.substringAfterLast('/'),
    type = DocumentType.PDF,
    sizeBytes = 1024L,
    lastModifiedEpochMillis = modified,
    sha256 = sha256,
  )

  private fun imageMeta(
    relativePath: String,
    sha256: String,
    sizeBytes: Long,
    dHash: Long?,
    widthPx: Int,
    heightPx: Int,
    modified: Long = 1_000L,
  ) = DocumentMetadata(
    id = DocumentId(relativePath),
    displayName = relativePath.substringAfterLast('/'),
    type = DocumentType.IMAGE,
    sizeBytes = sizeBytes,
    lastModifiedEpochMillis = modified,
    sha256 = sha256,
    dHash = dHash,
    imageWidthPx = widthPx,
    imageHeightPx = heightPx,
  )
}
