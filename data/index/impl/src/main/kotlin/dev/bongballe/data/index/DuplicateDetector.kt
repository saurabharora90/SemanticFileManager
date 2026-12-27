package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.DHashCalculator
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.ScanRoot
import java.util.Locale

/**
 * Detects exact duplicates (SHA-256), perceptual image duplicates (`dHash` keeping highest
 * resolution), content-verified version chains, and month/number-guarded semantic near-duplicates.
 */
internal class DuplicateDetector {

  fun detect(documents: List<IndexedDocument>): List<DuplicateGroup> {
    val active = documents.filter { !it.metadata.isTrashed }
    if (active.size < 2) return emptyList()

    val groups = mutableListOf<DuplicateGroup>()
    val assigned = mutableSetOf<DocumentId>()

    detectExactSha256(active, assigned, groups)
    detectPerceptualImageDuplicates(active, assigned, groups)
    detectVersionChains(active, assigned, groups)
    detectSemanticNearDuplicates(active, assigned, groups)

    return groups.sortedByDescending { it.reclaimableBytes }
  }

  private fun detectExactSha256(
    active: List<IndexedDocument>,
    assigned: MutableSet<DocumentId>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val byHash = active.filter { !it.metadata.sha256.isNullOrBlank() }.groupBy { it.metadata.sha256 }
    for ((_, members) in byHash) {
      if (members.size >= 2) {
        val metas = members.map { it.metadata }
        val keep = pickPreferredKeep(metas)
        groups.add(DuplicateGroup(DuplicateKind.EXACT, keep.id, metas, similarity = 1.0f))
        metas.forEach { assigned.add(it.id) }
      }
    }
  }

  private fun detectPerceptualImageDuplicates(
    active: List<IndexedDocument>,
    assigned: MutableSet<DocumentId>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val images = active.filter {
      it.metadata.id !in assigned &&
        it.metadata.type == DocumentType.IMAGE &&
        it.metadata.dHash != null
    }
    val visited = mutableSetOf<DocumentId>()
    for (i in images.indices) {
      val seed = images[i]
      val seedHash = seed.metadata.dHash
      if (seed.metadata.id !in visited && seedHash != null) {
        val cluster = mutableListOf(seed.metadata)
        visited.add(seed.metadata.id)
        var maxDistance = 0
        for (j in i + 1 until images.size) {
          val other = images[j]
          val otherHash = other.metadata.dHash
          if (other.metadata.id !in visited && otherHash != null) {
            val dist = DHashCalculator.hammingDistance(seedHash, otherHash)
            if (dist <= MAX_DHASH_DISTANCE) {
              cluster.add(other.metadata)
              visited.add(other.metadata.id)
              maxDistance = maxOf(maxDistance, dist)
            }
          }
        }
        if (cluster.size >= 2) {
          val keep = pickPreferredImageKeep(cluster)
          val sim = (1f - maxDistance / 64f).coerceIn(0f, 1f)
          groups.add(DuplicateGroup(DuplicateKind.NEAR, keep.id, cluster, similarity = sim))
          cluster.forEach { assigned.add(it.id) }
        }
      }
    }
  }

  private fun detectVersionChains(
    active: List<IndexedDocument>,
    assigned: MutableSet<DocumentId>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val remaining = active.filter { it.metadata.id !in assigned }
    val byBaseName = remaining.groupBy { normalizeVersionBaseName(it.metadata.displayName) }
    for ((base, candidates) in byBaseName) {
      if (base.length >= MIN_VERSION_BASE_LEN && candidates.size >= 2) {
        // Verify candidates share real content similarity (or same parent folder) so unrelated
        // generic files like `Documents/receipt.pdf` and `WhatsApp/receipt (1).pdf` don't merge.
        val verified = filterContentRelated(candidates)
        if (verified.size >= 2) {
          val metas = verified.map { it.metadata }
          val keep = metas.maxBy { it.lastModifiedEpochMillis }
          groups.add(DuplicateGroup(DuplicateKind.VERSION_CHAIN, keep.id, metas, similarity = 0.9f))
          metas.forEach { assigned.add(it.id) }
        }
      }
    }
  }

  private fun filterContentRelated(candidates: List<IndexedDocument>): List<IndexedDocument> {
    val withVec = candidates.filter { it.documentVector != null }
    if (withVec.size < 2) return emptyList()
    val seed = withVec.maxBy { it.metadata.lastModifiedEpochMillis }
    val seedVec = requireNotNull(seed.documentVector)
    return withVec.filter { candidate ->
      candidate === seed ||
        VectorMath.cosineSimilarity(seedVec, requireNotNull(candidate.documentVector)) >= VERSION_CHAIN_MIN_COSINE
    }
  }

