package dev.bongballe.data.index

import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import dev.zacsweers.metro.Inject
import java.util.Locale

/**
 * Deterministic Living Dossier builder: groups documents into life binders without moving files
 * on disk, using category keyword anchors plus embedding similarity clustering, while preserving
 * user-pinned and user-renamed dossiers across re-indexing.
 */
@Inject
class DossierClusterer {

  internal fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
    similarityThreshold: Float = DEFAULT_SIMILARITY_THRESHOLD,
  ): List<Dossier> {
    val active = documents.filter { !it.metadata.isTrashed }
    if (active.isEmpty()) return emptyList()

    val existingById = existingDossiers.associateBy { it.id }
    val buckets = LinkedHashMap<String, MutableList<DocumentId>>()
    val uncategorized = mutableListOf<IndexedDocument>()

    for (doc in active) {
      val sampleText = buildString {
        append(doc.metadata.displayName)
        append(' ')
        chunksByDoc[doc.metadata.id]?.take(2)?.forEach {
          append(it.chunk.text)
          append(' ')
        }
      }.lowercase(Locale.US)

      val category = CATEGORY_RULES.firstOrNull { (_, keywords) ->
        keywords.any { keyword -> sampleText.contains(keyword) }
      }?.first

      if (category != null) {
        buckets.getOrPut(category) { mutableListOf() }.add(doc.metadata.id)
      } else {
        uncategorized.add(doc)
      }
    }

    val result = mutableListOf<Dossier>()
    for ((categoryName, ids) in buckets) {
      val dossierId = "dossier:${categoryName.lowercase(Locale.US)}"
      val previous = existingById[dossierId]
      result.add(
        Dossier(
          id = dossierId,
          name = if (previous?.isUserRenamed == true) previous.name else categoryName,
          documentIds = ids,
          isPinned = previous?.isPinned ?: false,
          isUserRenamed = previous?.isUserRenamed ?: false,
        ),
      )
    }

    // Group remaining uncategorized documents by vector similarity when vectors exist.
    val assigned = HashSet<DocumentId>()
    var clusterIndex = 1
    for (i in uncategorized.indices) {
      val seed = uncategorized[i]
      if (seed.metadata.id in assigned) continue
      val members = mutableListOf(seed.metadata.id)
      assigned.add(seed.metadata.id)

      val seedVec = seed.documentVector
      if (seedVec != null) {
        for (j in i + 1 until uncategorized.size) {
          val candidate = uncategorized[j]
          val candVec = candidate.documentVector
          if (candidate.metadata.id !in assigned &&
            candVec != null &&
            VectorMath.cosineSimilarity(seedVec, candVec) >= similarityThreshold
          ) {
            members.add(candidate.metadata.id)
            assigned.add(candidate.metadata.id)
          }
        }
      }

      val dossierId = "dossier:cluster-$clusterIndex"
      val previous = existingById[dossierId]
      val defaultName = if (members.size == 1) "General" else "Documents $clusterIndex"
      result.add(
        Dossier(
          id = dossierId,
          name = if (previous?.isUserRenamed == true) previous.name else defaultName,
          documentIds = members,
          isPinned = previous?.isPinned ?: false,
          isUserRenamed = previous?.isUserRenamed ?: false,
        ),
      )
      clusterIndex++
    }

    return result
  }

  private companion object {
    const val DEFAULT_SIMILARITY_THRESHOLD = 0.72f
    val CATEGORY_RULES: List<Pair<String, List<String>>> = listOf(
      "Apartment" to listOf("lease", "rent", "landlord", "tenant", "apartment", "mortgage", "utility", "electric"),
      "Taxes" to listOf("w-2", "1099", "tax", "irs", "return", "deduction", "withholding"),
      "Insurance" to listOf("insurance", "policy", "deductible", "premium", "coverage", "claim"),
      "Health" to listOf("prescription", "medical", "doctor", "clinic", "hospital", "dental", "lab result"),
      "Car" to listOf("vehicle", "auto", "registration", "dmv", "service", "oil change", "vin"),
      "Travel" to listOf("boarding pass", "flight", "hotel", "itinerary", "passport", "visa", "reservation"),
      "Finance" to listOf("bank", "statement", "invoice", "receipt", "payroll", "pay stub", "salary"),
    )
  }
}
