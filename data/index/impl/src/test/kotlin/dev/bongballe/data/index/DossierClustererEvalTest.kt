package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import java.lang.management.ManagementFactory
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
  fun clusteringLatency_staysUnderBudgetFor500DocumentsAt256Dimensions() {
    val docs = (0 until 500).map { idx ->
      val topic = idx % 20
      val angle = (idx / 20) * 0.01f
      indexedDoc("Downloads/doc_${topic}_$idx.pdf", unitBasis(256, topic, angle))
    }

    // Warm up JIT with a full pass before measuring.
    clusterer.buildDossiers(docs, emptyMap(), emptyList())

    var dossiers: List<Dossier> = emptyList()
    val bestMs = (0 until 3).minOf {
      measureCpuOrWallMillis {
        dossiers = clusterer.buildDossiers(docs, emptyMap(), emptyList())
      }
    }

    assertThat(dossiers).hasSize(20)
    assertThat(bestMs).isLessThan(500L)
  }

  private fun measureCpuOrWallMillis(block: () -> Unit): Long {
    val threadBean = ManagementFactory.getThreadMXBean()
    return if (threadBean.isCurrentThreadCpuTimeSupported) {
      val startNs = threadBean.currentThreadCpuTime
      block()
      (threadBean.currentThreadCpuTime - startNs) / 1_000_000L
    } else {
      val startNs = System.nanoTime()
      block()
      (System.nanoTime() - startNs) / 1_000_000L
    }
  }

  private fun indexedDoc(path: String, vector: FloatArray?): IndexedDocument {
    val meta = DocumentMetadata(
      id = DocumentId(path),
      displayName = path.substringAfterLast('/'),
      type = DocumentType.PDF,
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
