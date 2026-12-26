package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.util.Locale
import kotlin.math.ln

/**
 * Groups indexed documents into virtual Living Dossiers without moving files on disk.
 */
internal interface DossierClusterer {
  fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier>
}

/**
 * Embedding-first agglomerative centroid clusterer for Living Dossiers.
 *
 * Merges document clusters iteratively while their L2-normalized centroid cosine similarity meets
 * [mergeThreshold]. Preserves user-renamed and pinned [Dossier]s across re-index runs via Jaccard
 * membership overlap, and derives provisional TF-IDF names until Tier 2 (`:data:llm`) refines them
 * overnight.
 */
@ContributesBinding(AppScope::class)
@Inject
internal class EmbeddingDossierClusterer(
  private val mergeThreshold: Float = DEFAULT_MERGE_THRESHOLD,
  private val minClusterSize: Int = DEFAULT_MIN_CLUSTER_SIZE,
) : DossierClusterer {

  override fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier> {
    val embeddedDocs = documents.filter { doc ->
      val vec = doc.documentVector
      vec != null && vec.isNotEmpty() && vec.any { it != 0f }
    }
    if (embeddedDocs.size < minClusterSize) {
      return existingDossiers.filter { it.isPinned }
    }

    val clusters = mutableListOf<MutableCluster>()
    for (doc in embeddedDocs) {
      val vec = requireNotNull(doc.documentVector)
      clusters.add(
        MutableCluster(
          members = mutableListOf(doc),
          centroid = VectorMath.l2Normalize(vec),
        ),
      )
    }

    mergeClusters(clusters)

    val validClusters = clusters.filter { it.members.size >= minClusterSize }
    if (validClusters.isEmpty()) {
      return existingDossiers.filter { it.isPinned }
    }

    val docTermFreqs = embeddedDocs.associate { doc ->
      doc.metadata.id to extractTerms(doc, chunksByDoc[doc.metadata.id].orEmpty())
    }
    val docFreqs = computeDocumentFrequencies(docTermFreqs.values)
    val totalDocs = embeddedDocs.size.coerceAtLeast(1)
    val claimedExisting = mutableSetOf<String>()

    val result = validClusters.map { cluster ->
      val memberIds = cluster.members.map { it.metadata.id }.sortedBy { it.relativePath }
      val memberSet = memberIds.toSet()
      val matched = findBestExistingDossier(memberSet, existingDossiers, claimedExisting)
      if (matched != null) {
        claimedExisting.add(matched.id)
      }
      val provisionalName = buildProvisionalName(memberIds, docTermFreqs, docFreqs, totalDocs)
      val name = if (matched != null && matched.isUserRenamed) matched.name else provisionalName
      val id = matched?.id ?: stableDossierId(memberIds)
      Dossier(
        id = id,
        name = name,
        documentIds = memberIds,
        isPinned = matched?.isPinned ?: false,
        isUserRenamed = matched?.isUserRenamed ?: false,
      )
    }

    return result.sortedWith(
      compareByDescending<Dossier> { it.isPinned }
        .thenByDescending { it.documentIds.size }
        .thenBy { it.name },
    )
  }

  private fun mergeClusters(clusters: MutableList<MutableCluster>) {
    var merged = true
    while (merged && clusters.size >= 2) {
      val bestPair = findClosestPair(clusters)
      if (bestPair == null || bestPair.similarity < mergeThreshold) {
        merged = false
      } else {
        val target = clusters[bestPair.first]
        val source = clusters.removeAt(bestPair.second)
        target.members.addAll(source.members)
        val vectors = target.members.mapNotNull { it.documentVector }
        target.centroid = VectorMath.meanNormalized(vectors)
      }
    }
  }

  private fun findClosestPair(clusters: List<MutableCluster>): ClusterPair? {
    var bestI = -1
    var bestJ = -1
    var bestSim = Float.NEGATIVE_INFINITY
    for (i in clusters.indices) {
      for (j in i + 1 until clusters.size) {
        val sim = VectorMath.cosineSimilarity(clusters[i].centroid, clusters[j].centroid)
        if (sim > bestSim) {
          bestSim = sim
          bestI = i
          bestJ = j
        }
      }
    }
    return if (bestI >= 0) ClusterPair(bestI, bestJ, bestSim) else null
  }

  private fun findBestExistingDossier(
    memberIds: Set<DocumentId>,
    existingDossiers: List<Dossier>,
    claimed: Set<String>,
  ): Dossier? {
    var best: Dossier? = null
    var bestOverlap = MIN_EXISTING_JACCARD
    for (existing in existingDossiers) {
      if (existing.id !in claimed) {
        val existingSet = existing.documentIds.toSet()
        val unionSize = (memberIds union existingSet).size
        if (unionSize > 0) {
          val jaccard = (memberIds intersect existingSet).size.toFloat() / unionSize.toFloat()
          if (jaccard >= bestOverlap) {
            bestOverlap = jaccard
            best = existing
          }
        }
      }
    }
    return best
  }

  private fun extractTerms(
    doc: IndexedDocument,
    chunks: List<IndexedChunk>,
  ): Map<String, Int> {
    val counts = mutableMapOf<String, Int>()
    val titleWithoutExt = doc.metadata.displayName.substringBeforeLast('.')
    addTerms(titleWithoutExt, weight = 3, counts = counts)
    chunks.take(2).forEach { indexed ->
      addTerms(indexed.chunk.text, weight = 1, counts = counts)
    }
    return counts
  }

  private fun addTerms(text: String, weight: Int, counts: MutableMap<String, Int>) {
    for (match in WORD_REGEX.findAll(text.lowercase(Locale.US))) {
      val term = match.value
      if (term.length >= 3 && term !in STOPWORDS && !term.all(Char::isDigit)) {
        counts[term] = (counts[term] ?: 0) + weight
      }
    }
  }

  private fun computeDocumentFrequencies(
    docs: Collection<Map<String, Int>>,
  ): Map<String, Int> {
    val df = mutableMapOf<String, Int>()
    for (termCounts in docs) {
      for (term in termCounts.keys) {
        df[term] = (df[term] ?: 0) + 1
      }
    }
    return df
  }

  private fun buildProvisionalName(
    memberIds: List<DocumentId>,
    docTermFreqs: Map<DocumentId, Map<String, Int>>,
    docFreqs: Map<String, Int>,
    totalDocs: Int,
  ): String {
    val clusterScores = mutableMapOf<String, Double>()
    val clusterCoverage = mutableMapOf<String, Int>()
    for (id in memberIds) {
      val terms = docTermFreqs[id].orEmpty()
      for ((term, tf) in terms) {
        val df = docFreqs[term] ?: 1
        val idf = ln((totalDocs + 1.0) / (df + 1.0)) + 1.0
        clusterScores[term] = (clusterScores[term] ?: 0.0) + tf * idf
        clusterCoverage[term] = (clusterCoverage[term] ?: 0) + 1
      }
    }
    val topTerms = clusterScores.entries
      .sortedWith(
        compareByDescending<Map.Entry<String, Double>> { (clusterCoverage[it.key] ?: 0) >= 2 }
          .thenByDescending { it.value }
          .thenBy { it.key },
      )
      .take(MAX_TITLE_TERMS)
      .map { entry ->
        entry.key.replaceFirstChar { ch -> ch.titlecase(Locale.US) }
      }
    return if (topTerms.isEmpty()) FALLBACK_NAME else topTerms.joinToString(" ")
  }

  private fun stableDossierId(memberIds: List<DocumentId>): String {
    var hash = 0xcbf29ce484222325UL.toLong()
    for (id in memberIds) {
      for (ch in id.relativePath) {
        hash = hash xor ch.code.toLong()
        hash *= 0x100000001b3L
      }
      hash = hash xor 0x1fL
      hash *= 0x100000001b3L
    }
    return "dossier_${hash.toULong().toString(16)}"
  }

  private class MutableCluster(val members: MutableList<IndexedDocument>, var centroid: FloatArray)

  private data class ClusterPair(val first: Int, val second: Int, val similarity: Float)

  internal companion object {
    const val DEFAULT_MERGE_THRESHOLD = 0.42f
    const val DEFAULT_MIN_CLUSTER_SIZE = 2
    private const val MIN_EXISTING_JACCARD = 0.5f
    private const val MAX_TITLE_TERMS = 3
    private const val FALLBACK_NAME = "Related Documents"
    private val WORD_REGEX = Regex("[a-z][a-z0-9]{2,}")
    private val STOPWORDS = setOf(
      "the", "and", "for", "with", "from", "this", "that", "your", "have", "are",
      "was", "were", "will", "not", "but", "all", "can", "per", "due", "date",
      "pdf", "docx", "txt", "png", "jpg", "jpeg", "img", "scan", "copy", "final",
      "document", "file", "page", "total", "amount", "please", "thank", "you",
    )
  }
}

internal object NoOpDossierClusterer : DossierClusterer {
  override fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier> = existingDossiers
}
