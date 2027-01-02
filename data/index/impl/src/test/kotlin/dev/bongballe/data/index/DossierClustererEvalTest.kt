package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test

class DossierClustererEvalTest {

  private val clusterer = EmbeddingDossierClusterer()

  @Test
  fun embeddingClustering_groupsSemanticallyCloseDocumentsAndSeparatesUnrelated() {
    val leaseA = indexedDoc("Downloads/apartment_lease_2025.pdf", unitBasis(256, 0, 0.05f))
    val leaseB = indexedDoc("Downloads/rent_receipt_jan.pdf", unitBasis(256, 0, -0.05f))
    val taxA = indexedDoc("Downloads/form_w2_2025.pdf", unitBasis(256, 1, 0.04f))
    val taxB = indexedDoc("Downloads/form_1099_div.pdf", unitBasis(256, 1, -0.04f))
    val singleton = indexedDoc("Downloads/random_recipe.txt", unitBasis(256, 2, 0f))

    val dossiers = clusterer.buildDossiers(
      documents = listOf(leaseA, leaseB, taxA, taxB, singleton),
      chunkTextsByDoc = emptyMap(),
      existingDossiers = emptyList(),
    )

    assertThat(dossiers).hasSize(2)
    val groups = dossiers.map { it.documentIds.toSet() }
    assertThat(groups).containsExactly(
      setOf(leaseA.metadata.id, leaseB.metadata.id),
      setOf(taxA.metadata.id, taxB.metadata.id),
    )
  }

  @Test
  fun tfIdfFallback_groupsDocumentsBySharedDistinctiveTermsAndDerivesNonUsNames() {
    val robotics1 = indexedDoc("Projects/servo_controller.pdf", null)
    val robotics2 = indexedDoc("Projects/servo_firmware.pdf", null)
    val visa1 = indexedDoc("Travel/schengen_visa_application.pdf", null)
    val visa2 = indexedDoc("Travel/schengen_visa_receipt.pdf", null)
    val singleton = indexedDoc("Notes/random_memo.txt", null)

    val chunks = mapOf(
      robotics1.metadata.id to listOf("Brushless servo actuator calibration notes"),
      robotics2.metadata.id to listOf("Brushless servo actuator firmware changelog"),
      visa1.metadata.id to listOf("Schengen embassy biometric visa appointment"),
      visa2.metadata.id to listOf("Schengen embassy visa fee payment confirmation"),
      singleton.metadata.id to listOf("Unrelated cooking ingredients checklist"),
    )

    val dossiers = clusterer.buildDossiers(
      documents = listOf(robotics1, robotics2, visa1, visa2, singleton),
      chunkTextsByDoc = chunks,
      existingDossiers = emptyList(),
    )

    assertThat(dossiers).hasSize(2)
    val groups = dossiers.map { it.documentIds.toSet() }
    assertThat(groups).containsExactly(
      setOf(robotics1.metadata.id, robotics2.metadata.id),
      setOf(visa1.metadata.id, visa2.metadata.id),
    )
    assertThat(dossiers.any { "Servo" in it.name }).isTrue()
    assertThat(dossiers.any { "Schengen" in it.name }).isTrue()
  }

  @Test
  fun tfIdfFallback_clustersSmallCorpusAndFiltersCameraStopwords() {
    // n = 3 where all 3 docs share a term must still cluster (maxDf cap only applies for n >= 8).
    val s1 = indexedDoc("Docs/mortgage_offer.pdf", null)
    val s2 = indexedDoc("Docs/mortgage_terms.pdf", null)
    val s3 = indexedDoc("Docs/mortgage_closing.pdf", null)
    val smallDossiers = clusterer.buildDossiers(
      documents = listOf(s1, s2, s3),
      chunkTextsByDoc = mapOf(
        s1.metadata.id to listOf("mortgage appraisal summary"),
        s2.metadata.id to listOf("mortgage appraisal conditions"),
        s3.metadata.id to listOf("mortgage appraisal closing"),
      ),
      existingDossiers = emptyList(),
    )
    assertThat(smallDossiers).hasSize(1)
    assertThat(smallDossiers.single().documentIds).hasSize(3)

    // Camera/media filename prefixes must not form junk dossiers.
    val p1 = indexedDoc("DCIM/Camera/PXL_20260101_001.jpg", null)
    val p2 = indexedDoc("DCIM/Camera/PXL_20260102_002.jpg", null)
    val v1 = indexedDoc("DCIM/Camera/VID_20260103_003.mp4", null)
    val v2 = indexedDoc("DCIM/Camera/VID_20260104_004.mp4", null)
    val mediaDossiers = clusterer.buildDossiers(
      documents = listOf(p1, p2, v1, v2),
      chunkTextsByDoc = emptyMap(),
      existingDossiers = emptyList(),
    )
    assertThat(mediaDossiers).isEmpty()
  }

