package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt
import logcat.LogPriority
import logcat.logcat

internal class PreparedDossierCandidates(
  val candidateClusters: List<EmbeddingDossierClusterer.CandidateCluster>,
  val docsById: Map<DocumentId, IndexedDocument>,
  val chunkTextsByDoc: Map<DocumentId, List<String>>,
  val corpusDf: Map<String, Int>,
  val totalDocs: Int,
  val eligibleCount: Int,
  val embeddingClusterCount: Int,
  val fallbackClusterCount: Int,
)

internal interface DossierClusterer {
  fun prepareCandidates(
    documents: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
  ): PreparedDossierCandidates

  fun reconcile(
    prepared: PreparedDossierCandidates,
    existingDossiers: List<Dossier>,
    allActiveDocIds: Set<DocumentId>,
  ): List<Dossier>

  fun buildDossiers(
    documents: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    existingDossiers: List<Dossier>,
    allActiveDocIds: Set<DocumentId> = documents.map { it.metadata.id }.toSet(),
  ): List<Dossier> = reconcile(
    prepared = prepareCandidates(documents, chunkTextsByDoc),
    existingDossiers = existingDossiers,
    allActiveDocIds = allActiveDocIds,
  )
}

/**
 * Embedding-first agglomerative dossier clusterer using an exact `O(N^2)` Nearest-Neighbor Chain
 * UPGMA over a bounded `N x N` cosine-similarity matrix (capped at `MAX_DENSE_CLUSTER_DOCS`),
 * followed by centroid cohesion pruning, shared-topic naming gates, duplicate-name consolidation
 * (merging close collisions and disambiguating distinct ones), and auto-dossier caps.
 *
 * Unvectorized documents and dense-cap overflow fall back to inverted-index sparse TF-IDF
 * agglomerative clustering using a max-heap with lazy invalidation and top-32 neighbors per
 * document. Casual images without substantive text are filtered out of auto-clustering while
 * user-pinned, user-renamed, and user-edited dossiers remain preserved across re-indexes.
 */
