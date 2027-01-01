package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.DHashCalculator
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Detects exact duplicates (SHA-256), perceptual image duplicates (`dHash` keeping highest
 * resolution), content-verified version chains, and month/number-guarded semantic near-duplicates.
 */
internal class DuplicateDetector {

  fun detect(documents: List<IndexedDocument>): List<DuplicateGroup> {
    val active = documents.filter { !it.metadata.isTrashed }.distinctBy { it.metadata.id }
    if (active.size < 2) return emptyList()

    val buckets = buildExactBuckets(active)
    val groups = mutableListOf<DuplicateGroup>()
    val emitted = mutableSetOf<Int>()

    detectPerceptualImageClusters(buckets, emitted, groups)
    detectVersionChainClusters(buckets, emitted, groups)
    detectSemanticNearDuplicateClusters(buckets, emitted, groups)
    emitRemainingExactBuckets(buckets, emitted, groups)

    return groups.sortedWith(
      compareByDescending<DuplicateGroup> { it.reclaimableBytes }
        .thenBy { it.suggestedKeepId.relativePath },
    )
  }

  private fun buildExactBuckets(active: List<IndexedDocument>): List<ExactBucket> {
    val grouped = mutableListOf<List<IndexedDocument>>()
    val byHash = LinkedHashMap<String, MutableList<IndexedDocument>>()
    for (doc in active) {
      val sha = doc.metadata.sha256
      if (sha.isNullOrBlank()) {
        grouped.add(listOf(doc))
      } else {
        byHash.getOrPut(sha) { mutableListOf() }.add(doc)
      }
    }
    grouped.addAll(byHash.values)
    return grouped.mapIndexed { index, members ->
      val isImage = members.any { it.metadata.type == DocumentType.IMAGE }
      val representativeMeta = if (isImage) {
        pickPreferredImageKeep(members.map { it.metadata })
      } else {
        pickPreferredKeep(members.map { it.metadata })
      }
      val representative = members.first { it.metadata.id == representativeMeta.id }
      ExactBucket(
        index = index,
        members = members,
        isImage = isImage,
        representative = representative,
        parentFolders = members.mapTo(LinkedHashSet()) { it.metadata.parentFolder },
        dHash = members.firstNotNullOfOrNull { it.metadata.dHash },
        documentVector = members.firstNotNullOfOrNull { it.documentVector },
        extractedNumbers = members.flatMapTo(LinkedHashSet()) { it.extractedNumbers },
      )
    }
  }

  private fun detectPerceptualImageClusters(
    buckets: List<ExactBucket>,
    emitted: MutableSet<Int>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val candidates = buckets
      .filter { it.index !in emitted && it.isImage && it.dHash != null }
      .sortedWith(
        compareByDescending<ExactBucket> { it.representative.metadata.pixelCount ?: 0L }
          .thenByDescending { it.representative.metadata.sizeBytes }
          .thenBy { pathPriority(it.representative.metadata.id.relativePath) }
          .thenByDescending { it.representative.metadata.lastModifiedEpochMillis }
          .thenBy { it.representative.metadata.id.relativePath },
      )
    if (candidates.size < 2) return

    // 9 disjoint bands (8x7 + 1x8 = 64 bits) guarantee by pigeonhole principle that any pair with
    // Hamming distance <= MAX_DHASH_DISTANCE (8) collides in at least one band.
    val bandTables = Array(DHASH_BAND_COUNT) { HashMap<Int, MutableList<Int>>() }
    for (idx in candidates.indices) {
      val hash = candidates[idx].dHash ?: continue
      for (band in 0 until DHASH_BAND_COUNT) {
        bandTables[band].getOrPut(dHashBand(hash, band)) { mutableListOf() }.add(idx)
      }
    }

    val visited = BooleanArray(candidates.size)
    val seenStamp = IntArray(candidates.size)
    var stamp = 0
    val matches = mutableListOf<Int>()
    for (i in candidates.indices) {
      val seed = candidates[i]
      val seedHash = seed.dHash
      if (!visited[i] && seedHash != null) {
        visited[i] = true
        stamp++
        matches.clear()
        for (band in 0 until DHASH_BAND_COUNT) {
          val bucket = bandTables[band][dHashBand(seedHash, band)] ?: continue
          for (j in bucket) {
            if (j > i && !visited[j] && seenStamp[j] != stamp) {
              seenStamp[j] = stamp
              val otherHash = candidates[j].dHash ?: continue
              if (DHashCalculator.hammingDistance(seedHash, otherHash) <= MAX_DHASH_DISTANCE) {
                matches.add(j)
              }
            }
          }
        }
        if (matches.isNotEmpty()) {
          matches.sort()
          val cluster = ArrayList<ExactBucket>(matches.size + 1)
          cluster.add(seed)
          var maxDistance = 0
          for (j in matches) {
            val other = candidates[j]
            val otherHash = other.dHash ?: continue
            cluster.add(other)
            visited[j] = true
            maxDistance = maxOf(maxDistance, DHashCalculator.hammingDistance(seedHash, otherHash))
          }
          val allMetas = cluster.flatMap { bucket -> bucket.members.map { it.metadata } }
          val keep = pickPreferredImageKeep(allMetas)
          val sim = (1f - maxDistance / 64f).coerceIn(0f, 1f)
          groups.add(DuplicateGroup(DuplicateKind.NEAR, keep.id, allMetas, similarity = sim))
          cluster.forEach { emitted.add(it.index) }
        }
      }
    }
  }