  @Test
  fun preservesPinnedAndRenamedDossiersEvenAsMembershipGrows() {
    val d1 = indexedDoc("Downloads/lease_2024.pdf", unitBasis(256, 0, 0.02f))
    val d2 = indexedDoc("Downloads/lease_2025.pdf", unitBasis(256, 0, -0.02f))
    val d3 = indexedDoc("Downloads/lease_addendum.pdf", unitBasis(256, 0, 0.03f))
    val d4 = indexedDoc("Downloads/lease_parking.pdf", unitBasis(256, 0, -0.03f))
    val pinnedSolo = indexedDoc("Downloads/passport_scan.pdf", unitBasis(256, 5, 0f))

    val existing = listOf(
      Dossier(
        id = "user-custom-1",
        name = "My Home Paperwork",
        documentIds = listOf(d1.metadata.id, d2.metadata.id),
        isPinned = true,
        isUserRenamed = true,
      ),
      Dossier(
        id = "user-pinned-solo",
        name = "Important IDs",
        documentIds = listOf(pinnedSolo.metadata.id),
        isPinned = true,
        isUserRenamed = true,
      ),
    )

    val updated = clusterer.buildDossiers(
      documents = listOf(d1, d2, d3, d4, pinnedSolo),
      chunkTextsByDoc = emptyMap(),
      existingDossiers = existing,
    )

    val home = updated.first { it.id == "user-custom-1" }
    assertThat(home.name).isEqualTo("My Home Paperwork")
    assertThat(home.isPinned).isTrue()
    assertThat(home.isUserRenamed).isTrue()
    assertThat(home.documentIds).containsExactly(d1.metadata.id, d2.metadata.id, d3.metadata.id, d4.metadata.id)

    val solo = updated.first { it.id == "user-pinned-solo" }
    assertThat(solo.name).isEqualTo("Important IDs")
    assertThat(solo.documentIds).containsExactly(pinnedSolo.metadata.id)
  }

  @Test
  fun nnChainClustering_producesExact20TopicDossiersFor500Documents() {
    val topics = listOf(
      "taxes", "mortgage", "insurance", "warranty", "passport",
      "medical", "tuition", "lease", "payroll", "pension",
      "dental", "boarding", "invoice", "receipt", "utility",
      "vehicle", "diploma", "contract", "brokerage", "renovation",
    )
    val docs = (0 until 500).map { idx ->
      val topic = idx % topics.size
      val angle = (idx / topics.size) * 0.01f
      indexedDoc("Downloads/${topics[topic]}_$idx.pdf", unitBasis(256, topic, angle))
    }

    val dossiers = clusterer.buildDossiers(docs, emptyMap(), emptyList())
    assertThat(dossiers).hasSize(20)
    assertThat(dossiers.all { it.documentIds.size == 25 }).isTrue()
    val groupedTopics = dossiers.map { d ->
      d.documentIds.map { it.relativePath.substringAfter('/').substringBefore('_') }.toSet()
    }
    assertThat(groupedTopics.all { it.size == 1 }).isTrue()
    assertThat(groupedTopics.flatten().toSet()).containsExactlyElementsIn(topics)
  }

  @Test
  fun casualMediaAndShortOcrImages_doNotFormAutoDossiers() {
    val sticker = indexedDoc(
      "WhatsApp/Media/WhatsApp Stickers/STK-20260101-WA0001.webp",
      unitBasis(256, 3, 0.01f),
      type = DocumentType.IMAGE,
    )
    val snap = indexedDoc(
      "Snapchat/Snapchat-123456789.jpg",
      unitBasis(256, 3, 0.02f),
      type = DocumentType.IMAGE,
    )
    val wa1 = indexedDoc(
      "WhatsApp/Media/WhatsApp Images/IMG-20260102-WA0014.jpg",
      unitBasis(256, 4, 0.01f),
      type = DocumentType.IMAGE,
    )
    val wa2 = indexedDoc(
      "WhatsApp/Media/WhatsApp Images/IMG-20260103-WA0015.jpg",
      unitBasis(256, 4, 0.02f),
      type = DocumentType.IMAGE,
    )

    val chunks = mapOf(
      wa1.metadata.id to listOf("Hi there see you at 5pm"),
      wa2.metadata.id to listOf("Ok cool sounds great thanks"),
    )
    val dossiers = clusterer.buildDossiers(
      documents = listOf(sticker, snap, wa1, wa2),
      chunkTextsByDoc = chunks,
      existingDossiers = emptyList(),
    )
    assertThat(dossiers).isEmpty()
  }

