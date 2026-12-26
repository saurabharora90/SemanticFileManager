package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ScanRoot
import org.junit.Test

class DossierClustererEvalTest {

  private val clusterer = EmbeddingDossierClusterer(mergeThreshold = 0.7f, minClusterSize = 2)

  @Test
  fun embeddingClusters_achievePerfectPurityAcrossDistinctTopics() {
    val tax1 =
      indexedDoc("Documents/W2_2025_Employer.pdf", "W2_2025_Employer.pdf", floatArrayOf(0.95f, 0.2f, 0.0f, 0.0f))
    val tax2 =
      indexedDoc("Documents/1099_INT_Bank_2025.pdf", "1099_INT_Bank_2025.pdf", floatArrayOf(0.92f, 0.25f, 0.0f, 0.0f))
    val tax3 =
      indexedDoc(
        "Documents/Federal_Tax_Return_2025.pdf",
        "Federal_Tax_Return_2025.pdf",
        floatArrayOf(0.90f, 0.3f, 0.0f, 0.0f),
      )

    val lease1 =
      indexedDoc(
        "Documents/Apartment_Lease_Oak_St.pdf",
        "Apartment_Lease_Oak_St.pdf",
        floatArrayOf(0.0f, 0.0f, 0.96f, 0.15f),
      )
    val lease2 =
      indexedDoc(
        "Documents/Renters_Insurance_Oak_St.pdf",
        "Renters_Insurance_Oak_St.pdf",
        floatArrayOf(0.0f, 0.0f, 0.91f, 0.22f),
      )

    val outlier =
      indexedDoc(
        "Documents/Sourdough_Starter_Notes.md",
        "Sourdough_Starter_Notes.md",
        floatArrayOf(0.0f, 0.0f, 0.0f, 1.0f),
      )

    val docs = listOf(tax1, tax2, tax3, lease1, lease2, outlier)
    val chunks = mapOf(
      tax1.metadata.id to
        listOf(chunk("Documents/W2_2025_Employer.pdf", "Federal income tax withholding W2 wages 2025")),
      tax2.metadata.id to listOf(chunk("Documents/1099_INT_Bank_2025.pdf", "Interest income 1099 tax statement 2025")),
      tax3.metadata.id to
        listOf(chunk("Documents/Federal_Tax_Return_2025.pdf", "IRS Form 1040 federal tax return filing 2025")),
      lease1.metadata.id to
        listOf(chunk("Documents/Apartment_Lease_Oak_St.pdf", "Residential apartment lease agreement Oak Street")),
      lease2.metadata.id to
        listOf(chunk("Documents/Renters_Insurance_Oak_St.pdf", "Renters insurance policy Oak Street apartment")),
      outlier.metadata.id to
        listOf(chunk("Documents/Sourdough_Starter_Notes.md", "Flour water salt fermentation sourdough starter")),
    )

    val dossiers = clusterer.buildDossiers(docs, chunks, existingDossiers = emptyList())

    assertThat(dossiers).hasSize(2)
    val memberSets = dossiers.map { it.documentIds.map(DocumentId::relativePath).toSet() }
    assertThat(memberSets).containsExactly(
      setOf(
        "Documents/W2_2025_Employer.pdf",
        "Documents/1099_INT_Bank_2025.pdf",
        "Documents/Federal_Tax_Return_2025.pdf",
      ),
      setOf(
        "Documents/Apartment_Lease_Oak_St.pdf",
        "Documents/Renters_Insurance_Oak_St.pdf",
      ),
    )
    assertThat(dossiers.flatMap { it.documentIds }).doesNotContain(DocumentId("Documents/Sourdough_Starter_Notes.md"))
    dossiers.forEach { dossier ->
      assertThat(dossier.name).isNotEmpty()
    }
  }

  @Test
  fun existingUserRenamedAndPinnedDossier_isPreservedOnReindex() {
    val tax1 = indexedDoc("Documents/W2_2025.pdf", "W2_2025.pdf", floatArrayOf(0.95f, 0.1f, 0f, 0f))
    val tax2 = indexedDoc("Documents/1099_2025.pdf", "1099_2025.pdf", floatArrayOf(0.94f, 0.12f, 0f, 0f))
    val tax3 = indexedDoc("Documents/1040_2025.pdf", "1040_2025.pdf", floatArrayOf(0.93f, 0.15f, 0f, 0f))

    val existing = Dossier(
      id = "custom_tax_id",
      name = "2025 Tax Filing",
      documentIds = listOf(DocumentId("Documents/W2_2025.pdf"), DocumentId("Documents/1099_2025.pdf")),
      isPinned = true,
      isUserRenamed = true,
    )

    val rebuilt = clusterer.buildDossiers(
      documents = listOf(tax1, tax2, tax3),
      chunksByDoc = emptyMap(),
      existingDossiers = listOf(existing),
    )

    assertThat(rebuilt).hasSize(1)
    assertThat(rebuilt[0].id).isEqualTo("custom_tax_id")
    assertThat(rebuilt[0].name).isEqualTo("2025 Tax Filing")
    assertThat(rebuilt[0].isPinned).isTrue()
    assertThat(rebuilt[0].isUserRenamed).isTrue()
    assertThat(rebuilt[0].documentIds).containsExactly(
      DocumentId("Documents/1040_2025.pdf"),
      DocumentId("Documents/1099_2025.pdf"),
      DocumentId("Documents/W2_2025.pdf"),
    )
  }

  private fun indexedDoc(relativePath: String, name: String, rawVector: FloatArray): IndexedDocument =
    IndexedDocument(
      metadata = DocumentMetadata(
        id = DocumentId(relativePath),
        displayName = name,
        type = DocumentType.PDF,
        scanRoot = ScanRoot.DOCUMENTS,
        sizeBytes = 1024L,
        lastModifiedEpochMillis = 1_700_000_000_000L,
        sha256 = relativePath,
      ),
      documentVector = VectorMath.l2Normalize(rawVector),
    )

  private fun chunk(relativePath: String, text: String): IndexedChunk =
    IndexedChunk(
      chunk = DocumentChunk(
        documentId = DocumentId(relativePath),
        chunkIndex = 0,
        pageNumber = 1,
        text = text,
      ),
      vector = FloatArray(4),
    )
}
