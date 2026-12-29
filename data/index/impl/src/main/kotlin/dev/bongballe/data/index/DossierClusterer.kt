package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt
import logcat.LogPriority
import logcat.logcat

internal interface DossierClusterer {
  fun buildDossiers(
    documents: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    existingDossiers: List<Dossier>,
    allActiveDocIds: Set<DocumentId> = documents.map { it.metadata.id }.toSet(),
  ): List<Dossier>
}

/**
 * Embedding-first agglomerative dossier clusterer using a bounded `N x N` cosine-similarity matrix
 * (capped at `MAX_DENSE_CLUSTER_DOCS`) with `O(N)` UPGMA updates per merge.
 *
 * Documents that do not join an embedding cluster (for example in keyword-only mode when AICore
 * is unavailable) fall back to inverted-index sparse TF-IDF agglomerative clustering with top-32
 * neighbors per document so memory stays strictly bounded on mobile devices. Cluster labels are
 * derived via c-TF-IDF over filenames and extracted text with Unicode tokenization. User-pinned,
 * user-renamed, and user-merged dossiers are preserved across re-indexes even as membership grows.
 */
internal class EmbeddingDossierClusterer(
  private val mergeThreshold: Float = DEFAULT_MERGE_THRESHOLD,
  private val minClusterSize: Int = DEFAULT_MIN_CLUSTER_SIZE,
) : DossierClusterer {

  override fun buildDossiers(
    documents: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    existingDossiers: List<Dossier>,
    allActiveDocIds: Set<DocumentId>,
  ): List<Dossier> {
    if (documents.isEmpty() && existingDossiers.isEmpty()) return emptyList()

    val docsById = documents.associateBy { it.metadata.id }

    val embeddingClusters = clusterByEmbeddings(documents)
    val clusteredIds = embeddingClusters.flatten().toSet()

    val unclusteredDocs = documents.filter { it.metadata.id !in clusteredIds }
    val fallbackClusters = clusterByTfIdfFallback(unclusteredDocs, chunkTextsByDoc)

    val allCandidateClusters = embeddingClusters + fallbackClusters
    val corpusDf = if (allCandidateClusters.isNotEmpty() || existingDossiers.isNotEmpty()) {
      computeCorpusDocumentFrequencies(documents, chunkTextsByDoc)
    } else {
      emptyMap()
    }
    val reconciled = reconcileWithExisting(
      candidateClusters = allCandidateClusters,
      docsById = docsById,
      chunkTextsByDoc = chunkTextsByDoc,
      corpusDf = corpusDf,
      totalDocs = documents.size.coerceAtLeast(1),
      existingDossiers = existingDossiers,
      activeDocIds = allActiveDocIds,
    )
    logcat(LogPriority.DEBUG) {
      "Dossier clustering complete: docs=${documents.size}, embeddingClusters=${embeddingClusters.size}, " +
        "fallbackClusters=${fallbackClusters.size}, finalDossiers=${reconciled.size}"
    }
    return reconciled
  }

  private fun clusterByEmbeddings(documents: List<IndexedDocument>): List<List<DocumentId>> {
    val embedded = documents
      .filter { it.documentVector != null }
      .let { list ->
        if (list.size > MAX_DENSE_CLUSTER_DOCS) {
          list.sortedByDescending { it.metadata.lastModifiedEpochMillis }.take(MAX_DENSE_CLUSTER_DOCS)
        } else {
          list
        }
      }
    val n = embedded.size
    if (n < minClusterSize) return emptyList()

    val vectors = Array(n) { i -> VectorMath.l2Normalize(checkNotNull(embedded[i].documentVector)) }
    val simMatrix = FloatArray(n * n)
    for (i in 0 until n) {
      val vi = vectors[i]
      val rowOffset = i * n
      for (j in i + 1 until n) {
        val sim = dotProduct(vi, vectors[j])
        simMatrix[rowOffset + j] = sim
        simMatrix[j * n + i] = sim
      }
    }
    return runUpgma(
      ids = embedded.map { it.metadata.id },
      simMatrix = simMatrix,
      threshold = mergeThreshold,
    )
  }

  private fun clusterByTfIdfFallback(
    unclustered: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
  ): List<List<DocumentId>> {
    val bounded = if (unclustered.size > MAX_TFIDF_CLUSTER_DOCS) {
      unclustered.sortedByDescending { it.metadata.lastModifiedEpochMillis }.take(MAX_TFIDF_CLUSTER_DOCS)
    } else {
      unclustered
    }
    val n = bounded.size
    if (n < minClusterSize) return emptyList()

    val docTermWeights = Array(n) { idx ->
      val doc = bounded[idx]
      extractWeightedTerms(doc, chunkTextsByDoc[doc.metadata.id].orEmpty(), titleWeight = 2.0)
    }
    val dfCounts = HashMap<String, Int>()
    for (terms in docTermWeights) {
      for (term in terms.keys) {
        dfCounts[term] = (dfCounts[term] ?: 0) + 1
      }
    }
    // Only apply upper DF ratio cap when corpus is large enough that shared topic terms aren't pruned.
    val maxDf = if (n >= MIN_DOCS_FOR_DF_CAP) maxOf(2, (n * MAX_TFIDF_DF_RATIO).toInt()) else n
    val invertedIndex = HashMap<String, MutableList<Pair<Int, Float>>>()
    val docTfIdf = Array<Map<String, Float>>(n) { emptyMap() }
    for (idx in 0 until n) {
      val raw = HashMap<String, Float>()
      var normSq = 0.0
      for ((term, tf) in docTermWeights[idx]) {
        val df = dfCounts[term] ?: 0
        if (df in 2..maxDf) {
          val weight = (tf * ln(1.0 + n.toDouble() / (1.0 + df))).toFloat()
          if (weight > 0f) {
            raw[term] = weight
            normSq += weight * weight
          }
        }
      }
      if (normSq > 0.0) {
        val invNorm = (1.0 / sqrt(normSq)).toFloat()
        val normalized = HashMap<String, Float>(raw.size)
        for ((term, weight) in raw) {
          val w = weight * invNorm
          normalized[term] = w
          invertedIndex.getOrPut(term) { mutableListOf() }.add(idx to w)
        }
        docTfIdf[idx] = normalized
      }
    }

    val neighbors = Array(n) { HashMap<Int, Float>() }
    val pairAccum = HashMap<Int, Float>()
    for (i in 0 until n) {
      val selfVec = docTfIdf[i]
      if (selfVec.isEmpty()) continue
      pairAccum.clear()
      for ((term, selfW) in selfVec) {
        val postings = invertedIndex[term] ?: continue
        for ((otherIdx, otherW) in postings) {
          if (otherIdx > i) {
            pairAccum[otherIdx] = (pairAccum[otherIdx] ?: 0f) + selfW * otherW
          }
        }
      }
      val topPairs = pairAccum.entries
        .filter { it.value >= TFIDF_MERGE_THRESHOLD }
        .sortedByDescending { it.value }
        .take(MAX_SPARSE_NEIGHBORS)
      for ((otherIdx, sim) in topPairs) {
        neighbors[i][otherIdx] = sim
        neighbors[otherIdx][i] = sim
      }
    }

    return runSparseUpgma(
      ids = bounded.map { it.metadata.id },
      neighbors = neighbors,
      threshold = TFIDF_MERGE_THRESHOLD,
    )
  }

  private fun runSparseUpgma(
    ids: List<DocumentId>,
    neighbors: Array<HashMap<Int, Float>>,
    threshold: Float,
  ): List<List<DocumentId>> {
    val n = ids.size
    val active = BooleanArray(n) { true }
    val sizes = IntArray(n) { 1 }
    val members = Array(n) { i -> mutableListOf(ids[i]) }

    while (true) {
      var bestA = -1
      var bestB = -1
      var maxSim = threshold

      for (i in 0 until n) {
        if (!active[i]) continue
        for ((j, sim) in neighbors[i]) {
          if (j > i && active[j] && sim >= maxSim) {
            maxSim = sim
            bestA = i
            bestB = j
          }
        }
      }
      if (bestA == -1 || bestB == -1) break

      val sizeA = sizes[bestA]
      val sizeB = sizes[bestB]
      val combinedSize = sizeA + sizeB
      val mapA = neighbors[bestA]
      val mapB = neighbors[bestB]
      mapA.remove(bestB)
      mapB.remove(bestA)

      val touched = HashSet<Int>(mapA.size + mapB.size)
      touched.addAll(mapA.keys)
      touched.addAll(mapB.keys)

      for (k in touched) {
        if (!active[k] || k == bestA || k == bestB) continue
        val simA = mapA[k] ?: 0f
        val simB = mapB[k] ?: 0f
        val updatedSim = (sizeA * simA + sizeB * simB) / combinedSize
        neighbors[k].remove(bestB)
        if (updatedSim >= threshold) {
          mapA[k] = updatedSim
          neighbors[k][bestA] = updatedSim
        } else {
          mapA.remove(k)
          neighbors[k].remove(bestA)
        }
      }
      mapB.clear()
      members[bestA].addAll(members[bestB])
      members[bestB].clear()
      sizes[bestA] = combinedSize
      active[bestB] = false
    }

    return buildList {
      for (i in 0 until n) {
        if (active[i] && members[i].size >= minClusterSize) {
          add(members[i].sortedBy { it.relativePath })
        }
      }
    }
  }

  private fun runUpgma(
    ids: List<DocumentId>,
    simMatrix: FloatArray,
    threshold: Float,
  ): List<List<DocumentId>> {
    val n = ids.size
    val bestNeighbor = IntArray(n) { -1 }
    val bestSim = FloatArray(n) { Float.NEGATIVE_INFINITY }

    for (i in 0 until n) {
      val rowOffset = i * n
      for (j in i + 1 until n) {
        val sim = simMatrix[rowOffset + j]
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
    val members = Array(n) { i -> mutableListOf(ids[i]) }

    while (true) {
      var bestA = -1
      var bestB = -1
      var maxSim = threshold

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

  private fun reconcileWithExisting(
    candidateClusters: List<List<DocumentId>>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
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
        val sameMembership =
          mergedDocs.size == matched.documentIds.size &&
            mergedDocs.toSet() == matched.documentIds.toSet()
        val keepExistingName =
          matched.isUserRenamed || (matched.isLlmLabeled && sameMembership)
        val resolvedName =
          if (keepExistingName) {
            matched.name
          } else {
            deriveClusterName(mergedDocs, docsById, chunkTextsByDoc, corpusDf, totalDocs)
          }
        result.add(
          matched.copy(
            name = resolvedName,
            documentIds = mergedDocs,
            isLlmLabeled = matched.isLlmLabeled && sameMembership && !matched.isUserRenamed,
            enrichmentAttempted = matched.enrichmentAttempted && sameMembership && !matched.isUserRenamed,
          ),
        )
      } else {
        val name = deriveClusterName(cluster, docsById, chunkTextsByDoc, corpusDf, totalDocs)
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
        .thenBy { it.name.lowercase(Locale.ROOT) },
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
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
  ): String {
    val clusterTf = HashMap<String, Double>()
    val clusterDocFreq = HashMap<String, Int>()
    for (id in docIds) {
      val doc = docsById[id] ?: continue
      val weighted = extractWeightedTerms(doc, chunkTextsByDoc[id].orEmpty(), titleWeight = 3.0)
      for ((token, tf) in weighted) {
        clusterTf[token] = (clusterTf[token] ?: 0.0) + tf
        clusterDocFreq[token] = (clusterDocFreq[token] ?: 0) + 1
      }
    }

    val scored = clusterTf.entries.map { (token, tf) ->
      val df = corpusDf[token] ?: 0
      val cTfIdf = tf * ln(1.0 + totalDocs.toDouble() / (1.0 + df))
      Triple(token, cTfIdf, clusterDocFreq[token] ?: 0)
    }

    val sharedTop = scored
      .filter { it.third >= 2 }
      .sortedWith(compareByDescending<Triple<String, Double, Int>> { it.second }.thenBy { it.first })
      .take(2)
      .map { formatLabelToken(it.first) }

    if (sharedTop.isNotEmpty()) {
      return sharedTop.joinToString(" ")
    }
    val singleTop = scored
      .maxWithOrNull(compareBy<Triple<String, Double, Int>> { it.second }.thenByDescending { it.first })
      ?.first
      ?.let(::formatLabelToken)
    if (!singleTop.isNullOrBlank()) {
      return singleTop
    }
    val fallback = docsById[docIds.first()]?.metadata?.displayName?.substringBeforeLast('.') ?: "Documents"
    return fallback.ifBlank { "Documents" }
  }

  private fun computeCorpusDocumentFrequencies(
    documents: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
  ): Map<String, Int> {
    val df = HashMap<String, Int>()
    for (doc in documents) {
      val seen = extractWeightedTerms(doc, chunkTextsByDoc[doc.metadata.id].orEmpty(), titleWeight = 1.0).keys
      for (token in seen) {
        df[token] = (df[token] ?: 0) + 1
      }
    }
    return df
  }

  private fun extractWeightedTerms(
    doc: IndexedDocument,
    chunkTexts: List<String>,
    titleWeight: Double,
  ): Map<String, Double> {
    val weights = HashMap<String, Double>()
    val titleText = doc.metadata.displayName.substringBeforeLast('.')
    for (token in tokenize(titleText)) {
      weights[token] = (weights[token] ?: 0.0) + titleWeight
    }
    for (text in chunkTexts.take(2)) {
      for (token in tokenize(text.take(MAX_LABEL_CHUNK_CHARS))) {
        weights[token] = (weights[token] ?: 0.0) + 1.0
      }
    }
    return weights
  }

  private fun tokenize(text: String): List<String> =
    TOKEN_REGEX.findAll(text.lowercase(Locale.ROOT))
      .map { it.value }
      .filter { it !in NAME_STOPWORDS && !it.all(Char::isDigit) }
      .toList()

  private fun formatLabelToken(token: String): String =
    token.replaceFirstChar { it.titlecase(Locale.ROOT) }

  private fun dotProduct(a: FloatArray, b: FloatArray): Float {
    var sum = 0.0f
    val len = minOf(a.size, b.size)
    for (i in 0 until len) {
      sum += a[i] * b[i]
    }
    return sum
  }

  private fun stableSlug(name: String): String =
    name.lowercase(Locale.ROOT)
      .replace(Regex("[^\\p{L}\\p{Nd}]+"), "_")
      .trim('_')
      .ifEmpty { "dossier" }

  companion object {
    const val DEFAULT_MERGE_THRESHOLD = 0.65f
    const val TFIDF_MERGE_THRESHOLD = 0.25f
    const val DEFAULT_MIN_CLUSTER_SIZE = 2
    private const val MAX_DENSE_CLUSTER_DOCS = 1_500
    private const val MAX_TFIDF_CLUSTER_DOCS = 2_000
    private const val MAX_SPARSE_NEIGHBORS = 32
    private const val MIN_DOCS_FOR_DF_CAP = 8
    private const val EXISTING_MATCH_MIN_OVERLAP = 0.5f
    private const val MAX_TFIDF_DF_RATIO = 0.75
    private const val MAX_LABEL_CHUNK_CHARS = 400

    private val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]{3,}")
    private val NAME_STOPWORDS = setOf(
      "pdf", "jpg", "jpeg", "png", "docx", "txt", "doc", "csv", "md", "scan", "img", "file",
      "pxl", "vid", "dsc", "mvimg", "screenshot", "screenshots", "whatsapp", "audio", "voice",
      "ptt", "recording", "camera", "photo", "video", "mp4", "mp3", "apk", "zip", "download",
      "untitled",
      "copy", "final", "draft", "new", "the", "and", "for", "with", "from", "that", "this",
      "your", "are", "was", "were", "has", "have", "had", "not", "but", "all", "can", "will",
      "document", "documents", "page", "date", "total", "amount", "number", "name", "per",
    )
  }
}