  @Test
  fun richOcrDocumentImages_formMeaningfulDossier() {
    val r1 = indexedDoc(
      "WhatsApp/Media/WhatsApp Images/IMG-20260110-WA0021.jpg",
      unitBasis(256, 6, 0.02f),
      type = DocumentType.IMAGE,
    )
    val r2 = indexedDoc(
      "WhatsApp/Media/WhatsApp Images/IMG-20260115-WA0033.jpg",
      unitBasis(256, 6, -0.02f),
      type = DocumentType.IMAGE,
    )
    val chunks = mapOf(
      r1.metadata.id to listOf(
        "Dentist clinic orthodontic invoice statement for braces adjustment appointment. " +
          "Patient balance paid online with dental insurance reimbursement reference number.",
      ),
      r2.metadata.id to listOf(
        "Dentist clinic orthodontic receipt confirmation for follow-up braces checkup. " +
          "Dental insurance claim submitted for orthodontic treatment coverage.",
      ),
    )

    val dossiers = clusterer.buildDossiers(
      documents = listOf(r1, r2),
      chunkTextsByDoc = chunks,
      existingDossiers = emptyList(),
    )
    assertThat(dossiers).hasSize(1)
    assertThat(dossiers.single().documentIds).containsExactly(r1.metadata.id, r2.metadata.id)
    assertThat(DossierNamingRules.isGenericDossierLabel(dossiers.single().name)).isFalse()
  }

  @Test
  fun looseClustersAndIncoherentOrGenericExistingAutoDossiers_areDroppedAndShed() {
    // Cosine similarity between vectors rotated by 0.82 rad (~0.68) must not merge at 0.76 threshold
    // and must NOT fall back to TF-IDF clustering even when filenames and text match.
    val looseA = indexedDoc("Documents/alpha_report.pdf", unitBasis(256, 0, 0f))
    val looseB = indexedDoc("Documents/alpha_report_copy.pdf", unitBasis(256, 0, 0.82f))
    assertThat(
      clusterer.buildDossiers(
        documents = listOf(looseA, looseB),
        chunkTextsByDoc = mapOf(
          looseA.metadata.id to listOf("Alpha quarterly engineering report"),
          looseB.metadata.id to listOf("Alpha quarterly engineering report"),
        ),
        existingDossiers = emptyList(),
      ),
    ).isEmpty()

    val validA = indexedDoc("Documents/devfest_badge.pdf", unitBasis(256, 2, 0.02f))
    val validB = indexedDoc("Documents/devfest_schedule.pdf", unitBasis(256, 2, -0.02f))
    val junkImg = indexedDoc(
      "WhatsApp/Media/WhatsApp Images/IMG-20260201-WA0009.jpg",
      unitBasis(256, 2, 0.01f),
      type = DocumentType.IMAGE,
    )
    val existing = listOf(
      Dossier(
        id = "old-auto",
        name = "Photos and Notes",
        documentIds = listOf(validA.metadata.id, validB.metadata.id, junkImg.metadata.id),
        isLlmLabeled = true,
        enrichmentAttempted = true,
      ),
    )

    val reconciled = clusterer.buildDossiers(
      documents = listOf(validA, validB, junkImg),
      chunkTextsByDoc = mapOf(
        validA.metadata.id to listOf("DevFest conference speaker badge registration"),
        validB.metadata.id to listOf("DevFest conference workshop schedule agenda"),
      ),
      existingDossiers = existing,
    )
    val devfest = reconciled.single()
    assertThat(devfest.documentIds).containsExactly(validA.metadata.id, validB.metadata.id)
    assertThat(devfest.isLlmLabeled).isFalse()
    assertThat(devfest.enrichmentAttempted).isFalse()
    assertThat(devfest.name).contains("Devfest")
  }

