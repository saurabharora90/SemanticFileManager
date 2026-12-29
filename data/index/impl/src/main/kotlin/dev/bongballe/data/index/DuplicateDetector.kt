package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.DHashCalculator
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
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
        // Verify candidates share real content similarity when vectors exist, or share the same
        // parent folder when vectors are absent (keyword-only mode or metadata-only files).
        for (verified in groupContentRelated(candidates)) {
          if (verified.size >= 2) {
            val metas = verified.map { it.metadata }
            val keep = metas.maxBy { it.lastModifiedEpochMillis }
            groups.add(DuplicateGroup(DuplicateKind.VERSION_CHAIN, keep.id, metas, similarity = 0.9f))
            metas.forEach { assigned.add(it.id) }
          }
        }
      }
    }
  }

  private fun groupContentRelated(candidates: List<IndexedDocument>): List<List<IndexedDocument>> {
    val withVec = candidates.filter { it.documentVector != null }
    if (withVec.size >= 2) {
      val seed = withVec.maxBy { it.metadata.lastModifiedEpochMillis }
      val seedVec = requireNotNull(seed.documentVector)
      val matched = withVec.filter { candidate ->
        candidate === seed ||
          VectorMath.cosineSimilarity(seedVec, requireNotNull(candidate.documentVector)) >= VERSION_CHAIN_MIN_COSINE
      }
      return if (matched.size >= 2) listOf(matched) else emptyList()
    }
    return candidates
      .groupBy { it.metadata.parentFolder }
      .values
      .filter { it.size >= 2 }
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
      compareBy<DocumentMetadata> { pathPriority(it.id.relativePath) }
        .thenByDescending { it.lastModifiedEpochMillis }
        .thenByDescending { it.sizeBytes },
    ).first()

  private fun pickPreferredImageKeep(members: List<DocumentMetadata>): DocumentMetadata =
    members.sortedWith(
      compareByDescending<DocumentMetadata> { it.pixelCount ?: 0L }
        .thenByDescending { it.sizeBytes }
        .thenBy { pathPriority(it.id.relativePath) }
        .thenByDescending { it.lastModifiedEpochMillis },
    ).first()

  private fun pathPriority(relativePath: String): Int {
    val lower = relativePath.lowercase(Locale.ROOT)
    return when {
      lower.startsWith("android/media/") -> 3
      lower.startsWith("download/") -> 2
      "/screenshots/" in lower -> 1
      else -> 0
    }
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
    private val NUMBER_REGEX = Regex("\\b\\d+(?:[.,]\\d+)*\\b")
    private val WORD_TOKEN_REGEX = Regex("[\\p{L}]{3,}")

    fun normalizeVersionBaseName(displayName: String): String {
      val stem = displayName.substringBeforeLast('.').lowercase(Locale.ROOT).trim()
      val stripped = VERSION_SUFFIX_REGEX.replace(stem, "").trim()
      return stripped.replace(Regex("[\\s_-]+"), " ")
    }

    /**
     * Extracts normalized numbers AND localized month tokens so fixed-amount recurring monthly
     * bills (e.g., `2,450.00` for `"January 1, 2026"` vs `"February 1, 2026"`) remain distinct.
     */
    fun extractDistinctiveNumbers(
      text: String,
      locale: Locale = Locale.getDefault(),
    ): Set<String> {
      val result = LinkedHashSet<String>()
      for (match in NUMBER_REGEX.findAll(text)) {
        result.add(match.value.replace(",", ""))
      }
      val monthTokens = buildMonthTokens(locale)
      for (match in WORD_TOKEN_REGEX.findAll(text)) {
        val token = match.value.lowercase(Locale.ROOT)
        if (token in monthTokens) {
          result.add(token)
        }
      }
      return result
    }

    private fun buildMonthTokens(locale: Locale): Set<String> {
      val tokens = HashSet<String>()
      val styles = arrayOf(
        java.time.format.TextStyle.FULL,
        java.time.format.TextStyle.SHORT,
        java.time.format.TextStyle.FULL_STANDALONE,
        java.time.format.TextStyle.SHORT_STANDALONE,
      )
      for (loc in listOf(Locale.ENGLISH, locale)) {
        for (month in java.time.Month.entries) {
          for (style in styles) {
            val name = month.getDisplayName(style, loc).trimEnd('.').lowercase(Locale.ROOT)
            if (name.length >= 3) {
              tokens.add(name)
            }
          }
        }
      }
      tokens.add("sept")
      return tokens
    }

    fun numbersAndMonthsMatch(a: Set<String>, b: Set<String>): Boolean {
      if (a.isEmpty() || b.isEmpty()) return false
      val intersection = (a intersect b).size.toFloat()
      val union = (a union b).size.toFloat()
      return (intersection / union) >= 0.85f
    }
  }
}