  private fun detectSemanticNearDuplicates(
    active: List<IndexedDocument>,
    assigned: MutableSet<DocumentId>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val candidates = active.filter {
      it.metadata.id !in assigned &&
        it.documentVector != null &&
        it.metadata.type != DocumentType.IMAGE
    }
    val visited = mutableSetOf<DocumentId>()
    for (i in candidates.indices) {
      val seed = candidates[i]
      val seedVec = seed.documentVector
      if (seed.metadata.id !in visited && seedVec != null) {
        val cluster = mutableListOf(seed.metadata)
        visited.add(seed.metadata.id)
        var minSim = 1.0f
        for (j in i + 1 until candidates.size) {
          val other = candidates[j]
          val otherVec = other.documentVector
          if (other.metadata.id !in visited && otherVec != null) {
            val sim = VectorMath.cosineSimilarity(seedVec, otherVec)
            if (sim >= NEAR_DUPLICATE_COSINE_THRESHOLD &&
              numbersAndMonthsMatch(seed.extractedNumbers, other.extractedNumbers)
            ) {
              cluster.add(other.metadata)
              visited.add(other.metadata.id)
              minSim = minOf(minSim, sim)
            }
          }
        }
        if (cluster.size >= 2) {
          val keep = pickPreferredKeep(cluster)
          groups.add(DuplicateGroup(DuplicateKind.NEAR, keep.id, cluster, similarity = minSim.coerceIn(0f, 1f)))
          cluster.forEach { assigned.add(it.id) }
        }
      }
    }
  }

  private fun pickPreferredKeep(members: List<DocumentMetadata>): DocumentMetadata =
    members.sortedWith(
      compareBy<DocumentMetadata> { rootPriority(it.scanRoot) }
        .thenByDescending { it.lastModifiedEpochMillis }
        .thenByDescending { it.sizeBytes },
    ).first()

  private fun pickPreferredImageKeep(members: List<DocumentMetadata>): DocumentMetadata =
    members.sortedWith(
      compareByDescending<DocumentMetadata> { it.pixelCount ?: 0L }
        .thenByDescending { it.sizeBytes }
        .thenBy { rootPriority(it.scanRoot) }
        .thenByDescending { it.lastModifiedEpochMillis },
    ).first()

  private fun rootPriority(root: ScanRoot): Int = when (root) {
    ScanRoot.DOCUMENTS -> 0
    ScanRoot.SCREENSHOTS, ScanRoot.DCIM_SCREENSHOTS -> 1
    ScanRoot.DOWNLOAD -> 2
    ScanRoot.WHATSAPP_DOCUMENTS, ScanRoot.WHATSAPP_IMAGES -> 3
    ScanRoot.TELEGRAM_DOCUMENTS, ScanRoot.TELEGRAM_IMAGES -> 4
  }

  internal companion object {
    const val MAX_DHASH_DISTANCE = 8
    const val NEAR_DUPLICATE_COSINE_THRESHOLD = 0.94f
    const val VERSION_CHAIN_MIN_COSINE = 0.70f
    private const val MIN_VERSION_BASE_LEN = 4

    private val VERSION_SUFFIX_REGEX = Regex(
      "(?i)(?:[\\s_-]*(?:\\(\\d+\\)|copy(?:\\s*\\d+)?|final(?:\\s*v?\\d+)?|draft(?:\\s*\\d+)?|" +
        "v\\d+(?:\\.\\d+)?|rev\\d+|signed|updated))+$",
    )
    private val NUMBER_AND_MONTH_REGEX = Regex(
      "(?i)(?:\\b\\d+(?:[.,]\\d+)*\\b|\\b(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|" +
        "jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\b)",
    )

    fun normalizeVersionBaseName(displayName: String): String {
      val stem = displayName.substringBeforeLast('.').lowercase(Locale.US).trim()
      val stripped = VERSION_SUFFIX_REGEX.replace(stem, "").trim()
      return stripped.replace(Regex("[\\s_-]+"), " ")
    }

    /**
     * Extracts normalized numbers AND month tokens so fixed-amount recurring monthly bills
     * (e.g., `$2,450.00` for `"January 1, 2026"` vs `"February 1, 2026"`) remain distinct.
     */
    fun extractDistinctiveNumbers(text: String): Set<String> =
      NUMBER_AND_MONTH_REGEX.findAll(text)
        .map { it.value.lowercase(Locale.US).replace(",", "") }
        .toSet()

    fun numbersAndMonthsMatch(a: Set<String>, b: Set<String>): Boolean {
      if (a.isEmpty() || b.isEmpty()) return false
      val intersection = (a intersect b).size.toFloat()
      val union = (a union b).size.toFloat()
      return (intersection / union) >= 0.85f
    }
  }
}
