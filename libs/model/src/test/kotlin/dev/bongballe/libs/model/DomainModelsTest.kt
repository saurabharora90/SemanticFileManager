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
  fun indexFingerprint_detectsSchemaAndVectorSpaceDrift() {
    val base = IndexFingerprint(
      indexVersion = 1,
      embedderSignature = "embedding_gemma_v2",
      embeddingDimension = 256,
    )

    assertThat(base.dossierVersion).isEqualTo(1)
    assertThat(base.insightVersion).isEqualTo(1)
    assertThat(base.requiresReindexComparedTo(base)).isFalse()
    assertThat(base.requiresReindexComparedTo(base.copy(indexVersion = 2))).isTrue()
    assertThat(base.requiresReindexComparedTo(base.copy(embedderSignature = "embedding_gemma_v3"))).isTrue()
    assertThat(base.requiresReindexComparedTo(base.copy(embeddingDimension = 512))).isTrue()
    assertThat(base.requiresReindexComparedTo(base.copy(dossierVersion = 2))).isFalse()
    assertThat(base.requiresReindexComparedTo(base.copy(insightVersion = 2))).isFalse()
    assertThat(base.requiresDossierRefreshComparedTo(base)).isFalse()
    assertThat(base.requiresDossierRefreshComparedTo(base.copy(dossierVersion = 2))).isTrue()
    assertThat(base.requiresInsightRefreshComparedTo(base)).isFalse()
    assertThat(base.requiresInsightRefreshComparedTo(base.copy(insightVersion = 2))).isTrue()

    val keywordOnly = IndexFingerprint(indexVersion = 1)
    assertThat(keywordOnly.embedderSignature).isNull()
    assertThat(keywordOnly.embeddingDimension).isEqualTo(0)
    assertThat(keywordOnly.dossierVersion).isEqualTo(1)
    assertThat(keywordOnly.insightVersion).isEqualTo(1)
    assertThat(keywordOnly.requiresReindexComparedTo(base)).isTrue()

    assertThrows(IllegalArgumentException::class.java) {
      IndexFingerprint(indexVersion = 1, embedderSignature = "sig", embeddingDimension = 0)
    }
    assertThrows(IllegalArgumentException::class.java) {
      IndexFingerprint(indexVersion = 1, embedderSignature = null, embeddingDimension = 256)
    }
    assertThrows(IllegalArgumentException::class.java) {
      IndexFingerprint(indexVersion = 1, dossierVersion = 0)
    }
    assertThrows(IllegalArgumentException::class.java) {
      IndexFingerprint(indexVersion = 1, insightVersion = 0)
    }
  }

  @Test
  fun documentMetadata_derivesSourceLabelParentFolderAndPixelCount() {
    val lowRes = sampleDoc("Pictures/Screenshots/receipt.png", sizeBytes = 180_000L)
      .copy(type = DocumentType.IMAGE, imageWidthPx = 1080, imageHeightPx = 1440)
    val highRes = lowRes.copy(imageWidthPx = 3024, imageHeightPx = 4032)

    assertThat(lowRes.parentFolder).isEqualTo("Pictures/Screenshots")
    assertThat(lowRes.sourceLabel).isEqualTo("Screenshots")
    assertThat(sampleDoc("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.pdf", 10L).sourceLabel)
      .isEqualTo("WhatsApp Documents")
    assertThat(sampleDoc("android/media/com.whatsapp/Media/file.pdf", 10L).sourceLabel)
      .isEqualTo("Media")
    assertThat(sampleDoc("Android/media/org.telegram.messenger/Telegram/a.pdf", 10L).sourceLabel)
      .isEqualTo("Telegram")
    assertThat(sampleDoc("Android/media/org.thoughtcrime.securesms/a.pdf", 10L).sourceLabel)
      .isEqualTo("org.thoughtcrime.securesms")
    assertThat(sampleDoc("Taxes/2026.pdf", 10L).sourceLabel).isEqualTo("Taxes")
    assertThat(sampleDoc("root.txt", 10L).sourceLabel).isEqualTo("Storage")
    assertThat(sampleDoc("root.txt", 10L).parentFolder).isEmpty()

    assertThat(lowRes.pixelCount).isEqualTo(1_555_200L)
    assertThat(highRes.pixelCount).isGreaterThan(lowRes.pixelCount!!)
    assertThat(sampleDoc("Documents/a.pdf", sizeBytes = 100L).pixelCount).isNull()

    assertThrows(IllegalArgumentException::class.java) { lowRes.copy(imageWidthPx = 0) }
    assertThrows(IllegalArgumentException::class.java) { lowRes.copy(imageHeightPx = -10) }
    assertThrows(IllegalArgumentException::class.java) { lowRes.copy(imageWidthPx = null) }
    assertThrows(IllegalArgumentException::class.java) { lowRes.copy(imageHeightPx = null) }
  }

  @Test
  fun dossierAndTextBox_validateInvariants() {
    val docId = DocumentId("Documents/tax-2025.pdf")
    assertThrows(IllegalArgumentException::class.java) {
      Dossier(id = " ", name = "Taxes", documentIds = listOf(docId))
    }
    assertThrows(IllegalArgumentException::class.java) {
      Dossier(id = "d1", name = "  ", documentIds = listOf(docId))
    }
    assertThrows(IllegalArgumentException::class.java) {
      Dossier(id = "d1", name = "Taxes", documentIds = emptyList())
    }
    val validDossier = Dossier(id = "d1", name = "Taxes 2025", documentIds = listOf(docId))
    assertThat(validDossier.isPinned).isFalse()
    assertThat(validDossier.isUserRenamed).isFalse()
    assertThat(validDossier.isLlmLabeled).isFalse()

    val rect = NormalizedRect(0.1f, 0.2f, 0.5f, 0.4f)
    assertThrows(IllegalArgumentException::class.java) {
      TextBox(text = "   ", bounds = rect)
    }
    val validBox = TextBox(text = "Total: $42.00", bounds = rect)
    assertThat(validBox.bounds).isEqualTo(rect)
  }

  @Test
  fun indexStatsAndUserPreferences_validateDefaultsAndBounds() {
    val prefs = UserPreferences()
    assertThat(prefs.excludedRelativeDirs).isEmpty()
    assertThat(prefs.ocrEnabled).isTrue()
    assertThat(prefs.smartDossierLabelsEnabled).isTrue()
    assertThat(prefs.deadlineRemindersEnabled).isTrue()
    assertThat(prefs.duplicateAlertsEnabled).isTrue()
    assertThat(prefs.weeklyStorageDigestEnabled).isTrue()

    val stats = IndexStats(totalDocumentCount = 12, indexSizeBytes = 2_048L)
    assertThat(stats.totalDocumentCount).isEqualTo(12)
    assertThat(stats.indexSizeBytes).isEqualTo(2_048L)

    assertThrows(IllegalArgumentException::class.java) { IndexStats(totalDocumentCount = -1) }
    assertThrows(IllegalArgumentException::class.java) { IndexStats(indexSizeBytes = -1L) }
    assertThrows(IllegalArgumentException::class.java) { IndexStats(totalChunkCount = -1L) }
    assertThrows(IllegalArgumentException::class.java) { IndexStats(dossierCount = -1) }
  }

  @Test
  fun normalizedRect_enforcesUnitBoundsAndCoordinateOrder() {
    val valid = NormalizedRect(left = 0.1f, top = 0.2f, right = 0.8f, bottom = 0.4f)
    assertThat(valid.left).isLessThan(valid.right)

    assertThrows(IllegalArgumentException::class.java) {
      NormalizedRect(left = -0.1f, top = 0f, right = 0.5f, bottom = 0.5f)
    }
    assertThrows(IllegalArgumentException::class.java) {
      NormalizedRect(left = 0f, top = 0f, right = 1.1f, bottom = 0.5f)
    }
    assertThrows(IllegalArgumentException::class.java) {
      NormalizedRect(left = 0.6f, top = 0.2f, right = 0.4f, bottom = 0.5f)
    }
    assertThrows(IllegalArgumentException::class.java) {
      NormalizedRect(left = 0.2f, top = 0.7f, right = 0.4f, bottom = 0.5f)
    }
  }

  private fun sampleDoc(relativePath: String, sizeBytes: Long) = DocumentMetadata(
    id = DocumentId(relativePath),
    displayName = relativePath.substringAfterLast('/'),
    type = DocumentType.PDF,
    sizeBytes = sizeBytes,
    lastModifiedEpochMillis = 1_700_000_000_000L,
  )
}
