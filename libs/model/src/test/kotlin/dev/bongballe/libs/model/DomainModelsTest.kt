package dev.bongballe.libs.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class DomainModelsTest {

  @Test
  fun documentId_rejectsBlankAndAbsolutePaths() {
    assertThrows(IllegalArgumentException::class.java) { DocumentId("") }
    assertThrows(IllegalArgumentException::class.java) { DocumentId("   ") }
    assertThrows(IllegalArgumentException::class.java) { DocumentId("/Documents/a.pdf") }

    val valid = DocumentId("Documents/lease-2026.pdf")
    assertThat(valid.relativePath).isEqualTo("Documents/lease-2026.pdf")
  }

  @Test
  fun documentMetadata_tracksTrashedStateAndValidatesBounds() {
    val active = sampleDoc("Documents/lease.pdf", sizeBytes = 1024L)
    assertThat(active.isTrashed).isFalse()

    val trashed = active.copy(trashedAtEpochMillis = 1_700_000_000_000L)
    assertThat(trashed.isTrashed).isTrue()

    assertThrows(IllegalArgumentException::class.java) {
      active.copy(displayName = " ")
    }
    assertThrows(IllegalArgumentException::class.java) {
      active.copy(sizeBytes = -1L)
    }
    assertThrows(IllegalArgumentException::class.java) {
      active.copy(pageCount = -1)
    }
  }

  @Test
  fun documentPageAndChunk_requireOneBasedPagesAndNonBlankText() {
    assertThrows(IllegalArgumentException::class.java) { DocumentPage(0, "text") }
    assertThrows(IllegalArgumentException::class.java) {
      DocumentChunk(DocumentId("Documents/a.pdf"), pageNumber = 0, chunkIndex = 0, text = "ok")
    }
    assertThrows(IllegalArgumentException::class.java) {
      DocumentChunk(DocumentId("Documents/a.pdf"), pageNumber = 1, chunkIndex = -1, text = "ok")
    }
    assertThrows(IllegalArgumentException::class.java) {
      DocumentChunk(DocumentId("Documents/a.pdf"), pageNumber = 1, chunkIndex = 0, text = "   ")
    }

    val chunk = DocumentChunk(
      documentId = DocumentId("Documents/a.pdf"),
      pageNumber = 2,
      chunkIndex = 0,
      text = "Monthly rent is 2400.",
    )
    assertThat(chunk.pageNumber).isEqualTo(2)
  }

  @Test
  fun duplicateGroup_computesReclaimableBytesExcludingKeptCopy() {
    val keep = sampleDoc("Documents/lease-2026.pdf", sizeBytes = 500_000L)
    val copy1 = sampleDoc("Download/lease-2026 (1).pdf", sizeBytes = 500_000L)
    val copy2 = sampleDoc("Download/lease-2026 (2).pdf", sizeBytes = 480_000L)

    val group = DuplicateGroup(
      kind = DuplicateKind.EXACT,
      suggestedKeepId = keep.id,
      members = listOf(keep, copy1, copy2),
    )

    assertThat(group.reclaimableBytes).isEqualTo(980_000L)

    val insight = Insight.Duplicate(
      id = InsightId("dup-1"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_700_000_000_000L,
      group = group,
    )
    assertThat(insight.documentIds).containsExactly(keep.id, copy1.id, copy2.id).inOrder()
  }

  @Test
  fun duplicateGroup_validatesMembersKeepIdAndSimilarity() {
    val docA = sampleDoc("Documents/a.pdf", sizeBytes = 100L)
    val docB = sampleDoc("Documents/b.pdf", sizeBytes = 100L)
    val other = DocumentId("Documents/c.pdf")

    assertThrows(IllegalArgumentException::class.java) {
      DuplicateGroup(DuplicateKind.EXACT, docA.id, listOf(docA))
    }
    assertThrows(IllegalArgumentException::class.java) {
      DuplicateGroup(DuplicateKind.EXACT, other, listOf(docA, docB))
    }
    assertThrows(IllegalArgumentException::class.java) {
      DuplicateGroup(DuplicateKind.NEAR, docA.id, listOf(docA, docB), similarity = 1.1f)
    }
  }

  @Test
  fun versionDiff_requiresDistinctDocumentsAndExposesBothIds() {
    val oldId = DocumentId("Documents/lease-2025.pdf")
    val newId = DocumentId("Documents/lease-2026.pdf")

    assertThrows(IllegalArgumentException::class.java) {
      Insight.VersionDiff(
        id = InsightId("diff-1"),
        status = InsightStatus.NEW,
        createdAtEpochMillis = 1_700_000_000_000L,
        previousDocumentId = oldId,
        latestDocumentId = oldId,
        changedTermsCount = 2,
        summary = "Rent increased",
      )
    }

    val diff = Insight.VersionDiff(
      id = InsightId("diff-1"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = 1_700_000_000_000L,
      previousDocumentId = oldId,
      latestDocumentId = newId,
      changedTermsCount = 3,
      summary = "3 terms changed",
    )
    assertThat(diff.documentIds).containsExactly(oldId, newId).inOrder()
  }

  @Test
  fun indexProgress_computesFractionSafelyAndValidatesBounds() {
    assertThat(IndexProgress.Indexing(processedCount = 0, totalCount = 0).fraction).isEqualTo(1f)
    assertThat(IndexProgress.Indexing(processedCount = 3, totalCount = 10).fraction).isWithin(0.001f).of(0.3f)

    assertThrows(IllegalArgumentException::class.java) {
      IndexProgress.Indexing(processedCount = 5, totalCount = 4)
    }
    assertThrows(IllegalArgumentException::class.java) {
      IndexProgress.Failed("  ")
    }
  }

  @Test
  fun indexFingerprint_detectsVectorSpaceAndMediaStoreVersionDrift() {
    val base = IndexFingerprint(
      indexVersion = 1,
      embedderSignature = "embedding_gemma_v2",
      embeddingDimension = 256,
      mediaStoreVersion = "v100",
      lastMediaStoreGeneration = 42L,
    )

    assertThat(base.requiresReindexComparedTo(base.copy(lastMediaStoreGeneration = 99L))).isFalse()
    assertThat(base.requiresReindexComparedTo(base.copy(indexVersion = 2))).isTrue()
    assertThat(base.requiresReindexComparedTo(base.copy(embedderSignature = "embedding_gemma_v3"))).isTrue()
    assertThat(base.requiresReindexComparedTo(base.copy(embeddingDimension = 512))).isTrue()
    assertThat(base.requiresReindexComparedTo(base.copy(mediaStoreVersion = "v101"))).isTrue()
  }

  @Test
  fun allDomainModels_provideKotlinxSerializers() {
    val serializers = listOf(
      DocumentId.serializer(),
      ScanRoot.serializer(),
      DocumentType.serializer(),
      DocumentMetadata.serializer(),
      TrashedDocument.serializer(),
      DocumentPage.serializer(),
      DocumentChunk.serializer(),
      SearchHit.serializer(),
      InsightId.serializer(),
      InsightStatus.serializer(),
      DuplicateKind.serializer(),
      DuplicateGroup.serializer(),
      TopicCluster.serializer(),
      Insight.serializer(),
      IndexProgress.serializer(),
      IndexFingerprint.serializer(),
    )
    assertThat(serializers.map { it.descriptor.serialName }).containsNoDuplicates()
  }

  private fun sampleDoc(relativePath: String, sizeBytes: Long) = DocumentMetadata(
    id = DocumentId(relativePath),
    displayName = relativePath.substringAfterLast('/'),
    type = DocumentType.PDF,
    scanRoot = ScanRoot.DOCUMENTS,
    sizeBytes = sizeBytes,
    lastModifiedEpochMillis = 1_700_000_000_000L,
  )
}
