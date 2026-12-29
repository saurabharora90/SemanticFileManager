package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ScanRoot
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
      chunksByDoc = emptyMap(),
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
  fun categoryFallback_groupsDocumentsWhenEmbeddingsAreOrthogonal() {
    val car1 = indexedDoc("Downloads/geico_policy.pdf", unitBasis(256, 10, 0f))
    val car2 = indexedDoc("Downloads/dmv_registration.pdf", unitBasis(256, 20, 0f))
    val health1 = indexedDoc("Downloads/clinic_visit.pdf", unitBasis(256, 30, 0f))
    val health2 = indexedDoc("Downloads/dental_eob.pdf", unitBasis(256, 40, 0f))

    val chunks = mapOf(
      car1.metadata.id to listOf(chunk(car1.metadata.id, "Auto insurance VIN vehicle coverage")),
      car2.metadata.id to listOf(chunk(car2.metadata.id, "DMV vehicle registration odometer")),
      health1.metadata.id to listOf(chunk(health1.metadata.id, "Patient diagnosis clinic prescription")),
      health2.metadata.id to listOf(chunk(health2.metadata.id, "Dental EOB patient hospital claim")),
    )

    val dossiers = clusterer.buildDossiers(
      documents = listOf(car1, car2, health1, health2),
      chunksByDoc = chunks,
      existingDossiers = emptyList(),
    )

    val byName = dossiers.associateBy { it.name }
    assertThat(byName.keys).containsExactly("Car", "Health")
    assertThat(byName.getValue("Car").documentIds).containsExactly(car1.metadata.id, car2.metadata.id)
    assertThat(byName.getValue("Health").documentIds).containsExactly(health1.metadata.id, health2.metadata.id)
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
      chunksByDoc = emptyMap(),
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

  private fun indexedDoc(path: String, vector: FloatArray): IndexedDocument {
    val meta = DocumentMetadata(
      id = DocumentId(path),
      displayName = path.substringAfterLast('/'),
      type = DocumentType.PDF,
      sizeBytes = 1024L,
      lastModifiedEpochMillis = 1_700_000_000_000L,
      scanRoot = ScanRoot.DOWNLOAD,
    )
    return IndexedDocument(metadata = meta, documentVector = vector)
  }

  private fun chunk(docId: DocumentId, text: String): IndexedChunk =
    IndexedChunk(
      chunk = DocumentChunk(
        documentId = docId,
        chunkIndex = 0,
        pageNumber = 1,
        text = text,
      ),
      vector = FloatArray(256).apply { this[0] = 1f },
    )

  private fun unitBasis(dim: Int, axis: Int, angleRad: Float): FloatArray {
    val v = FloatArray(dim)
    v[axis % dim] = cos(angleRad)
    v[(axis + 100) % dim] = sin(angleRad)
    return VectorMath.l2Normalize(v)
  }
}