internal class EmbeddingDossierClusterer(
  private val mergeThreshold: Float = DEFAULT_MERGE_THRESHOLD,
  private val minClusterSize: Int = DEFAULT_MIN_CLUSTER_SIZE,
  private val maxAutoDossiers: Int = DEFAULT_MAX_AUTO_DOSSIERS,
) : DossierClusterer {

  override fun prepareCandidates(
    documents: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
  ): PreparedDossierCandidates {
    if (documents.isEmpty()) {
      return PreparedDossierCandidates(
        candidateClusters = emptyList(),
        docsById = emptyMap(),
        chunkTextsByDoc = chunkTextsByDoc,
        corpusDf = emptyMap(),
        totalDocs = 1,
        eligibleCount = 0,
        embeddingClusterCount = 0,
        fallbackClusterCount = 0,
      )
    }

    val docsById = documents.associateBy { it.metadata.id }
    val eligibleDocs = documents.filter { doc ->
      isEligibleForAutoDossier(doc, chunkTextsByDoc[doc.metadata.id].orEmpty())
    }

    val (embeddingClusters, evaluatedDenseIds) = clusterByEmbeddings(eligibleDocs)
    // Only run TF-IDF fallback on unvectorized or dense-overflow documents, not embedding-rejected ones.
    val fallbackInput = eligibleDocs.filter { it.metadata.id !in evaluatedDenseIds }
    val fallbackClusters = clusterByTfIdfFallback(fallbackInput, chunkTextsByDoc)

    val allCandidateClusters = embeddingClusters + fallbackClusters
    val corpusDf = computeCorpusDocumentFrequencies(eligibleDocs, chunkTextsByDoc)
    return PreparedDossierCandidates(
      candidateClusters = allCandidateClusters,
      docsById = docsById,
      chunkTextsByDoc = chunkTextsByDoc,
      corpusDf = corpusDf,
      totalDocs = eligibleDocs.size.coerceAtLeast(1),
      eligibleCount = eligibleDocs.size,
      embeddingClusterCount = embeddingClusters.size,
      fallbackClusterCount = fallbackClusters.size,
    )
  }

  override fun reconcile(
    prepared: PreparedDossierCandidates,
    existingDossiers: List<Dossier>,
    allActiveDocIds: Set<DocumentId>,
  ): List<Dossier> {
    if (prepared.docsById.isEmpty() && existingDossiers.isEmpty()) return emptyList()
    val reconciled = reconcileWithExisting(
      candidateClusters = prepared.candidateClusters,
      docsById = prepared.docsById,
      chunkTextsByDoc = prepared.chunkTextsByDoc,
      corpusDf = prepared.corpusDf,
      totalDocs = prepared.totalDocs,
      existingDossiers = existingDossiers,
      activeDocIds = allActiveDocIds,
    )
    logcat(LogPriority.DEBUG) {
      "Dossier clustering complete: docs=${prepared.docsById.size}, eligible=${prepared.eligibleCount}, " +
        "embeddingClusters=${prepared.embeddingClusterCount}, fallbackClusters=${prepared.fallbackClusterCount}, " +
        "finalDossiers=${reconciled.size}"
    }
    return reconciled
  }

  private fun isEligibleForAutoDossier(doc: IndexedDocument, chunkTexts: List<String>): Boolean {
    val parentSegments = doc.metadata.parentFolder
      .lowercase(Locale.ROOT)
      .split('/')
      .filter { it.isNotBlank() }
    if (parentSegments.any { it in EXCLUDED_AUTO_DOSSIER_DIR_SEGMENTS }) {
      return false
    }

    if (doc.metadata.type != DocumentType.IMAGE) {
      return doc.documentVector != null || chunkTexts.any { it.isNotBlank() }
    }

    val combinedText = chunkTexts.joinToString(" ")
    val nonWsChars = combinedText.count { !it.isWhitespace() }
    val tokens = DossierNamingRules.tokenizeMeaningful(combinedText)
    val distinctCount = tokens.toSet().size
    return if (DossierNamingRules.isOpaqueFilename(doc.metadata.displayName)) {
      nonWsChars >= MIN_OPAQUE_IMAGE_TEXT_CHARS &&
        tokens.size >= MIN_OPAQUE_IMAGE_TOKENS &&
        distinctCount >= MIN_OPAQUE_IMAGE_DISTINCT_TOKENS
    } else {
      (nonWsChars >= MIN_NAMED_IMAGE_TEXT_CHARS && distinctCount >= MIN_NAMED_IMAGE_DISTINCT_TOKENS) ||
        (doc.documentVector != null && DossierNamingRules.meaningfulFilenameTokens(doc.metadata.displayName).size >= 2)
    }
  }

  private fun clusterByEmbeddings(documents: List<IndexedDocument>): Pair<List<CandidateCluster>, Set<DocumentId>> {
    val embedded = documents
      .filter { it.documentVector != null }
      .let { list ->
        if (list.size > MAX_DENSE_CLUSTER_DOCS) {
          list.sortedByDescending { it.metadata.lastModifiedEpochMillis }.take(MAX_DENSE_CLUSTER_DOCS)
        } else {
          list
        }
      }
    val evaluatedIds = embedded.mapTo(HashSet()) { it.metadata.id }
    val n = embedded.size
    if (n < minClusterSize) return emptyList<CandidateCluster>() to evaluatedIds

    val vectorsById = HashMap<DocumentId, FloatArray>(n)
    val vectors = Array(n) { i ->
      val normalized = VectorMath.l2Normalize(checkNotNull(embedded[i].documentVector))
      vectorsById[embedded[i].metadata.id] = normalized
      normalized
    }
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
    val rawClusters = runUpgma(
      ids = embedded.map { it.metadata.id },
      simMatrix = simMatrix,
      threshold = mergeThreshold,
    )
    return refineEmbeddingClusters(rawClusters, vectorsById) to evaluatedIds
  }

  private fun refineEmbeddingClusters(
    rawClusters: List<List<DocumentId>>,
    vectorsById: Map<DocumentId, FloatArray>,
  ): List<CandidateCluster> = rawClusters.mapNotNull { cluster ->
    refineSingleCluster(cluster, vectorsById)
  }

  private fun refineSingleCluster(
    cluster: List<DocumentId>,
    vectorsById: Map<DocumentId, FloatArray>,
  ): CandidateCluster? {
    if (cluster.size < minClusterSize) return null
    val initialVectors = cluster.mapNotNull { vectorsById[it] }
    if (initialVectors.size < minClusterSize) return null
    var centroid = VectorMath.meanNormalized(initialVectors)
    val pruned = cluster.filter { docId ->
      val vec = vectorsById[docId] ?: return@filter false
      dotProduct(vec, centroid) >= MIN_MEMBER_CENTROID_SIM
    }
    if (pruned.size < minClusterSize) return null
    if (pruned.size != cluster.size) {
      centroid = VectorMath.meanNormalized(pruned.mapNotNull { vectorsById[it] })
    }
    val meanSim = pruned.mapNotNull { vectorsById[it] }.map { dotProduct(it, centroid) }.average().toFloat()
    return if (meanSim >= MIN_CENTROID_COHESION) {
      CandidateCluster(docIds = pruned, centroid = centroid, cohesion = meanSim)
    } else {
      null
    }
  }

  private fun clusterByTfIdfFallback(
    unclustered: List<IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
  ): List<CandidateCluster> {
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

    val rawClusters = runSparseUpgma(
      ids = bounded.map { it.metadata.id },
      neighbors = neighbors,
      threshold = TFIDF_MERGE_THRESHOLD,
    )
    val docIndexById = bounded.indices.associateBy { bounded[it].metadata.id }
    return rawClusters.map { cluster ->
      val cohesion = computeSparseClusterCohesion(cluster, docIndexById, docTfIdf)
      val sparseCentroid = computeNormalizedSparseCentroid(cluster, docIndexById, docTfIdf)
      CandidateCluster(docIds = cluster, centroid = null, cohesion = cohesion, sparseCentroid = sparseCentroid)
    }
  }

  private fun computeNormalizedSparseCentroid(
    cluster: List<DocumentId>,
    docIndexById: Map<DocumentId, Int>,
    docTfIdf: Array<Map<String, Float>>,
  ): Map<String, Float> {
    val sums = HashMap<String, Float>()
    for (id in cluster) {
      val vec = docTfIdf[docIndexById[id] ?: continue]
      for ((term, w) in vec) {
        sums[term] = (sums[term] ?: 0f) + w
      }
    }
    return normalizeSparseVector(sums)
  }

  private fun normalizeSparseVector(raw: Map<String, Float>): Map<String, Float> {
    var normSq = 0.0
    for (value in raw.values) {
      normSq += value * value
    }
    if (normSq <= 0.0) return emptyMap()
    val invNorm = (1.0 / sqrt(normSq)).toFloat()
    return raw.mapValues { it.value * invNorm }
  }

  private fun sparseCosine(a: Map<String, Float>, b: Map<String, Float>): Float {
    val (small, large) = if (a.size <= b.size) a to b else b to a
    var sum = 0f
    for ((term, w) in small) {
      large[term]?.let { other -> sum += w * other }
    }
    return sum
  }

  private fun computeSparseClusterCohesion(
    cluster: List<DocumentId>,
    docIndexById: Map<DocumentId, Int>,
    docTfIdf: Array<Map<String, Float>>,
  ): Float {
    if (cluster.size < 2) return TFIDF_MERGE_THRESHOLD
    var total = 0f
    var pairs = 0
    for (i in cluster.indices) {
      val vecA = docTfIdf[docIndexById[cluster[i]] ?: continue]
      for (j in i + 1 until cluster.size) {
        val vecB = docTfIdf[docIndexById[cluster[j]] ?: continue]
        var dot = 0f
        for ((term, wA) in vecA) {
          vecB[term]?.let { wB -> dot += wA * wB }
        }
        total += dot
        pairs++
      }
    }
    return if (pairs == 0) TFIDF_MERGE_THRESHOLD else total / pairs
  }

  private data class MergeEdge(val a: Int, val b: Int, val sim: Float, val genA: Int, val genB: Int)

  private fun runSparseUpgma(
    ids: List<DocumentId>,
    neighbors: Array<HashMap<Int, Float>>,
    threshold: Float,
  ): List<List<DocumentId>> {
    val n = ids.size
    val active = BooleanArray(n) { true }
    val sizes = IntArray(n) { 1 }
    val generations = IntArray(n)
    val members = Array(n) { i -> mutableListOf(ids[i]) }
    val heap = java.util.PriorityQueue<MergeEdge>(compareByDescending { it.sim })

    for (i in 0 until n) {
      for ((j, sim) in neighbors[i]) {
        if (j > i && sim >= threshold) {
          heap.add(MergeEdge(a = i, b = j, sim = sim, genA = 0, genB = 0))
        }
      }
    }

    var reachedThreshold = false
    while (!reachedThreshold && heap.isNotEmpty()) {
      val edge = heap.poll()
      if (edge == null || edge.sim < threshold) {
        reachedThreshold = true
      } else if (
        active[edge.a] &&
        active[edge.b] &&
        edge.genA == generations[edge.a] &&
        edge.genB == generations[edge.b]
      ) {
        val bestA = minOf(edge.a, edge.b)
        val bestB = maxOf(edge.a, edge.b)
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

        generations[bestA]++
        val genA = generations[bestA]
        for (k in touched) {
          if (active[k] && k != bestA && k != bestB) {
            val simA = mapA[k] ?: 0f
            val simB = mapB[k] ?: 0f
            val updatedSim = (sizeA * simA + sizeB * simB) / combinedSize
            neighbors[k].remove(bestB)
            if (updatedSim >= threshold) {
              mapA[k] = updatedSim
              neighbors[k][bestA] = updatedSim
              val lo = minOf(bestA, k)
              val hi = maxOf(bestA, k)
              val genLo = if (lo == bestA) genA else generations[lo]
              val genHi = if (hi == bestA) genA else generations[hi]
              heap.add(MergeEdge(a = lo, b = hi, sim = updatedSim, genA = genLo, genB = genHi))
            } else {
              mapA.remove(k)
              neighbors[k].remove(bestA)
            }
          }
        }
        mapB.clear()
        members[bestA].addAll(members[bestB])
        members[bestB].clear()
        sizes[bestA] = combinedSize
        active[bestB] = false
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

  /** Exact `O(N^2)` Nearest-Neighbor Chain UPGMA (average linkage). */
  private fun runUpgma(
    ids: List<DocumentId>,
    simMatrix: FloatArray,
    threshold: Float,
  ): List<List<DocumentId>> {
    val n = ids.size
    val active = BooleanArray(n) { true }
    val sizes = IntArray(n) { 1 }
    val members = Array(n) { i -> mutableListOf(ids[i]) }
    val finished = mutableListOf<List<DocumentId>>()
    val chain = IntArray(n)
    var chainTop = 0
    var cursor = 0
    var done = false

    while (!done) {
      if (chainTop == 0) {
        while (cursor < n && !active[cursor]) cursor++
        if (cursor >= n) {
          done = true
        } else {
          chain[chainTop++] = cursor
        }
      }
      if (!done) {
        val top = chain[chainTop - 1]
        val prev = if (chainTop >= 2) chain[chainTop - 2] else -1
        val row = top * n
        var bestIdx = -1
        var bestVal = Float.NEGATIVE_INFINITY
        if (prev != -1 && active[prev]) {
          bestIdx = prev
          bestVal = simMatrix[row + prev]
        }
        for (j in 0 until n) {
          if (active[j] && j != top && j != prev) {
            val sim = simMatrix[row + j]
            if (sim > bestVal) {
              bestVal = sim
              bestIdx = j
            }
          }
        }
        if (bestIdx == -1 || bestVal < threshold) {
          // Average-linkage similarity is bounded by max over members, so top cannot merge later.
          active[top] = false
          if (members[top].size >= minClusterSize) {
            finished.add(members[top].sortedBy { it.relativePath })
          }
          members[top].clear()
          chainTop--
        } else if (bestIdx == prev) {
          val bestA = minOf(prev, top)
          val bestB = maxOf(prev, top)
          val sizeA = sizes[bestA]
          val sizeB = sizes[bestB]
          val combinedSize = sizeA + sizeB
          val rowA = bestA * n
          val rowB = bestB * n
          members[bestA].addAll(members[bestB])
          members[bestB].clear()
          sizes[bestA] = combinedSize
          active[bestB] = false
          for (k in 0 until n) {
            if (active[k] && k != bestA) {
              val simA = simMatrix[rowA + k]
              val simB = simMatrix[rowB + k]
              val updatedSim = ((sizeA.toDouble() * simA + sizeB.toDouble() * simB) / combinedSize)
                .toFloat()
                .coerceAtMost(maxOf(simA, simB))
              simMatrix[rowA + k] = updatedSim
              simMatrix[k * n + bestA] = updatedSim
            }
          }
          chainTop -= 2
        } else {
          chain[chainTop++] = bestIdx
        }
      }
    }

    return finished
  }

  private fun reconcileWithExisting(
    candidateClusters: List<CandidateCluster>,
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
        .sortedWith(
          compareByDescending<Dossier> { it.isPinned }
            .thenByDescending { it.isUserRenamed }
            .thenByDescending { it.isUserEdited },
        )

    val matchedExistingIds = HashSet<String>()
    val userOwned = mutableListOf<Dossier>()
    val autoCandidates = mutableListOf<ResolvedAutoDossier>()

    for (candidate in candidateClusters) {
      val cluster = candidate.docIds
      val clusterSet = cluster.toSet()
      val matched = findBestExistingMatch(clusterSet, survivingExisting, matchedExistingIds)
      if (matched != null) {
        matchedExistingIds.add(matched.id)
        val isUserOwned = matched.isPinned || matched.isUserRenamed || matched.isUserEdited
        if (isUserOwned) {
          val allowedAdditions = cluster.filterNot { it in matched.excludedDocumentIds }
          val mergedDocs = (matched.documentIds + allowedAdditions)
            .distinct()
            .filter { it in activeDocIds }
            .sortedBy { it.relativePath }
          val sameMembership =
            mergedDocs.size == matched.documentIds.size &&
              mergedDocs.toSet() == matched.documentIds.toSet()
          val resolvedName = if (matched.isUserRenamed || (matched.isLlmLabeled && sameMembership)) {
            matched.name
          } else {
            deriveClusterName(mergedDocs, docsById, chunkTextsByDoc, corpusDf, totalDocs) ?: matched.name
          }
          userOwned.add(
            matched.copy(
              name = resolvedName,
              documentIds = mergedDocs,
              isLlmLabeled = matched.isLlmLabeled && sameMembership && !matched.isUserRenamed,
              enrichmentAttempted = matched.enrichmentAttempted && sameMembership && !matched.isUserRenamed,
            ),
          )
        } else {
          resolveExistingAutoDossier(
            matched = matched,
            candidate = candidate,
            activeDocIds = activeDocIds,
            docsById = docsById,
            chunkTextsByDoc = chunkTextsByDoc,
            corpusDf = corpusDf,
            totalDocs = totalDocs,
          )?.let(autoCandidates::add)
        }
      } else {
        resolveNewAutoDossier(
          candidate = candidate,
          docsById = docsById,
          chunkTextsByDoc = chunkTextsByDoc,
          corpusDf = corpusDf,
          totalDocs = totalDocs,
        )?.let(autoCandidates::add)
      }
    }

    // Always preserve unmatched user-pinned, user-renamed, or user-edited dossiers with surviving documents.
    for (existing in survivingExisting) {
      if (existing.id in matchedExistingIds) continue
      if (existing.isPinned || existing.isUserRenamed || existing.isUserEdited) {
        userOwned.add(existing)
      }
    }

    val deduplicatedAuto = consolidateDuplicateNames(autoCandidates, docsById, chunkTextsByDoc, corpusDf, totalDocs)
      .sortedWith(
        compareByDescending<ResolvedAutoDossier> { it.score }
          .thenBy { it.dossier.name.lowercase(Locale.ROOT) },
      )
      .take(maxAutoDossiers.coerceAtLeast(0))
      .map { it.dossier }

    return (userOwned + deduplicatedAuto).sortedWith(
      compareByDescending<Dossier> { it.isPinned }
        .thenByDescending { it.documentIds.size }
        .thenBy { it.name.lowercase(Locale.ROOT) },
    )
  }

  private fun resolveExistingAutoDossier(
    matched: Dossier,
    candidate: CandidateCluster,
    activeDocIds: Set<DocumentId>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
  ): ResolvedAutoDossier? {
    val freshDocs = candidate.docIds
      .filter { it in activeDocIds && it !in matched.excludedDocumentIds }
      .sortedBy { it.relativePath }
    if (freshDocs.size < minClusterSize) return null
    val sameMembership =
      freshDocs.size == matched.documentIds.size &&
        freshDocs.toSet() == matched.documentIds.toSet()
    val keepLlmLabel =
      matched.isLlmLabeled &&
        sameMembership &&
        !DossierNamingRules.isGenericDossierLabel(matched.name)
    val resolvedName = if (keepLlmLabel) {
      matched.name
    } else {
      deriveClusterName(freshDocs, docsById, chunkTextsByDoc, corpusDf, totalDocs) ?: return null
    }
    return ResolvedAutoDossier(
      dossier = matched.copy(
        name = resolvedName,
        documentIds = freshDocs,
        isLlmLabeled = keepLlmLabel,
        enrichmentAttempted = matched.enrichmentAttempted && sameMembership && (!matched.isLlmLabeled || keepLlmLabel),
      ),
      centroid = candidate.centroid,
      sparseCentroid = candidate.sparseCentroid,
      cohesion = candidate.cohesion,
      score = computeAutoDossierScore(freshDocs, docsById, candidate.cohesion),
    )
  }

  private fun resolveNewAutoDossier(
    candidate: CandidateCluster,
    docsById: Map<DocumentId, IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
  ): ResolvedAutoDossier? {
    val cluster = candidate.docIds
    val name = deriveClusterName(cluster, docsById, chunkTextsByDoc, corpusDf, totalDocs) ?: return null
    val stableId = "dossier:${stableSlug(name)}:${cluster.first().relativePath.hashCode().toUInt().toString(16)}"
    return ResolvedAutoDossier(
      dossier = Dossier(
        id = stableId,
        name = name,
        documentIds = cluster,
      ),
      centroid = candidate.centroid,
      sparseCentroid = candidate.sparseCentroid,
      cohesion = candidate.cohesion,
      score = computeAutoDossierScore(cluster, docsById, candidate.cohesion),
    )
  }

  private fun consolidateDuplicateNames(
    candidates: List<ResolvedAutoDossier>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
  ): List<ResolvedAutoDossier> {
    if (candidates.size <= 1) return candidates
    val grouped = candidates.groupBy { DossierNamingRules.canonicalDossierLabelKey(it.dossier.name) }
    val consolidated = mutableListOf<ResolvedAutoDossier>()
    val usedKeys = HashSet<String>()
    val pendingCollisions = mutableListOf<List<ResolvedAutoDossier>>()
    for ((_, group) in grouped) {
      if (group.size == 1) {
        val single = group.single()
        consolidated.add(single)
        usedKeys.add(DossierNamingRules.canonicalDossierLabelKey(single.dossier.name))
        continue
      }
      val sorted = group.sortedByDescending { it.score }
      val kept = mutableListOf(sorted.first())
      for (other in sorted.drop(1)) {
        val mergeIndex = kept.indexOfFirst { canMergeSameNameClusters(it, other) }
        if (mergeIndex >= 0) {
          kept[mergeIndex] = mergeResolvedDossiers(kept[mergeIndex], other, docsById)
        } else {
          kept.add(other)
        }
      }
      if (kept.size == 1) {
        consolidated.add(kept.single())
        usedKeys.add(DossierNamingRules.canonicalDossierLabelKey(kept.single().dossier.name))
      } else {
        pendingCollisions.add(kept)
      }
    }
    for (colliding in pendingCollisions) {
      consolidated.addAll(disambiguateCollisions(colliding, docsById, chunkTextsByDoc, corpusDf, totalDocs, usedKeys))
    }
    return consolidated
  }

  private fun canMergeSameNameClusters(a: ResolvedAutoDossier, b: ResolvedAutoDossier): Boolean {
    val aDense = a.centroid
    val bDense = b.centroid
    if (aDense != null && bDense != null) {
      return dotProduct(aDense, bDense) >= DUPLICATE_NAME_MERGE_MIN_CENTROID_SIM
    }
    val aSparse = a.sparseCentroid
    val bSparse = b.sparseCentroid
    if (aSparse != null && bSparse != null && aSparse.isNotEmpty() && bSparse.isNotEmpty()) {
      return sparseCosine(aSparse, bSparse) >= TFIDF_MERGE_THRESHOLD
    }
    return false
  }

  private fun mergeResolvedDossiers(
    winner: ResolvedAutoDossier,
    other: ResolvedAutoDossier,
    docsById: Map<DocumentId, IndexedDocument>,
  ): ResolvedAutoDossier {
    val wCount = winner.dossier.documentIds.size
    val oCount = other.dossier.documentIds.size
    val totalCount = (wCount + oCount).coerceAtLeast(1)
    val mergedCohesion = ((winner.cohesion * wCount) + (other.cohesion * oCount)) / totalCount
    val mergedDocs = (winner.dossier.documentIds + other.dossier.documentIds)
      .distinct()
      .sortedBy { it.relativePath }
    val mergedDense = if (winner.centroid != null && other.centroid != null) {
      val len = minOf(winner.centroid.size, other.centroid.size)
      val weighted = FloatArray(len) { idx ->
        winner.centroid[idx] * wCount + other.centroid[idx] * oCount
      }
      VectorMath.l2Normalize(weighted)
    } else {
      null
    }
    val mergedSparse = if (winner.sparseCentroid != null && other.sparseCentroid != null) {
      val weighted = HashMap<String, Float>()
      for ((term, w) in winner.sparseCentroid) {
        weighted[term] = (weighted[term] ?: 0f) + w * wCount
      }
      for ((term, w) in other.sparseCentroid) {
        weighted[term] = (weighted[term] ?: 0f) + w * oCount
      }
      normalizeSparseVector(weighted)
    } else {
      null
    }
    val sameMembership = mergedDocs.size == winner.dossier.documentIds.size
    val keepLlmLabel = winner.dossier.isLlmLabeled && sameMembership
    return winner.copy(
      dossier = winner.dossier.copy(
        documentIds = mergedDocs,
        isLlmLabeled = keepLlmLabel,
        enrichmentAttempted = winner.dossier.enrichmentAttempted && sameMembership,
      ),
      centroid = mergedDense,
      sparseCentroid = mergedSparse,
      cohesion = mergedCohesion,
      score = computeAutoDossierScore(mergedDocs, docsById, mergedCohesion),
    )
  }

  private fun disambiguateCollisions(
    colliding: List<ResolvedAutoDossier>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
    usedKeys: MutableSet<String>,
  ): List<ResolvedAutoDossier> {
    val result = mutableListOf<ResolvedAutoDossier>()
    for (item in colliding) {
      val baseName = item.dossier.name
      val baseTokens = DossierNamingRules.tokenizeMeaningful(baseName).toSet()
      val qualifier =
        deriveDisambiguatorTerm(item.dossier.documentIds, baseTokens, docsById, chunkTextsByDoc, corpusDf, totalDocs)
          ?: item.dossier.documentIds
            .mapNotNull { docsById[it]?.metadata?.parentFolder?.substringAfterLast('/')?.trim() }
            .firstOrNull { it.isNotEmpty() && !DossierNamingRules.isGenericDossierLabel(it) }
      var candidateName = if (qualifier != null) "$baseName ($qualifier)" else baseName
      var candidateKey = DossierNamingRules.canonicalDossierLabelKey(candidateName)
      if (candidateKey in usedKeys) {
        var suffix = 2
        while (DossierNamingRules.canonicalDossierLabelKey("$baseName ($suffix)") in usedKeys) {
          suffix++
        }
        candidateName = "$baseName ($suffix)"
        candidateKey = DossierNamingRules.canonicalDossierLabelKey(candidateName)
      }
      usedKeys.add(candidateKey)
      result.add(item.copy(dossier = item.dossier.copy(name = candidateName)))
    }
    return result
  }

  private fun deriveDisambiguatorTerm(
    docIds: List<DocumentId>,
    baseTokens: Set<String>,
    docsById: Map<DocumentId, IndexedDocument>,
    chunkTextsByDoc: Map<DocumentId, List<String>>,
    corpusDf: Map<String, Int>,
    totalDocs: Int,
  ): String? {
    val clusterTf = HashMap<String, Double>()
    for (id in docIds) {
      val doc = docsById[id] ?: continue
      for ((token, tf) in extractWeightedTerms(doc, chunkTextsByDoc[id].orEmpty(), titleWeight = 3.0)) {
        if (token !in baseTokens && !DossierNamingRules.isGenericDossierLabel(token)) {
          clusterTf[token] = (clusterTf[token] ?: 0.0) + tf
        }
      }
    }
    return clusterTf.entries
      .maxWithOrNull(
        compareBy<Map.Entry<String, Double>> { (token, tf) ->
          val df = corpusDf[token] ?: 0
          tf * ln(1.0 + totalDocs.toDouble() / (1.0 + df))
        }.thenByDescending { it.key },
      )
      ?.key
      ?.let(::formatLabelToken)
  }

  private fun computeAutoDossierScore(
    docIds: List<DocumentId>,
    docsById: Map<DocumentId, IndexedDocument>,
    cohesion: Float,
  ): Double {
    val nonImageRatio = if (docIds.isEmpty()) {
      0.0
    } else {
      val nonImages = docIds.count { docsById[it]?.metadata?.type != DocumentType.IMAGE }
      nonImages.toDouble() / docIds.size.toDouble()
    }
    return cohesion.toDouble() * ln(1.0 + docIds.size.toDouble()) * (1.0 + 0.25 * nonImageRatio)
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
  ): String? {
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

    val scored = clusterTf.entries
      .filter { !DossierNamingRules.isGenericDossierLabel(it.key) }
      .map { (token, tf) ->
        val df = corpusDf[token] ?: 0
        val cTfIdf = tf * ln(1.0 + totalDocs.toDouble() / (1.0 + df))
        Triple(token, cTfIdf, clusterDocFreq[token] ?: 0)
      }

    val hasClusterText = docIds.any { chunkTextsByDoc[it].orEmpty().any { text -> text.isNotBlank() } }
    val opaqueImageCount = docIds.count { id ->
      val doc = docsById[id]
      doc != null &&
        doc.metadata.type == DocumentType.IMAGE &&
        DossierNamingRules.isOpaqueFilename(doc.metadata.displayName)
    }
    val mostlyOpaqueOrLarge = opaqueImageCount * 2 >= docIds.size || docIds.size >= 4
    val minSharedDocs = if (mostlyOpaqueOrLarge) maxOf(2, (docIds.size + 3) / 4) else 2

    val sharedTop = scored
      .filter { it.third >= minSharedDocs }
      .sortedWith(compareByDescending<Triple<String, Double, Int>> { it.second }.thenBy { it.first })
      .take(2)
      .map { formatLabelToken(it.first) }

    if (sharedTop.isNotEmpty()) {
      val candidate = sharedTop.joinToString(" ")
      if (!DossierNamingRules.isGenericDossierLabel(candidate)) {
        return candidate
      }
    }

    if (hasClusterText && mostlyOpaqueOrLarge) {
      return null
    }

    val singleTop = scored
      .maxWithOrNull(compareBy<Triple<String, Double, Int>> { it.second }.thenByDescending { it.first })
      ?.first
      ?.let(::formatLabelToken)
    if (!singleTop.isNullOrBlank() && !DossierNamingRules.isGenericDossierLabel(singleTop)) {
      return singleTop
    }

    if (!hasClusterText && opaqueImageCount == 0) {
      val fallback = docsById[docIds.first()]?.metadata?.displayName?.substringBeforeLast('.')?.trim().orEmpty()
      if (fallback.isNotBlank() && !DossierNamingRules.isGenericDossierLabel(fallback)) {
        return fallback
      }
    }
    return null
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
    for (token in DossierNamingRules.tokenizeMeaningful(titleText)) {
      weights[token] = (weights[token] ?: 0.0) + titleWeight
    }
    for (text in chunkTexts.take(2)) {
      for (token in DossierNamingRules.tokenizeMeaningful(text.take(MAX_LABEL_CHUNK_CHARS))) {
        weights[token] = (weights[token] ?: 0.0) + 1.0
      }
    }
    return weights
  }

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

  internal data class CandidateCluster(
    val docIds: List<DocumentId>,
    val centroid: FloatArray?,
    val cohesion: Float,
    val sparseCentroid: Map<String, Float>? = null,
  )

  private data class ResolvedAutoDossier(
    val dossier: Dossier,
    val centroid: FloatArray?,
    val sparseCentroid: Map<String, Float>?,
    val cohesion: Float,
    val score: Double,
  )

  companion object {
    const val DEFAULT_MERGE_THRESHOLD = 0.76f
    const val TFIDF_MERGE_THRESHOLD = 0.35f
    const val DEFAULT_MIN_CLUSTER_SIZE = 2
    const val DEFAULT_MAX_AUTO_DOSSIERS = 20
    private const val MIN_CENTROID_COHESION = 0.80f
    private const val MIN_MEMBER_CENTROID_SIM = 0.72f
    private const val DUPLICATE_NAME_MERGE_MIN_CENTROID_SIM = 0.65f
    private const val MIN_OPAQUE_IMAGE_TEXT_CHARS = 100
    private const val MIN_OPAQUE_IMAGE_TOKENS = 12
    private const val MIN_OPAQUE_IMAGE_DISTINCT_TOKENS = 7
    private const val MIN_NAMED_IMAGE_TEXT_CHARS = 40
    private const val MIN_NAMED_IMAGE_DISTINCT_TOKENS = 4
    private const val MAX_DENSE_CLUSTER_DOCS = 1_500
    private const val MAX_TFIDF_CLUSTER_DOCS = 2_000
    private const val MAX_SPARSE_NEIGHBORS = 32
    private const val MIN_DOCS_FOR_DF_CAP = 8
    private const val EXISTING_MATCH_MIN_OVERLAP = 0.5f
    private const val MAX_TFIDF_DF_RATIO = 0.75
    private const val MAX_LABEL_CHUNK_CHARS = 400

    private val EXCLUDED_AUTO_DOSSIER_DIR_SEGMENTS = setOf(
      "whatsapp stickers",
      "whatsapp animated gifs",
      "whatsapp profile photos",
      "whatsapp voice notes",
      "whatsapp audio",
      "whatsapp video",
      "stickers",
      "gifs",
      "snapchat",
      "thumbnails",
      "status",
      ".statuses",
    )
  }
}