  private fun dHashBand(hash: Long, band: Int): Int =
    if (band < 8) {
      ((hash ushr (band * 7)) and 0x7FL).toInt()
    } else {
      ((hash ushr 56) and 0xFFL).toInt()
    }

  private fun detectVersionChainClusters(
    buckets: List<ExactBucket>,
    emitted: MutableSet<Int>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val remaining = buckets.filter { it.index !in emitted && !it.isImage }
    val byBaseName = remaining.groupBy { normalizeVersionBaseName(it.representative.metadata.displayName) }
    for ((base, candidates) in byBaseName) {
      if (base.length >= MIN_VERSION_BASE_LEN && candidates.size >= 2) {
        // Verify candidates share real content similarity when vectors exist, or share a member
        // parent folder when vectors are absent (keyword-only mode or metadata-only files).
        for (verified in groupContentRelatedBuckets(candidates)) {
          if (verified.size >= 2) {
            val allMetas = verified.flatMap { bucket -> bucket.members.map { it.metadata } }
            val keep = allMetas.sortedWith(
              compareByDescending<DocumentMetadata> { it.lastModifiedEpochMillis }
                .thenBy { pathPriority(it.id.relativePath) }
                .thenBy { it.id.relativePath },
            ).first()
            groups.add(DuplicateGroup(DuplicateKind.VERSION_CHAIN, keep.id, allMetas, similarity = 0.9f))
            verified.forEach { emitted.add(it.index) }
          }
        }
      }
    }
  }

  private fun groupContentRelatedBuckets(candidates: List<ExactBucket>): List<List<ExactBucket>> {
    val groups = mutableListOf<List<ExactBucket>>()
    val withVec = candidates
      .filter { it.documentVector != null }
      .sortedWith(
        compareByDescending<ExactBucket> { bucket -> bucket.members.maxOf { it.metadata.lastModifiedEpochMillis } }
          .thenBy { pathPriority(it.representative.metadata.id.relativePath) }
          .thenBy { it.representative.metadata.id.relativePath },
      )
    val visited = BooleanArray(withVec.size)
    for (i in withVec.indices) {
      if (visited[i]) continue
      val seed = withVec[i]
      val seedVec = requireNotNull(seed.documentVector)
      val matched = mutableListOf(seed)
      visited[i] = true
      for (j in i + 1 until withVec.size) {
        if (visited[j]) continue
        val other = withVec[j]
        val otherVec = requireNotNull(other.documentVector)
        if (VectorMath.cosineSimilarity(seedVec, otherVec) >= VERSION_CHAIN_MIN_COSINE) {
          matched.add(other)
          visited[j] = true
        }
      }
      if (matched.size >= 2) {
        groups.add(matched)
      }
    }
    val withoutVec = candidates.filter { it.documentVector == null }
    if (withoutVec.size >= 2) {
      groups.addAll(groupBucketsBySharedFolder(withoutVec))
    }
    return groups
  }

