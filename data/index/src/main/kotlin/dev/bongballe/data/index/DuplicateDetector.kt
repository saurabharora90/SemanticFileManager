package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.DHashCalculator
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.zacsweers.metro.Inject
import java.util.Locale

/**
 * Multi-signal duplicate detector:
 * 1. Exact binary duplicates via SHA-256.
 * 2. Perceptual image/screenshot duplicates via 64-bit dHash (resilient to resolution/compression
 *    changes; recommends keeping the highest-resolution copy).
 * 3. Filename version chains (`lease.pdf`, `lease-final.pdf`, `lease (1).pdf`).
 * 4. Near-duplicate semantic matches guarded by matching key numbers/amounts.
 */
@Inject
internal class DuplicateDetector {

  internal fun detect(
    documents: List<IndexedDocument>,
    nearDuplicateCosineThreshold: Float = DEFAULT_NEAR_COSINE_THRESHOLD,
    maxDHashDistance: Int = DEFAULT_MAX_DHASH_DISTANCE,
  ): List<DuplicateGroup> {
    val active = documents.filter { !it.metadata.isTrashed }
    if (active.size < 2) return emptyList()

    val groups = mutableListOf<DuplicateGroup>()
    val alreadyGrouped = HashSet<DocumentId>()

    // 1. Exact SHA-256 duplicates.
    active
      .filter { !it.metadata.sha256.isNullOrBlank() }
      .groupBy { it.metadata.sha256!! }
      .values
      .filter { it.size >= 2 }
      .forEach { cluster ->
        val metas = cluster.map { it.metadata }
        val keep = pickBestToKeep(metas)
        groups.add(DuplicateGroup(DuplicateKind.EXACT, keep.id, metas, similarity = 1.0f))
        metas.forEach { alreadyGrouped.add(it.id) }
      }

    // 2. Perceptual image duplicates via dHash (catches resolution & compression copies).
    val remainingImages = active.filter {
      it.metadata.id !in alreadyGrouped &&
        it.metadata.type == DocumentType.IMAGE &&
        it.metadata.dHash != null
    }
    for (cluster in clusterByRelation(remainingImages) { a, b ->
      DHashCalculator.hammingDistance(a.metadata.dHash!!, b.metadata.dHash!!) <= maxDHashDistance
    }) {
      val metas = cluster.map { it.metadata }
      val keep = pickBestToKeep(metas)
      val maxDist = cluster.maxOf { item ->
        DHashCalculator.hammingDistance(keep.dHash!!, item.metadata.dHash!!)
      }
      val similarity = (1f - (maxDist / 64f)).coerceIn(0f, 1f)
      groups.add(DuplicateGroup(DuplicateKind.NEAR, keep.id, metas, similarity = similarity))
      metas.forEach { alreadyGrouped.add(it.id) }
    }

    // 3. Version chains by normalized stem + extension.
    val remainingForVersions = active.filter { it.metadata.id !in alreadyGrouped }
    remainingForVersions
      .groupBy { versionChainKey(it.metadata.displayName) }
      .values
      .filter { it.size >= 2 }
      .forEach { cluster ->
        val metas = cluster.map { it.metadata }
        val keep = pickBestToKeep(metas)
        groups.add(DuplicateGroup(DuplicateKind.VERSION_CHAIN, keep.id, metas, similarity = 0.95f))
        metas.forEach { alreadyGrouped.add(it.id) }
      }

    // 4. Semantic near-duplicates guarded by matching extracted numbers/amounts.
    val remainingVectorDocs = active.filter {
      it.metadata.id !in alreadyGrouped && it.documentVector != null
    }
    for (cluster in clusterByRelation(remainingVectorDocs) { a, b ->
      val cosine = VectorMath.cosineSimilarity(a.documentVector!!, b.documentVector!!)
      cosine >= nearDuplicateCosineThreshold && numbersMatch(a.extractedNumbers, b.extractedNumbers)
    }) {
      val metas = cluster.map { it.metadata }
      val keep = pickBestToKeep(metas)
      groups.add(
        DuplicateGroup(
          kind = DuplicateKind.NEAR,
          suggestedKeepId = keep.id,
          members = metas,
          similarity = nearDuplicateCosineThreshold,
        ),
      )
      metas.forEach { alreadyGrouped.add(it.id) }
    }

    return groups.sortedByDescending { it.reclaimableBytes }
  }

  internal fun extractSignificantNumbers(text: String): Set<String> =
    NUMBER_REGEX.findAll(text)
      .map { it.value.replace(",", "") }
      .toSet()

  internal fun versionChainKey(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    var stem = fileName.substringBeforeLast('.', fileName).lowercase(Locale.US).trim()
    while (true) {
      val stripped = VERSION_SUFFIX_REGEX.replace(stem, "").trim()
      if (stripped == stem || stripped.isEmpty()) break
      stem = stripped
    }
    return "$stem.$ext"
  }

  private fun numbersMatch(a: Set<String>, b: Set<String>): Boolean {
    if (a.isEmpty() && b.isEmpty()) return true
    if (a.isEmpty() || b.isEmpty()) return false
    return a == b
  }

  private fun pickBestToKeep(members: List<DocumentMetadata>): DocumentMetadata =
    members.maxWith(
      compareBy<DocumentMetadata>(
        { it.pixelCount ?: 0L },
        { it.lastModifiedEpochMillis },
        { it.sizeBytes },
        { -it.displayName.length },
      ),
    )

  private fun <T> clusterByRelation(items: List<T>, related: (T, T) -> Boolean): List<List<T>> {
    if (items.size < 2) return emptyList()
    val parent = IntArray(items.size) { it }
    fun find(x: Int): Int {
      var cur = x
      while (parent[cur] != cur) {
        parent[cur] = parent[parent[cur]]
        cur = parent[cur]
      }
      return cur
    }
    for (i in items.indices) {
      for (j in i + 1 until items.size) {
        if (related(items[i], items[j])) {
          val ri = find(i)
          val rj = find(j)
          if (ri != rj) parent[rj] = ri
        }
      }
    }
    return items.indices
      .groupBy { find(it) }
      .values
      .filter { it.size >= 2 }
      .map { indices -> indices.map { items[it] } }
  }

  private companion object {
    const val DEFAULT_NEAR_COSINE_THRESHOLD = 0.95f
    const val DEFAULT_MAX_DHASH_DISTANCE = 6
    val NUMBER_REGEX = Regex("\\d+(?:,\\d{3})*(?:\\.\\d+)?")
    val VERSION_SUFFIX_REGEX = Regex(
      "(?:\\s*\\(\\d+\\)|[-_\\s]+(?:final|copy|draft|rev|v\\d+)(?:[-_\\s]+\\d{1,2})?)+$",
    )
  }
}