  @Test
  fun duplicateAutoNamesMergeCloseClustersDisambiguateDistinctAndEnforceCap() {
    val d1 = indexedDoc("Docs/devfest_day1.pdf", unitBasis(256, 0, 0.02f))
    val d2 = indexedDoc("Docs/devfest_day2.pdf", unitBasis(256, 0, -0.02f))
    // Close enough to d1/d2 (cos ~0.85 >= 0.65) to merge under one Devfest dossier.
    val d3 = indexedDoc("Docs/devfest_keynote.pdf", unitBasis(256, 0, 0.55f))
    val d4 = indexedDoc("Docs/devfest_slides.pdf", unitBasis(256, 0, 0.58f))
    // Orthogonal to d1/d2 (cos == 0 < 0.65) so must be preserved with a disambiguated name.
    val d5 = indexedDoc("Travel/devfest_tokyo.pdf", unitBasis(256, 5, 0.01f))
    val d6 = indexedDoc("Travel/devfest_tokyo_hotel.pdf", unitBasis(256, 5, -0.01f))

    val mergedAndDisambiguated = clusterer.buildDossiers(
      documents = listOf(d1, d2, d3, d4, d5, d6),
      chunkTextsByDoc = mapOf(
        d1.metadata.id to listOf("DevFest conference day one"),
        d2.metadata.id to listOf("DevFest conference day two"),
        d3.metadata.id to listOf("DevFest keynote notes"),
        d4.metadata.id to listOf("DevFest slides deck"),
        d5.metadata.id to listOf("DevFest Tokyo itinerary"),
        d6.metadata.id to listOf("DevFest Tokyo hotel booking"),
      ),
      existingDossiers = emptyList(),
    )
    assertThat(mergedAndDisambiguated).hasSize(2)
    assertThat(mergedAndDisambiguated.map { it.documentIds.size }).containsExactly(4, 2)
    val collisionNames = mergedAndDisambiguated.map { DossierNamingRules.canonicalDossierLabelKey(it.name) }
    assertThat(collisionNames).containsNoDuplicates()

    val cappedClusterer = EmbeddingDossierClusterer(maxAutoDossiers = 2)
    val t1 = indexedDoc("Docs/mortgage_offer.pdf", unitBasis(256, 1, 0.01f))
    val t2 = indexedDoc("Docs/mortgage_closing.pdf", unitBasis(256, 1, -0.01f))
    val v1 = indexedDoc("Docs/visa_form.pdf", unitBasis(256, 2, 0.01f))
    val v2 = indexedDoc("Docs/visa_receipt.pdf", unitBasis(256, 2, -0.01f))
    val userDoc = indexedDoc("Docs/passport.pdf", unitBasis(256, 9, 0f))

    val userDossier = Dossier(
      id = "user-1",
      name = "Travel IDs",
      documentIds = listOf(userDoc.metadata.id),
      isPinned = true,
      isUserRenamed = true,
    )

    val result = cappedClusterer.buildDossiers(
      documents = listOf(d1, d2, d3, d4, t1, t2, v1, v2, userDoc),
      chunkTextsByDoc = mapOf(
        d1.metadata.id to listOf("DevFest conference day one"),
        d2.metadata.id to listOf("DevFest conference day two"),
        d3.metadata.id to listOf("DevFest keynote notes"),
        d4.metadata.id to listOf("DevFest slides deck"),
        t1.metadata.id to listOf("Mortgage lender offer summary"),
        t2.metadata.id to listOf("Mortgage closing statement"),
        v1.metadata.id to listOf("Embassy visa appointment form"),
        v2.metadata.id to listOf("Embassy visa fee receipt"),
      ),
      existingDossiers = listOf(userDossier),
    )

    val auto = result.filter { it.id != "user-1" }
    assertThat(result.any { it.id == "user-1" }).isTrue()
    assertThat(auto).hasSize(2)
    val canonicalNames = auto.map { DossierNamingRules.canonicalDossierLabelKey(it.name) }
    assertThat(canonicalNames).containsNoDuplicates()
  }

  @Test
  fun collidingAutoDossiersWithoutQualifierUseSequentialNumericSuffix() {
    val d1 = indexedDoc("Docs/alpha_1.pdf", unitBasis(256, 0, 0.01f))
    val d2 = indexedDoc("Docs/alpha_2.pdf", unitBasis(256, 0, -0.01f))
    val d3 = indexedDoc("Docs/alpha_3.pdf", unitBasis(256, 5, 0.01f))
    val d4 = indexedDoc("Docs/alpha_4.pdf", unitBasis(256, 5, -0.01f))

    val result = clusterer.buildDossiers(
      documents = listOf(d1, d2, d3, d4),
      chunkTextsByDoc = mapOf(
        d1.metadata.id to listOf("Alpha"),
        d2.metadata.id to listOf("Alpha"),
        d3.metadata.id to listOf("Alpha"),
        d4.metadata.id to listOf("Alpha"),
      ),
      existingDossiers = emptyList(),
    )

    assertThat(result).hasSize(2)
    assertThat(result.map { it.name }).containsExactly("Alpha", "Alpha (2)")
  }