  private fun groupBucketsBySharedFolder(candidates: List<ExactBucket>): List<List<ExactBucket>> {
    val visited = mutableSetOf<Int>()
    val components = mutableListOf<List<ExactBucket>>()
    for (start in candidates) {
      if (start.index in visited) continue
      val component = mutableListOf<ExactBucket>()
      val queue = ArrayDeque<ExactBucket>()
      queue.add(start)
      visited.add(start.index)
      while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        component.add(current)
        for (other in candidates) {
          if (other.index in visited) continue
          if (current.parentFolders.any { it in other.parentFolders }) {
            visited.add(other.index)
            queue.add(other)
          }
        }
      }
      if (component.size >= 2) {
        components.add(component)
      }
    }
    return components
  }

  private fun detectSemanticNearDuplicateClusters(
    buckets: List<ExactBucket>,
    emitted: MutableSet<Int>,
    groups: MutableList<DuplicateGroup>,
  ) {
    val candidates = buckets
      .filter { it.index !in emitted && !it.isImage && it.documentVector != null && it.extractedNumbers.isNotEmpty() }
      .sortedWith(
        compareBy<ExactBucket> { pathPriority(it.representative.metadata.id.relativePath) }
          .thenByDescending { it.representative.metadata.lastModifiedEpochMillis }
          .thenByDescending { it.representative.metadata.sizeBytes }
          .thenBy { it.representative.metadata.id.relativePath },
      )
    if (candidates.size < 2) return

    val invertedIndex = HashMap<String, MutableList<Int>>()
    for (idx in candidates.indices) {
      for (token in candidates[idx].extractedNumbers) {
        invertedIndex.getOrPut(token) { mutableListOf() }.add(idx)
      }
    }

    val visited = BooleanArray(candidates.size)
    val overlapCounts = IntArray(candidates.size)
    val touchedStamp = IntArray(candidates.size)
    val touched = mutableListOf<Int>()
    var stamp = 0

    for (i in candidates.indices) {
      val seed = candidates[i]
      val seedVec = seed.documentVector
      if (!visited[i] && seedVec != null) {
        val seedNums = seed.extractedNumbers
        visited[i] = true
        stamp++
        touched.clear()

        for (token in seedNums) {
          val postings = invertedIndex[token] ?: continue
          for (j in postings) {
            if (j > i && !visited[j]) {
              if (touchedStamp[j] != stamp) {
                touchedStamp[j] = stamp
                overlapCounts[j] = 1
                touched.add(j)
              } else {
                overlapCounts[j]++
              }
            }
          }
        }
        if (touched.isNotEmpty()) {
          touched.sort()
          val cluster = mutableListOf(seed)
          var minSim = 1.0f
          for (j in touched) {
            val other = candidates[j]
            val otherNums = other.extractedNumbers
            val minCount = minOf(seedNums.size, otherNums.size)
            val maxCount = maxOf(seedNums.size, otherNums.size)
            val overlap = overlapCounts[j]
            val union = seedNums.size + otherNums.size - overlap
            val otherVec = other.documentVector
            if (
              otherVec != null &&
              minCount.toFloat() >= NEAR_DUPLICATE_JACCARD_THRESHOLD * maxCount.toFloat() &&
              union > 0 &&
              overlap.toFloat() / union.toFloat() >= NEAR_DUPLICATE_JACCARD_THRESHOLD
            ) {
              val sim = VectorMath.cosineSimilarity(seedVec, otherVec)
              if (sim >= NEAR_DUPLICATE_COSINE_THRESHOLD) {
                cluster.add(other)
                visited[j] = true
                minSim = minOf(minSim, sim)
              }
            }
          }
          if (cluster.size >= 2) {
            val allMetas = cluster.flatMap { bucket -> bucket.members.map { it.metadata } }
            val keep = pickPreferredKeep(allMetas)
            groups.add(DuplicateGroup(DuplicateKind.NEAR, keep.id, allMetas, similarity = minSim.coerceIn(0f, 1f)))
            cluster.forEach { emitted.add(it.index) }
          }
        }
      }
    }
  }

  private fun emitRemainingExactBuckets(
    buckets: List<ExactBucket>,
    emitted: MutableSet<Int>,
    groups: MutableList<DuplicateGroup>,
  ) {
    for (bucket in buckets) {
      if (bucket.index !in emitted && bucket.members.size >= 2) {
        val metas = bucket.members.map { it.metadata }
        val keep = pickPreferredKeep(metas)
        groups.add(DuplicateGroup(DuplicateKind.EXACT, keep.id, metas, similarity = 1.0f))
        emitted.add(bucket.index)
      }
    }
  }

  private fun pickPreferredKeep(members: List<DocumentMetadata>): DocumentMetadata =
    members.sortedWith(
      compareBy<DocumentMetadata> { pathPriority(it.id.relativePath) }
        .thenByDescending { it.lastModifiedEpochMillis }
        .thenByDescending { it.sizeBytes }
        .thenBy { it.id.relativePath },
    ).first()

  private fun pickPreferredImageKeep(members: List<DocumentMetadata>): DocumentMetadata =
    members.sortedWith(
      compareByDescending<DocumentMetadata> { it.pixelCount ?: 0L }
        .thenByDescending { it.sizeBytes }
        .thenBy { pathPriority(it.id.relativePath) }
        .thenByDescending { it.lastModifiedEpochMillis }
        .thenBy { it.id.relativePath },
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

  private class ExactBucket(
    val index: Int,
    val members: List<IndexedDocument>,
    val isImage: Boolean,
    val representative: IndexedDocument,
    val parentFolders: Set<String>,
    val dHash: Long?,
    val documentVector: FloatArray?,
    val extractedNumbers: Set<String>,
  )

  internal companion object {
    const val MAX_DHASH_DISTANCE = 8
    const val NEAR_DUPLICATE_COSINE_THRESHOLD = 0.94f
    const val VERSION_CHAIN_MIN_COSINE = 0.70f
    private const val NEAR_DUPLICATE_JACCARD_THRESHOLD = 0.85f
    private const val DHASH_BAND_COUNT = 9
    private const val MIN_VERSION_BASE_LEN = 4

    private val VERSION_SUFFIX_REGEX = Regex(
      "(?i)(?:[\\s_-]*(?:\\(\\d+\\)|copy(?:\\s*\\d+)?|final(?:\\s*v?\\d+)?|draft(?:\\s*\\d+)?|" +
        "v\\d+(?:\\.\\d+)?|rev\\d+|signed|updated))+$",
    )
    private val VERSION_SEPARATOR_REGEX = Regex("[\\s_-]+")
    private val NUMBER_REGEX = Regex("\\b\\d+(?:[.,]\\d+)*\\b")
    private val WORD_TOKEN_REGEX = Regex("[\\p{L}]{3,}")
    private val monthTokenCache = ConcurrentHashMap<String, Set<String>>()

    fun normalizeVersionBaseName(displayName: String): String {
      val stem = displayName.substringBeforeLast('.').lowercase(Locale.ROOT).trim()
      val stripped = VERSION_SUFFIX_REGEX.replace(stem, "").trim()
      return stripped.replace(VERSION_SEPARATOR_REGEX, " ")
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
      val monthTokens = monthTokenCache.computeIfAbsent(locale.toLanguageTag()) { buildMonthTokens(locale) }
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
      val (small, large) = if (a.size <= b.size) a to b else b to a
      if (small.size.toFloat() < NEAR_DUPLICATE_JACCARD_THRESHOLD * large.size.toFloat()) return false
      var intersection = 0
      for (token in small) {
        if (token in large) intersection++
      }
      val union = small.size + large.size - intersection
      return union > 0 && (intersection.toFloat() / union.toFloat()) >= NEAR_DUPLICATE_JACCARD_THRESHOLD
    }
  }
}
