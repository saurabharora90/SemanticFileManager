package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import java.util.Locale
import logcat.LogPriority
import logcat.logcat

internal interface DossierClusterer {
  fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier>
}

/**
 * Embedding-first agglomerative dossier clusterer using a cached `N x N` cosine-similarity matrix
 * with `O(N)` UPGMA updates per merge (`O(N^2 * D)` total, well under `< 200 ms` at `N = 500`).
 *
 * Documents that do not join an embedding cluster (for example on devices falling back to
 * `DeterministicHashEmbedder`) fall back to deterministic life-domain category grouping
 * (Apartment, Taxes, Car, Health, Travel). User-pinned, user-renamed, and user-merged dossiers are
 * preserved across re-indexes even as membership grows.
 */
internal class EmbeddingDossierClusterer(
  private val mergeThreshold: Float = DEFAULT_MERGE_THRESHOLD,
  private val minClusterSize: Int = DEFAULT_MIN_CLUSTER_SIZE,
) : DossierClusterer {

  override fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier> {
    if (documents.isEmpty()) return emptyList()

    val activeDocIds = documents.map { it.metadata.id }.toSet()
    val docsById = documents.associateBy { it.metadata.id }

    val embeddingClusters = clusterByEmbeddings(documents)
    val clusteredIds = embeddingClusters.flatten().toSet()

    val unclusteredDocs = documents.filter { it.metadata.id !in clusteredIds }
    val fallbackClusters = clusterByCategoryFallback(unclusteredDocs, chunksByDoc)

    val allCandidateClusters = embeddingClusters + fallbackClusters
    val reconciled = reconcileWithExisting(
      candidateClusters = allCandidateClusters,
      docsById = docsById,
      chunksByDoc = chunksByDoc,
      existingDossiers = existingDossiers,
      activeDocIds = activeDocIds,
    )
    logcat(LogPriority.DEBUG) {
      "Dossier clustering complete: docs=${documents.size}, embeddingClusters=${embeddingClusters.size}, " +
        "fallbackClusters=${fallbackClusters.size}, finalDossiers=${reconciled.size}"
    }
    return reconciled
  }

  private fun clusterByEmbeddings(documents: List<IndexedDocument>): List<List<DocumentId>> {
    val embedded = documents.filter { it.documentVector != null }
    val n = embedded.size
    if (n < minClusterSize) return emptyList()

    val vectors = Array(n) { i -> VectorMath.l2Normalize(checkNotNull(embedded[i].documentVector)) }
    val simMatrix = FloatArray(n * n)
    val bestNeighbor = IntArray(n) { -1 }
    val bestSim = FloatArray(n) { Float.NEGATIVE_INFINITY }

    for (i in 0 until n) {
      val vi = vectors[i]
      val rowOffset = i * n
      for (j in i + 1 until n) {
        val sim = dotProduct(vi, vectors[j])
        simMatrix[rowOffset + j] = sim
        simMatrix[j * n + i] = sim
        if (sim > bestSim[i]) {
          bestSim[i] = sim
          bestNeighbor[i] = j
        }
        if (sim > bestSim[j]) {
          bestSim[j] = sim
          bestNeighbor[j] = i
        }
      }
    }

    val active = BooleanArray(n) { true }
    val sizes = IntArray(n) { 1 }
    val members = Array(n) { i -> mutableListOf(embedded[i].metadata.id) }

    while (true) {
      var bestA = -1
      var bestB = -1
      var maxSim = mergeThreshold

      for (i in 0 until n) {
        if (!active[i]) continue
        val sim = bestSim[i]
        val neighbor = bestNeighbor[i]
        if (neighbor != -1 && active[neighbor] && sim >= maxSim) {
          maxSim = sim
          bestA = minOf(i, neighbor)
          bestB = maxOf(i, neighbor)
        }
      }
      if (bestA == -1 || bestB == -1) break

      val sizeA = sizes[bestA]
      val sizeB = sizes[bestB]
      val combinedSize = sizeA + sizeB
      val rowA = bestA * n
      val rowB = bestB * n

      members[bestA].addAll(members[bestB])
      members[bestB].clear()
      sizes[bestA] = combinedSize
      active[bestB] = false
      bestNeighbor[bestB] = -1
      bestSim[bestB] = Float.NEGATIVE_INFINITY

      // O(N) UPGMA update of cached similarity matrix row/column for merged cluster `bestA`.
      bestNeighbor[bestA] = -1
      bestSim[bestA] = Float.NEGATIVE_INFINITY
      for (k in 0 until n) {
        if (!active[k] || k == bestA) continue
        val updatedSim = (sizeA * simMatrix[rowA + k] + sizeB * simMatrix[rowB + k]) / combinedSize
        simMatrix[rowA + k] = updatedSim
        simMatrix[k * n + bestA] = updatedSim
        if (updatedSim > bestSim[bestA]) {
          bestSim[bestA] = updatedSim
          bestNeighbor[bestA] = k
        }
        if (bestNeighbor[k] == bestA || bestNeighbor[k] == bestB) {
          recomputeBestNeighbor(k, n, active, simMatrix, bestNeighbor, bestSim)
        } else if (updatedSim > bestSim[k]) {
          bestSim[k] = updatedSim
          bestNeighbor[k] = bestA
        }
      }
    }

    return buildList {
      for (i in 0 until n) {
        if (active[i] && members[i].size >= minClusterSize) {
          add(members[i].sortedBy { it.relativePath })
        }
      }
    }
  }

  private fun recomputeBestNeighbor(
    index: Int,
    n: Int,
    active: BooleanArray,
    simMatrix: FloatArray,
    bestNeighbor: IntArray,
    bestSim: FloatArray,
  ) {
    val row = index * n
    var bestIdx = -1
    var bestVal = Float.NEGATIVE_INFINITY
    for (j in 0 until n) {
      if (!active[j] || j == index) continue
      val sim = simMatrix[row + j]
      if (sim > bestVal) {
        bestVal = sim
        bestIdx = j
      }
    }
    bestNeighbor[index] = bestIdx
    bestSim[index] = bestVal
  }

  private fun clusterByCategoryFallback(
    unclustered: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
  ): List<List<DocumentId>> {
    if (unclustered.size < minClusterSize) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<DocumentId>>()
    for (doc in unclustered) {
      val category = detectDominantCategory(doc, chunksByDoc[doc.metadata.id].orEmpty()) ?: continue
      grouped.getOrPut(category) { mutableListOf() }.add(doc.metadata.id)
    }
    return grouped.values
      .filter { it.size >= minClusterSize }
      .map { list -> list.sortedBy { it.relativePath } }
  }

  private fun reconcileWithExisting(
    candidateClusters: List<List<DocumentId>>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
    activeDocIds: Set<DocumentId>,
  ): List<Dossier> {
    val survivingExisting =
      existingDossiers
        .mapNotNull { dossier ->
          val alive = dossier.documentIds.filter { it in activeDocIds }
          if (alive.isEmpty()) null else dossier.copy(documentIds = alive)
        }
        .sortedWith(compareByDescending<Dossier> { it.isPinned }.thenByDescending { it.isUserRenamed })

    val matchedExistingIds = HashSet<String>()
    val result = mutableListOf<Dossier>()

    for (cluster in candidateClusters) {
      val clusterSet = cluster.toSet()
      val matched = findBestExistingMatch(clusterSet, survivingExisting, matchedExistingIds)
      if (matched != null) {
        matchedExistingIds.add(matched.id)
        val mergedDocs =
          (matched.documentIds + cluster)
            .distinct()
            .filter { it in activeDocIds }
            .sortedBy { it.relativePath }
        val resolvedName =
          if (matched.isUserRenamed) {
            matched.name
          } else {
            deriveClusterName(mergedDocs, docsById, chunksByDoc)
          }
        result.add(
          matched.copy(
            name = resolvedName,
            documentIds = mergedDocs,
          ),
        )
      } else {
        val name = deriveClusterName(cluster, docsById, chunksByDoc)
        val stableId = "dossier:${stableSlug(name)}:${cluster.first().relativePath.hashCode().toUInt().toString(16)}"
        result.add(
          Dossier(
            id = stableId,
            name = name,
            documentIds = cluster,
          ),
        )
      }
    }

    // Always preserve unmatched user-pinned or user-renamed dossiers with surviving documents.
    for (existing in survivingExisting) {
      if (existing.id in matchedExistingIds) continue
      if (existing.isPinned || existing.isUserRenamed) {
        result.add(existing)
      }
    }

    return result.sortedWith(
      compareByDescending<Dossier> { it.isPinned }
        .thenByDescending { it.documentIds.size }
        .thenBy { it.name.lowercase(Locale.US) },
    )
  }

  private fun findBestExistingMatch(
    clusterSet: Set<DocumentId>,
    existingDossiers: List<Dossier>,
    alreadyMatchedIds: Set<String>,
  ): Dossier? {
    var bestMatch: Dossier? = null
    var bestScore = EXISTING_MATCH_MIN_OVERLAP
    for (existing in existingDossiers) {
      if (existing.id !in alreadyMatchedIds) {
        val existingSet = existing.documentIds.toSet()
        val intersection = existingSet.count { it in clusterSet }
        if (intersection > 0) {
          // Containment handles dossiers that grew as new related documents were indexed.
          val existingContainment = intersection.toFloat() / existingSet.size.toFloat()
          val candidateContainment = intersection.toFloat() / clusterSet.size.toFloat()
          val score = maxOf(existingContainment, candidateContainment)
          if (score >= bestScore) {
            bestScore = score
            bestMatch = existing
          }
        }
      }
    }
    return bestMatch
  }

  private fun deriveClusterName(
    docIds: List<DocumentId>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
  ): String {
    val categoryVotes = HashMap<String, Int>()
    for (id in docIds) {
      val doc = docsById[id]
      val cat = doc?.let { detectDominantCategory(it, chunksByDoc[id].orEmpty()) }
      if (cat != null) {
        categoryVotes[cat] = (categoryVotes[cat] ?: 0) + 1
      }
    }
    val topCategory = categoryVotes.maxByOrNull { it.value }
    if (topCategory != null && topCategory.value * 2 >= docIds.size) {
      return topCategory.key
    }

    val tokenDocCounts = HashMap<String, Int>()
    for (id in docIds) {
      val name = docsById[id]?.metadata?.displayName ?: id.relativePath
      val uniqueTokens =
        TOKEN_REGEX.findAll(name.lowercase(Locale.US))
          .map { it.value }
          .filter { it.length >= 3 && it !in NAME_STOPWORDS && !it.all(Char::isDigit) }
          .toSet()
      for (token in uniqueTokens) {
        tokenDocCounts[token] = (tokenDocCounts[token] ?: 0) + 1
      }
    }
    val topTokens =
      tokenDocCounts.entries
        .filter { it.value >= 2 }
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(2)
        .map { entry -> entry.key.replaceFirstChar { it.titlecase(Locale.US) } }

    return if (topTokens.isNotEmpty()) {
      topTokens.joinToString(" ")
    } else {
      val fallback = docsById[docIds.first()]?.metadata?.displayName?.substringBeforeLast('.') ?: "Documents"
      fallback.ifBlank { "Documents" }
    }
  }

  private fun detectDominantCategory(
    doc: IndexedDocument,
    chunks: List<IndexedChunk>,
  ): String? {
    val combined = buildString {
      append(doc.metadata.displayName)
      append(' ')
      chunks.take(2).forEach {
        append(it.chunk.text.take(400))
        append(' ')
      }
    }.lowercase(Locale.US)

    var bestCategory: String? = null
    var bestHits = 0
    for ((category, patterns) in CATEGORY_PATTERNS) {
      val hits = patterns.count { pattern -> pattern.containsMatchIn(combined) }
      if (hits > bestHits) {
        bestHits = hits
        bestCategory = category
      }
    }
    return bestCategory
  }

  private fun dotProduct(a: FloatArray, b: FloatArray): Float {
    var sum = 0.0f
    val len = minOf(a.size, b.size)
    for (i in 0 until len) {
      sum += a[i] * b[i]
    }
    return sum
  }

  private fun stableSlug(name: String): String =
    name.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "dossier" }

  companion object {
    const val DEFAULT_MERGE_THRESHOLD = 0.65f
    const val DEFAULT_MIN_CLUSTER_SIZE = 2
    private const val EXISTING_MATCH_MIN_OVERLAP = 0.5f

    private val TOKEN_REGEX = Regex("[a-z0-9]{3,}")
    private val NAME_STOPWORDS = setOf(
      "pdf", "jpg", "jpeg", "png", "docx", "txt", "doc", "scan", "img", "file",
      "copy", "final", "draft", "new", "the", "and", "for", "with", "from", "document",
    )
    private val CATEGORY_PATTERNS: Map<String, List<Regex>> = linkedMapOf(
      "Apartment" to listOf("lease", "landlord", "tenant", "rent", "apartment", "deposit", "eviction", "renters"),
      "Taxes" to listOf("1099", "w-2", "w2", "irs", "tax return", "1040", "withholding", "deduction", "taxable"),
      "Car" to listOf("vehicle", "vin", "auto insurance", "dmv", "odometer", "car", "registration", "geico"),
      "Health" to listOf("patient", "prescription", "clinic", "hospital", "diagnosis", "immunization", "eob", "dental"),
      "Travel" to listOf("boarding pass", "flight", "itinerary", "passport", "hotel", "airline", "visa", "reservation"),
    ).mapValues { (_, keywords) ->
      keywords.map { keyword -> Regex("\\b${Regex.escape(keyword)}\\b") }
    }
  }
}