  @Test
  fun disambiguatedCollisionDoesNotClashWithLaterSingletonLlmLabel() {
    val c1a = indexedDoc("Docs/invoice_1.pdf", unitBasis(256, 0, 0.01f))
    val c1b = indexedDoc("Docs/invoice_2.pdf", unitBasis(256, 0, -0.01f))
    val c2a = indexedDoc("Docs/invoice_3.pdf", unitBasis(256, 5, 0.01f))
    val c2b = indexedDoc("Docs/invoice_4.pdf", unitBasis(256, 5, -0.01f))
    val s1 = indexedDoc("Docs/vendor_1.pdf", unitBasis(256, 10, 0.01f))
    val s2 = indexedDoc("Docs/vendor_2.pdf", unitBasis(256, 10, -0.01f))

    val preservedSingleton = Dossier(
      id = "llm-invoice-acme",
      name = "Invoice (Acme)",
      documentIds = listOf(s1.metadata.id, s2.metadata.id),
      isLlmLabeled = true,
    )

    val result = clusterer.buildDossiers(
      documents = listOf(c1a, c1b, c2a, c2b, s1, s2),
      chunkTextsByDoc = mapOf(
        c1a.metadata.id to listOf("Invoice billing summary"),
        c1b.metadata.id to listOf("Invoice billing record"),
        c2a.metadata.id to listOf("Invoice Acme billing statement"),
        c2b.metadata.id to listOf("Invoice Acme payment receipt"),
        s1.metadata.id to listOf("Vendor quarterly ledger"),
        s2.metadata.id to listOf("Vendor settlement statement"),
      ),
      existingDossiers = listOf(preservedSingleton),
    )

    assertThat(result).hasSize(3)
    val canonicalNames = result.map { DossierNamingRules.canonicalDossierLabelKey(it.name) }
    assertThat(canonicalNames).containsNoDuplicates()
  }

  @Test
  fun preservesEnrichmentAttemptedWhenAutoDossierMembershipIsUnchangedAndNotLlmLabeled() {
    val d1 = indexedDoc("Docs/alpha_1.pdf", unitBasis(256, 0, 0.01f))
    val d2 = indexedDoc("Docs/alpha_2.pdf", unitBasis(256, 0, -0.01f))
    val d3 = indexedDoc("Docs/alpha_3.pdf", unitBasis(256, 0, 0.02f))
    val chunks = mapOf(
      d1.metadata.id to listOf("Alpha notes"),
      d2.metadata.id to listOf("Alpha record"),
      d3.metadata.id to listOf("Alpha summary"),
    )
    val existing = Dossier(
      id = "dossier:alpha:1",
      name = "Alpha",
      documentIds = listOf(d1.metadata.id, d2.metadata.id),
      isLlmLabeled = false,
      enrichmentAttempted = true,
    )

    val unchanged = clusterer.buildDossiers(
      documents = listOf(d1, d2),
      chunkTextsByDoc = chunks,
      existingDossiers = listOf(existing),
    )
    assertThat(unchanged).hasSize(1)
    assertThat(unchanged.single().id).isEqualTo(existing.id)
    assertThat(unchanged.single().isLlmLabeled).isFalse()
    assertThat(unchanged.single().enrichmentAttempted).isTrue()

    val expanded = clusterer.buildDossiers(
      documents = listOf(d1, d2, d3),
      chunkTextsByDoc = chunks,
      existingDossiers = listOf(existing),
    )
    assertThat(expanded).hasSize(1)
    assertThat(expanded.single().id).isEqualTo(existing.id)
    assertThat(expanded.single().enrichmentAttempted).isFalse()
  }

  private fun indexedDoc(
    path: String,
    vector: FloatArray?,
    type: DocumentType = DocumentType.PDF,
  ): IndexedDocument {
    val meta = DocumentMetadata(
      id = DocumentId(path),
      displayName = path.substringAfterLast('/'),
      type = type,
      sizeBytes = 1024L,
      lastModifiedEpochMillis = 1_700_000_000_000L,
    )
    return IndexedDocument(metadata = meta, documentVector = vector)
  }

  private fun unitBasis(dim: Int, axis: Int, angleRad: Float): FloatArray {
    val v = FloatArray(dim)
    v[axis % dim] = cos(angleRad)
    v[(axis + 100) % dim] = sin(angleRad)
    return VectorMath.l2Normalize(v)
  }
}
